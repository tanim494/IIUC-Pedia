/**
 * Cloudflare Worker proxy for Backblaze B2 (S3-compatible API) + Firebase Auth + FCM send.
 *
 * Routes:
 *   GET/HEAD /file/<key>         - Publicly streams file from private B2 bucket (Bandwidth Alliance = $0 egress)
 *   POST/PUT /upload?path=<key>  - Verifies Firebase ID token and uploads body to B2
 *   DELETE   /delete?path=<key>  - Verifies Firebase ID token + Firestore role/ownership and deletes from B2
 *   POST     /notify             - Admin-only broadcast push to topic "notification" (FCM HTTP v1)
 *   POST     /notify/chat        - Signed-in user: new community chat message or @mention pushes
 *   GET      /health             - Simple health check
 */

const JWKS_URL =
  "https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com";

const MAX_PDF_BYTES = 50 * 1024 * 1024; // 50 MB
const MAX_AVATAR_BYTES = 2 * 1024 * 1024; // 2 MB

let cachedJwks = null;
let cachedJwksExpiry = 0;

export default {
  async fetch(request, env, ctx) {
    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: corsHeaders() });
    }

    const url = new URL(request.url);
    const pathname = url.pathname;

    try {
      if (pathname === "/health" && request.method === "GET") {
        return json({ ok: true, configured: isConfigured(env) });
      }

      if (pathname === "/notify" && request.method === "POST") {
        return handleNotify(request, env);
      }

      if (pathname === "/notify/chat" && request.method === "POST") {
        return handleNotifyChat(request, env);
      }

      if (!isConfigured(env)) {
        return json({ error: "Worker B2 configuration is incomplete." }, 500);
      }

      if (pathname.startsWith("/file/") && (request.method === "GET" || request.method === "HEAD")) {
        const rawKey = pathname.slice("/file/".length);
        const key = decodeAndValidateKey(rawKey);
        if (!key) {
          return json({ error: "Invalid file path." }, 400);
        }
        return handleGetFile(request, env, ctx, key);
      }

      if (pathname === "/upload" && (request.method === "POST" || request.method === "PUT")) {
        return handleUpload(request, env, url);
      }

      if (pathname === "/delete" && request.method === "DELETE") {
        return handleDelete(request, env, url);
      }

      return json({ error: "Not found" }, 404);
    } catch (err) {
      return json({ error: err?.message || "Internal error" }, 500);
    }
  },
};

function isConfigured(env) {
  return Boolean(
    env.FIREBASE_PROJECT_ID &&
      env.B2_ENDPOINT &&
      env.B2_REGION &&
      env.B2_BUCKET &&
      env.B2_KEY_ID &&
      env.B2_APP_KEY
  );
}

/** Push sending needs the Firebase service-account credentials to mint an OAuth token. */
function isPushConfigured(env) {
  return Boolean(
    env.FIREBASE_PROJECT_ID &&
      env.FIREBASE_CLIENT_EMAIL &&
      env.FIREBASE_PRIVATE_KEY
  );
}

function corsHeaders() {
  return {
    "Access-Control-Allow-Origin": "*",
    "Access-Control-Allow-Methods": "GET, HEAD, POST, PUT, DELETE, OPTIONS",
    "Access-Control-Allow-Headers": "Authorization, Content-Type, X-Storage-Path",
  };
}

function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      ...corsHeaders(),
    },
  });
}

function decodeAndValidateKey(raw) {
  if (!raw) return null;
  let decoded;
  try {
    decoded = decodeURIComponent(raw);
  } catch {
    return null;
  }
  const normalized = decoded.replace(/^\/+/, "");
  if (!normalized || normalized.includes("\\") || normalized.includes("\0")) {
    return null;
  }
  const segments = normalized.split("/");
  if (segments.some((s) => !s || s === "." || s === "..")) {
    return null;
  }
  return segments.join("/");
}

/** Whitelisted upload paths + per-uid size limits. */
function isAllowedUploadPath(key, uid) {
  if (key === `profile_pics/${uid}.jpg`) {
    return { allowed: true, maxBytes: MAX_AVATAR_BYTES };
  }
  // Course files: either "<DEPT>/semester_<1-8>/<course>/<file>" or legacy "semester_<1-8>/<course>/<file>"
  const parts = key.split("/");
  const isLegacy = parts.length === 3 && /^semester_[1-8]$/.test(parts[0]);
  const isDept =
    parts.length === 4 &&
    /^[A-Za-z0-9 _-]{2,30}$/.test(parts[0]) &&
    /^semester_[1-8]$/.test(parts[1]);
  if (isLegacy || isDept) {
    return { allowed: true, maxBytes: MAX_PDF_BYTES };
  }
  // Community attachments
  if (key.startsWith("community_images/") || key.startsWith("community_pdfs/")) {
    return { allowed: true, maxBytes: MAX_PDF_BYTES };
  }
  return { allowed: false, maxBytes: 0 };
}

function encodeS3Key(key) {
  return key
    .split("/")
    .map((seg) =>
      encodeURIComponent(seg).replace(/[!'()*]/g, (c) => "%" + c.charCodeAt(0).toString(16).toUpperCase())
    )
    .join("/");
}
async function handleGetFile(request, env, ctx, key) {
  const cache = caches.default;
  const cacheKey = new Request(request.url, { method: "GET" });
  if (request.method === "GET") {
    const cached = await cache.match(cacheKey);
    if (cached) {
      return cached;
    }
  }

  const b2Resp = await signedB2Fetch(env, request.method, key);
  if (!b2Resp.ok) {
    return new Response(b2Resp.status === 404 ? "File not found" : "Upstream storage error", {
      status: b2Resp.status,
      headers: corsHeaders(),
    });
  }

  const headers = new Headers();
  const contentType = b2Resp.headers.get("Content-Type") || guessContentType(key);
  headers.set("Content-Type", contentType);
  const contentLength = b2Resp.headers.get("Content-Length");
  if (contentLength) headers.set("Content-Length", contentLength);
  const etag = b2Resp.headers.get("ETag");
  if (etag) headers.set("ETag", etag);
  headers.set("Cache-Control", "public, max-age=86400");
  for (const [k, v] of Object.entries(corsHeaders())) {
    headers.set(k, v);
  }

  const response = new Response(request.method === "HEAD" ? null : b2Resp.body, {
    status: 200,
    headers,
  });

  if (request.method === "GET") {
    ctx.waitUntil(cache.put(cacheKey, response.clone()));
  }
  return response;
}

async function handleUpload(request, env, url) {
  const auth = await authenticateFirebaseRequest(request, env);
  if (!auth.ok) return json({ error: auth.error }, 401);

  const rawPath = url.searchParams.get("path") || request.headers.get("X-Storage-Path");
  const key = decodeAndValidateKey(rawPath);
  if (!key) return json({ error: "Invalid or missing storage path." }, 400);

  const rule = isAllowedUploadPath(key, auth.uid);
  if (!rule.allowed) {
    return json({ error: "Upload path not permitted." }, 403);
  }

  const contentLengthHeader = request.headers.get("Content-Length");
  if (contentLengthHeader) {
    const len = Number(contentLengthHeader);
    if (!Number.isFinite(len) || len <= 0 || len > rule.maxBytes) {
      return json({ error: `File size exceeds limit (${rule.maxBytes} bytes).` }, 413);
    }
  }

  if (!request.body) {
    return json({ error: "Empty request body." }, 400);
  }

  const contentType = request.headers.get("Content-Type") || guessContentType(key);
  const extraHeaders = { "Content-Type": contentType };
  if (contentLengthHeader) {
    extraHeaders["Content-Length"] = contentLengthHeader;
  }

  const b2Resp = await signedB2Fetch(env, "PUT", key, extraHeaders, request.body);
  if (!b2Resp.ok) {
    const errText = await b2Resp.text().catch(() => "");
    return json({ error: `B2 upload failed (${b2Resp.status}): ${errText.slice(0, 300)}` }, 502);
  }

  const encodedKey = encodeS3Key(key);
  const baseUrl = `${url.origin}/file/${encodedKey}`;
  // Profile pics keep ONE fixed B2 key per user (profile_pics/<uid>.jpg), so
  // bust the Cloudflare edge cache and Glide's disk cache with a query-string
  // version instead of uploading a second object. A query string never creates
  // a new file in the bucket — it only changes the cache key.
  const publicUrl = key.startsWith("profile_pics/")
    ? `${baseUrl}?v=${Date.now()}`
    : baseUrl;
  try {
    await caches.default.delete(new Request(baseUrl, { method: "GET" }));
  } catch {
    // Ignore cache delete failure on workers.dev
  }

  return json({ ok: true, path: key, url: publicUrl });
}

async function handleDelete(request, env, url) {
  const auth = await authenticateFirebaseRequest(request, env);
  if (!auth.ok) return json({ error: auth.error }, 401);

  const rawPath = url.searchParams.get("path") || request.headers.get("X-Storage-Path");
  const key = decodeAndValidateKey(rawPath);
  if (!key) return json({ error: "Invalid or missing storage path." }, 400);

  // Users may delete their own profile pic; course files require admin or moderator ownership.
  if (key !== `profile_pics/${auth.uid}.jpg`) {
    const userInfo = await fetchFirestoreUser(env.FIREBASE_PROJECT_ID, auth.token, auth.uid);
    if (!userInfo) {
      return json({ error: "Unable to verify user permissions." }, 403);
    }
    const role = (userInfo.role || "").toLowerCase();
    const isCommunity =
      key.startsWith("community_images/") || key.startsWith("community_pdfs/");
    const ownsCommunityFile =
      isCommunity && userInfo.studentId && key.slice(key.indexOf("/") + 1).startsWith(userInfo.studentId + "_");
    if (ownsCommunityFile) {
      // A chat attachment belongs to the student who uploaded it: deleting the message deletes it.
    } else if (role === "admin") {
      // Allowed for all files
    } else if (role === "moderator") {
      const docPath = url.searchParams.get("docPath");
      if (!docPath) {
        return json({ error: "Moderator delete requires docPath verification." }, 403);
      }
      const fileDoc = await fetchFirestoreDoc(env.FIREBASE_PROJECT_ID, auth.token, docPath);
      if (!fileDoc || !userInfo.studentId || fileDoc.uploaderStudentId !== userInfo.studentId) {
        return json({ error: "Moderators can only delete their own uploaded files." }, 403);
      }
    } else {
      return json({ error: "Admin or moderator role required to delete files." }, 403);
    }
  }

  // The bucket is versioned, so a plain DELETE only writes a delete marker and
  // leaves the original bytes (and its storage bill) in place. List every
  // version and delete-marker for this key, then erase each one by versionId.
  const listed = await listObjectVersions(env, key);
  if (!listed.ok) {
    return json(
      { error: `B2 list versions failed (${listed.status}): ${String(listed.error).slice(0, 300)}` },
      502
    );
  }

  const versionIds = listed.versions.filter((v) => v && v !== "null");
  if (versionIds.length > 0) {
    for (const versionId of versionIds) {
      const delResp = await signedB2Fetch(
        env,
        "DELETE",
        key,
        {},
        undefined,
        `versionId=${encodeURIComponent(versionId)}`
      );
      if (!delResp.ok && delResp.status !== 404) {
        const errText = await delResp.text().catch(() => "");
        return json(
          { error: `B2 delete failed (${delResp.status}): ${errText.slice(0, 300)}` },
          502
        );
      }
    }
  } else {
    const b2Resp = await signedB2Fetch(env, "DELETE", key);
    if (!b2Resp.ok && b2Resp.status !== 404) {
      const errText = await b2Resp.text().catch(() => "");
      return json({ error: `B2 delete failed (${b2Resp.status}): ${errText.slice(0, 300)}` }, 502);
    }
  }

  const publicUrl = `${url.origin}/file/${encodeS3Key(key)}`;
  try {
    await caches.default.delete(new Request(publicUrl, { method: "GET" }));
  } catch {
    // Ignore cache delete failure
  }

  return json({ ok: true, path: key });
}

function guessContentType(key) {
  const lower = key.toLowerCase();
  if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
  if (lower.endsWith(".png")) return "image/png";
  if (lower.endsWith(".webp")) return "image/webp";
  return "application/pdf";
}

// ---- Firebase ID Token Verification (RS256 via Google JWKS) ----

async function authenticateFirebaseRequest(request, env) {
  const authHeader = request.headers.get("Authorization") || "";
  if (!authHeader.startsWith("Bearer ")) {
    return { ok: false, error: "Missing Bearer token." };
  }
  const token = authHeader.slice(7).trim();
  const payload = await verifyFirebaseJwt(token, env.FIREBASE_PROJECT_ID);
  if (!payload || !payload.sub) {
    return { ok: false, error: "Invalid or expired Firebase token." };
  }
  return { ok: true, uid: payload.sub, token, payload };
}

async function verifyFirebaseJwt(token, projectId) {
  const parts = token.split(".");
  if (parts.length !== 3) return null;

  let header, payload;
  try {
    header = JSON.parse(base64UrlDecodeToString(parts[0]));
    payload = JSON.parse(base64UrlDecodeToString(parts[1]));
  } catch {
    return null;
  }

  if (header.alg !== "RS256" || !header.kid) return null;

  const now = Math.floor(Date.now() / 1000);
  if (typeof payload.exp !== "number" || payload.exp <= now) return null;
  if (typeof payload.iat !== "number" || payload.iat > now + 300) return null;
  if (payload.aud !== projectId) return null;
  if (payload.iss !== `https://securetoken.google.com/${projectId}`) return null;
  if (!payload.sub || typeof payload.sub !== "string") return null;

  const jwk = await getGoogleJwk(header.kid);
  if (!jwk) return null;

  const key = await crypto.subtle.importKey(
    "jwk",
    jwk,
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["verify"]
  );

  const signedData = new TextEncoder().encode(`${parts[0]}.${parts[1]}`);
  const signature = base64UrlDecodeToBytes(parts[2]);
  const valid = await crypto.subtle.verify("RSASSA-PKCS1-v1_5", key, signature, signedData);
  return valid ? payload : null;
}

async function getGoogleJwk(kid) {
  const now = Date.now();
  if (!cachedJwks || now >= cachedJwksExpiry) {
    const resp = await fetch(JWKS_URL);
    if (!resp.ok) return null;
    const cc = resp.headers.get("Cache-Control") || "";
    const match = cc.match(/max-age=(\d+)/);
    const maxAgeSec = match ? Number(match[1]) : 3600;
    const data = await resp.json();
    cachedJwks = data.keys || [];
    cachedJwksExpiry = now + maxAgeSec * 1000;
  }
  return cachedJwks.find((k) => k.kid === kid) || null;
}

function base64UrlDecodeToBytes(str) {
  const padded = str.replace(/-/g, "+").replace(/_/g, "/") + "=".repeat((4 - (str.length % 4)) % 4);
  const bin = atob(padded);
  const bytes = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) {
    bytes[i] = bin.charCodeAt(i);
  }
  return bytes;
}

function base64UrlDecodeToString(str) {
  return new TextDecoder().decode(base64UrlDecodeToBytes(str));
}

// ---- Firestore REST helpers (authorized using the caller's Firebase ID token) ----

async function fetchFirestoreUser(projectId, token, uid) {
  const docUrl = `https://firestore.googleapis.com/v1/projects/${encodeURIComponent(
    projectId
  )}/databases/(default)/documents/users/${encodeURIComponent(uid)}`;
  const resp = await fetch(docUrl, {
    headers: { Authorization: `Bearer ${token}` },
  });
  if (!resp.ok) return null;
  const doc = await resp.json();
  const fields = doc.fields || {};
  return {
    role: fields.role?.stringValue || "",
    studentId: fields.id?.stringValue || "",
  };
}

async function fetchFirestoreDoc(projectId, token, docPath) {
  const cleanPath = docPath.replace(/^\/+/, "");
  if (cleanPath.includes("..") || !cleanPath.includes("/files/")) return null;
  const encodedPath = cleanPath.split("/").map(encodeURIComponent).join("/");
  const docUrl = `https://firestore.googleapis.com/v1/projects/${encodeURIComponent(
    projectId
  )}/databases/(default)/documents/${encodedPath}`;
  const resp = await fetch(docUrl, {
    headers: { Authorization: `Bearer ${token}` },
  });
  if (!resp.ok) return null;
  const doc = await resp.json();
  const fields = doc.fields || {};
  return {
    uploaderStudentId: fields.uploaderStudentId?.stringValue || "",
  };
}

// ---- Backblaze B2 S3-compatible AWS SigV4 Signing ----

function xmlUnescape(value) {
  return value
    .replace(/&lt;/g, "<")
    .replace(/&gt;/g, ">")
    .replace(/&quot;/g, '"')
    .replace(/&apos;/g, "'")
    .replace(/&amp;/g, "&");
}

/**
 * Lists every stored version (including delete markers) for one object key.
 * Returns { ok: true, versions: [versionId, ...] }.
 */
async function listObjectVersions(env, key) {
  const versions = [];
  let keyMarker = "";
  let versionIdMarker = "";

  for (let page = 0; page < 10; page += 1) {
    let query = `versions=&prefix=${encodeURIComponent(key)}`;
    if (keyMarker) query += `&key-marker=${encodeURIComponent(keyMarker)}`;
    if (versionIdMarker) query += `&version-id-marker=${encodeURIComponent(versionIdMarker)}`;

    const resp = await signedB2Fetch(env, "GET", null, {}, undefined, query);
    if (!resp.ok) {
      return { ok: false, status: resp.status, error: await resp.text().catch(() => "") };
    }
    const xml = await resp.text();

    const entries = xml.matchAll(/<(Version|DeleteMarker)>([\s\S]*?)<\/\1>/g);
    for (const entry of entries) {
      const body = entry[2];
      const keyMatch = body.match(/<Key>([\s\S]*?)<\/Key>/);
      const idMatch = body.match(/<VersionId>([\s\S]*?)<\/VersionId>/);
      if (!keyMatch || !idMatch) continue;
      if (xmlUnescape(keyMatch[1]) !== key) continue;
      versions.push(xmlUnescape(idMatch[1]));
    }

    if (!/<IsTruncated>true<\/IsTruncated>/.test(xml)) break;
    const nextKey = xml.match(/<NextKeyMarker>([\s\S]*?)<\/NextKeyMarker>/);
    const nextVersion = xml.match(/<NextVersionIdMarker>([\s\S]*?)<\/NextVersionIdMarker>/);
    keyMarker = nextKey ? xmlUnescape(nextKey[1]) : "";
    versionIdMarker = nextVersion ? xmlUnescape(nextVersion[1]) : "";
    if (!keyMarker) break;
  }

  return { ok: true, versions };
}

async function signedB2Fetch(env, method, key, extraHeaders = {}, body = undefined, query = "") {
  const host = env.B2_ENDPOINT.replace(/^https?:\/\//, "").replace(/\/+$/, "");
  const bucketPath = `/${encodeURIComponent(env.B2_BUCKET)}`;
  // key === null means a bucket-level request (ListObjectVersions).
  const canonicalUri = key === null ? bucketPath : `${bucketPath}/${encodeS3Key(key)}`;
  // SigV4 signs the query in canonical form: sorted, every key written as key=value.
  const canonicalQuery = query ? query.split("&").filter(Boolean).sort().join("&") : "";
  const targetUrl = `https://${host}${canonicalUri}${canonicalQuery ? "?" + canonicalQuery : ""}`;

  const now = new Date();
  const amzDate = now.toISOString().replace(/[:-]|\.\d{3}/g, "");
  const dateStamp = amzDate.slice(0, 8);
  const payloadHash = "UNSIGNED-PAYLOAD";

  const headersToSign = {
    host,
    "x-amz-content-sha256": payloadHash,
    "x-amz-date": amzDate,
  };

  const sortedHeaderKeys = Object.keys(headersToSign).sort();
  const canonicalHeaders = sortedHeaderKeys.map((k) => `${k}:${headersToSign[k]}\n`).join("");
  const signedHeaders = sortedHeaderKeys.join(";");

  const canonicalRequest = [
    method,
    canonicalUri,
    canonicalQuery,
    canonicalHeaders,
    signedHeaders,
    payloadHash,
  ].join("\n");

  const credentialScope = `${dateStamp}/${env.B2_REGION}/s3/aws4_request`;
  const stringToSign = [
    "AWS4-HMAC-SHA256",
    amzDate,
    credentialScope,
    await sha256Hex(canonicalRequest),
  ].join("\n");

  const signingKey = await getSignatureKey(env.B2_APP_KEY, dateStamp, env.B2_REGION, "s3");
  const signature = await hmacHex(signingKey, stringToSign);

  const authorization =
    `AWS4-HMAC-SHA256 Credential=${env.B2_KEY_ID}/${credentialScope}, ` +
    `SignedHeaders=${signedHeaders}, Signature=${signature}`;

  const finalHeaders = new Headers(extraHeaders);
  finalHeaders.set("x-amz-date", amzDate);
  finalHeaders.set("x-amz-content-sha256", payloadHash);
  finalHeaders.set("Authorization", authorization);

  return fetch(targetUrl, {
    method,
    headers: finalHeaders,
    body,
  });
}

async function sha256Hex(message) {
  const hash = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(message));
  return bytesToHex(new Uint8Array(hash));
}

async function hmacRaw(keyBytes, message) {
  const key = await crypto.subtle.importKey(
    "raw",
    keyBytes,
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"]
  );
  const sig = await crypto.subtle.sign("HMAC", key, new TextEncoder().encode(message));
  return new Uint8Array(sig);
}

async function hmacHex(keyBytes, message) {
  return bytesToHex(await hmacRaw(keyBytes, message));
}

async function getSignatureKey(secretKey, dateStamp, regionName, serviceName) {
  const kSecret = new TextEncoder().encode("AWS4" + secretKey);
  const kDate = await hmacRaw(kSecret, dateStamp);
  const kRegion = await hmacRaw(kDate, regionName);
  const kService = await hmacRaw(kRegion, serviceName);
  return hmacRaw(kService, "aws4_request");
}

function bytesToHex(bytes) {
  return Array.from(bytes)
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}
// ---- FCM push sending (service account + FCM HTTP v1 API) ----

/** Mints a short-lived OAuth2 access token from the Firebase service account. */
async function getFcmAccessToken(env) {
  const now = Math.floor(Date.now() / 1000);
  const header = { alg: "RS256", typ: "JWT" };
  const payload = {
    iss: env.FIREBASE_CLIENT_EMAIL,
    scope: "https://www.googleapis.com/auth/firebase.messaging",
    aud: "https://oauth2.googleapis.com/token",
    iat: now,
    exp: now + 3600,
  };
  const signingInput =
    `${base64UrlEncode(JSON.stringify(header))}.${base64UrlEncode(JSON.stringify(payload))}`;

  const pemBody = (env.FIREBASE_PRIVATE_KEY || "")
    .replace(/\\n/g, "\n")
    .replace(/-----BEGIN PRIVATE KEY-----/, "")
    .replace(/-----END PRIVATE KEY-----/, "")
    .replace(/\s+/g, "");
  const binary = Uint8Array.from(atob(pemBody), (c) => c.charCodeAt(0));

  const key = await crypto.subtle.importKey(
    "pkcs8",
    binary,
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"]
  );
  const signature = await crypto.subtle.sign(
    "RSASSA-PKCS1-v1_5",
    key,
    new TextEncoder().encode(signingInput)
  );

  const jwt = `${signingInput}.${base64UrlEncode(new Uint8Array(signature))}`;

  const resp = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion: jwt,
    }),
  });
  if (!resp.ok) {
    const errText = await resp.text().catch(() => "");
    throw new Error(`OAuth token failed (${resp.status}): ${errText.slice(0, 200)}`);
  }
  const data = await resp.json();
  return data.access_token;
}

function base64UrlEncode(input) {
  const bytes =
    typeof input === "string" ? new TextEncoder().encode(input) : new Uint8Array(input);
  let bin = "";
  for (let i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
  return btoa(bin).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

async function sendFcmMessage(env, accessToken, message) {
  const url = `https://fcm.googleapis.com/v1/projects/${encodeURIComponent(
    env.FIREBASE_PROJECT_ID
  )}/messages:send`;
  const resp = await fetch(url, {
    method: "POST",
    headers: {
      Authorization: `Bearer ${accessToken}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify({ message }),
  });
  const data = await resp.json().catch(() => ({}));
  if (!resp.ok) {
    const errMsg = data?.error?.message || `FCM send failed (${resp.status})`;
    return { ok: false, error: errMsg };
  }
  return { ok: true };
}

async function fetchUserDoc(projectId, token, uid) {
  const docUrl = `https://firestore.googleapis.com/v1/projects/${encodeURIComponent(
    projectId
  )}/databases/(default)/documents/users/${encodeURIComponent(uid)}`;
  const resp = await fetch(docUrl, {
    headers: { Authorization: `Bearer ${token}` },
  });
  if (!resp.ok) return null;
  const doc = await resp.json();
  const fields = doc.fields || {};
  return {
    role: fields.role?.stringValue || "",
    studentId: fields.id?.stringValue || "",
    fcmToken: fields.fcmToken?.stringValue || "",
    name: fields.name?.stringValue || "",
  };
}

async function handleNotify(request, env) {
  const auth = await authenticateFirebaseRequest(request, env);
  if (!auth.ok) return json({ error: auth.error }, 401);

  const user = await fetchUserDoc(env.FIREBASE_PROJECT_ID, auth.token, auth.uid);
  if (!user || (user.role !== "admin" && user.role !== "moderator")) {
    return json({ error: "Admin or moderator role required." }, 403);
  }

  if (!isPushConfigured(env)) {
    return json({ error: "Push sending is not configured on the worker." }, 500);
  }

  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: "Invalid JSON body." }, 400);
  }
  const title = String(body?.title || "").trim();
  const messageText = String(body?.message || "").trim();
  let url = String(body?.url || "").trim();
  if (!messageText) return json({ error: "Message is required." }, 400);
  if (messageText.length > 500) return json({ error: "Message too long (max 500 chars)." }, 400);
  // Auto-prepend https:// if the user forgot it:
  if (url && !/^https?:\/\//i.test(url)) url = "https://" + url;
  if (url.length > 1000) return json({ error: "URL is too long." }, 400);

  // Data-only so the app builds the notification itself and can route the tap:
  // to the URL when one is given, otherwise to the app.
  const data = {
    source: "admin_broadcast",
    title: title || "IIUC Pedia",
    body: messageText,
  };
  if (url) data.url = url;

  const accessToken = await getFcmAccessToken(env);
  const result = await sendFcmMessage(env, accessToken, {
    topic: "notification",
    data,
    android: { priority: "high" },
  });
  if (!result.ok) return json({ error: result.error }, 502);
  return json({ ok: true });
}

async function handleNotifyChat(request, env) {
  const auth = await authenticateFirebaseRequest(request, env);
  if (!auth.ok) return json({ error: auth.error }, 401);

  if (!isPushConfigured(env)) {
    return json({ error: "Push sending is not configured on the worker." }, 500);
  }

  let body;
  try {
    body = await request.json();
  } catch {
    return json({ error: "Invalid JSON body." }, 400);
  }

  const senderName = String(body?.senderName || "").trim();
  const messageText = String(body?.messageText || "").trim();
  const mentions = Array.isArray(body?.mentions)
    ? body.mentions.map((m) => String(m).trim()).filter(Boolean)
    : [];

  if (!messageText) return json({ error: "Message is required." }, 400);
  if (messageText.length > 2000) return json({ error: "Message too long." }, 400);

  const accessToken = await getFcmAccessToken(env);
  const preview = messageText.length > 200 ? messageText.slice(0, 200) + "…" : messageText;

  // Only @mentioned users are notified. Messages without mentions send no push at all.
  if (mentions.length === 0) {
    return json({ ok: true, sent: 0 });
  }

  // Each mention is pushed directly to that user's device token.
  const tokens = [];
  for (const studentId of [...new Set(mentions)]) {
    const matches = await queryUsersByStudentId(env.FIREBASE_PROJECT_ID, auth.token, studentId);
    for (const m of matches) {
      if (m.fcmToken) tokens.push(m.fcmToken);
    }
  }

  const data = {
    source: "chat_mention",
    senderUid: auth.uid,
    senderName: senderName || "Community Chat",
    body: preview,
  };

  let sent = 0;
  for (const token of [...new Set(tokens)]) {
    const result = await sendFcmMessage(env, accessToken, {
      token,
      data,
      android: { priority: "high" },
    });
    if (result.ok) sent += 1;
  }
  return json({ ok: true, sent });
}

/** Looks up user docs whose student ID ("id" field) matches, returning their FCM tokens. */
async function queryUsersByStudentId(projectId, token, studentId) {
  const url = `https://firestore.googleapis.com/v1/projects/${encodeURIComponent(
    projectId
  )}/databases/(default)/documents:runQuery`;
  const resp = await fetch(url, {
    method: "POST",
    headers: {
      Authorization: `Bearer ${token}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify({
      structuredQuery: {
        from: [{ collectionId: "users" }],
        where: {
          fieldFilter: {
            field: { fieldPath: "id" },
            op: "EQUAL",
            value: { stringValue: studentId },
          },
        },
      },
    }),
  });
  if (!resp.ok) return [];
  const rows = await resp.json().catch(() => []);
  if (!Array.isArray(rows)) return [];
  const out = [];
  for (const row of rows) {
    const fields = row?.document?.fields;
    if (!fields) continue;
    const docName = row.document.name || "";
    const uid = docName.slice(docName.lastIndexOf("/") + 1);
    out.push({
      uid,
      fcmToken: fields.fcmToken?.stringValue || "",
    });
  }
  return out;
}

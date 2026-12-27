# Product

<!-- impeccable:product-schema 1 -->

## Platform

android

## Users
Students of International Islamic University Chittagong (IIUC). They open the app between
classes, on campus wi-fi or on mobile data, to check class routines, find a teacher's room,
grab a course outline or a previous question paper, read notices, and ask a question in the
batch group. Secondary audience: batch admins and moderators who upload the resources,
publish notices, edit routines, and manage the student list.

## Product Purpose
One offline-tolerant place for everything a IIUC student needs during a semester: routine,
resources, notices, bus schedule, faculty directory, and community. Success means a student
finds the file or the answer in under three taps, and keeps what they downloaded even when
the network drops.

## Positioning
Built by a student of the university it serves, scoped per batch/semester/department rather
than as a general campus portal, and deliberately cheap to run: static files on object
storage with a cached manifest, Firestore only for small documents. The app stays free at
real class sizes because the heavy payload (PDFs, notes) never touches the database.

## Operating Context
Used one-handed, in daylight, on mid-range Android phones, frequently with poor signal.
Sessions are short and goal-directed. Downloads are kept on device for exam week. Bengali and
English both appear in resource titles. Admins work from the same app, not a web console.

## Capabilities and Constraints
Email/password and Google Sign-In, both landing in the same user document. Google first-time
users complete the same registration fields (name, student ID, department, semester, gender,
phone) before entering. Resources are PDFs served from storage via a manifest; downloaded
files are tracked locally. Community is a Firestore message feed with replies, mentions,
pagination. Admin surfaces manage users, files, notices, routines, bus schedule. Free-tier
budget is a hard constraint: no polling listeners, no per-read fan-out.

## Brand Commitments
The app is "IIUC Pedia". The existing wordmark and emerald-on-paper palette are the incumbent
identity and are retained. Material 3 governs structure and controls; the platform's native
controls are never replaced with custom chrome.

## Evidence on Hand
`app/src/main/res/drawable/logo.png` and `app_logo.jpg` (wordmark), an existing light/dark
token set in `values/colors.xml` and `values-night/colors.xml`, Manrope and Space Grotesk font
families shipped in `res/font`. No usage metrics, testimonials, or pricing exist; none may be
invented.

## Product Principles
1. The file or the answer within three taps.
2. Works on a bad connection, keeps working offline.
3. Administrator can fix any content without a developer.
4. Never cost money to operate at class scale.

## Accessibility & Inclusion
Touch targets at 48dp minimum. All text passes contrast in both light and night themes.
Layout survives the system font scale up to 1.3x without clipping.

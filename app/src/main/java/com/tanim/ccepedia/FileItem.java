package com.tanim.ccepedia;

public class FileItem {
    private final String id;
    private final String fileName;
    private final String url;
    private final String uploader;
    private String uploaderStudentId;
    private String uploaderUid;
    private String storagePath;
    private long uploadedAt;
    private long fileSize;

    public FileItem(String id, String fileName, String url, String uploader) {
        this.id = id;
        this.fileName = fileName;
        this.url = url;
        this.uploader = uploader;
    }

    public String getId() { return id; }
    public String getFileName() { return fileName; }
    public String getUrl() { return url; }
    public String getUploader() { return uploader; }

    public String getUploaderStudentId() {
        return uploaderStudentId;
    }

    public void setUploaderStudentId(String uploaderStudentId) {
        this.uploaderStudentId = uploaderStudentId;
    }

    public String getUploaderUid() {
        return uploaderUid;
    }

    public void setUploaderUid(String uploaderUid) {
        this.uploaderUid = uploaderUid;
    }

    public String getStoragePath() {
        return storagePath;
    }

    public void setStoragePath(String storagePath) {
        this.storagePath = storagePath;
    }

    public long getUploadedAt() {
        return uploadedAt;
    }

    public void setUploadedAt(long uploadedAt) {
        this.uploadedAt = uploadedAt;
    }

    public long getFileSize() {
        return fileSize;
    }

    public void setFileSize(long fileSize) {
        this.fileSize = fileSize;
    }
}
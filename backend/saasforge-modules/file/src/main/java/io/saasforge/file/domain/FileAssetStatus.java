package io.saasforge.file.domain;

public enum FileAssetStatus {
    PENDING_UPLOAD,
    UPLOADING,
    UPLOADED,
    AVAILABLE,
    BLOCKED,
    DELETED
}

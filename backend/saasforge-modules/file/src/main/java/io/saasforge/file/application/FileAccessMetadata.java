package io.saasforge.file.application;

/** Authorized metadata only: no object bytes, object key, or temporary access URL. */
public record FileAccessMetadata(
        String fileCode,
        Long fileId,
        String filename,
        String contentType,
        Long sizeBytes,
        String checksumSha256) {
    public FileAccessMetadata(
            String fileCode, Long fileId, String filename, String contentType, Long sizeBytes) {
        this(fileCode, fileId, filename, contentType, sizeBytes, null);
    }
}

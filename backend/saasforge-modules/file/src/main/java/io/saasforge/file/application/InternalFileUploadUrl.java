package io.saasforge.file.application;

public record InternalFileUploadUrl(String fileCode, java.net.URI uploadUrl, String uploadMethod, java.util.Map<String,String> headers, java.time.Instant expiresAt, Long bindingId) {
    public InternalFileUploadUrl(String fileCode, java.net.URI uploadUrl, String uploadMethod,
            java.util.Map<String, String> headers, java.time.Instant expiresAt) {
        this(fileCode, uploadUrl, uploadMethod, headers, expiresAt, null);
    }

    public InternalFileUploadUrl {
        headers = java.util.Map.copyOf(headers);
    }
}

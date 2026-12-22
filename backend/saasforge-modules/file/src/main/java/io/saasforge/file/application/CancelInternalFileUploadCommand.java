package io.saasforge.file.application;

public record CancelInternalFileUploadCommand(Long tenantId, Long sourceAppId, String fileCode, String executionReference) {
}

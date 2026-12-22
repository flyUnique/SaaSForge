package io.saasforge.fileparsing.application.debug;

public record FileParseDebugDemoProfileView(
        String profileCode,
        String displayName,
        String businessHandlerCode,
        int versionNo,
        Long profileVersionId,
        String status
) {

    public FileParseDebugDemoProfileView {
        requireText(profileCode, "profileCode must not be blank");
        requireText(displayName, "displayName must not be blank");
        requireText(businessHandlerCode, "businessHandlerCode must not be blank");
        if (versionNo < 1) {
            throw new IllegalArgumentException("versionNo must be positive");
        }
        if (profileVersionId != null && profileVersionId < 1) {
            throw new IllegalArgumentException("profileVersionId must be positive when present");
        }
        requireText(status, "status must not be blank");
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(message);
        }
    }
}

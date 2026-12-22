package io.saasforge.fileparsing.core.profile;

public record FileParseProfile(
        Long profileId,
        Long appId,
        String profileCode,
        String displayName,
        String businessHandlerCode,
        Long currentVersionId,
        Status status
) {

    public FileParseProfile {
        requireId(appId, "appId must not be null");
        requireText(profileCode, "profileCode must not be blank");
        requireText(displayName, "displayName must not be blank");
        requireText(businessHandlerCode, "businessHandlerCode must not be blank");
        if (status == null) {
            throw new IllegalArgumentException("status must not be null");
        }
    }

    public FileParseProfile withProfileId(Long nextProfileId) {
        return new FileParseProfile(
                nextProfileId,
                appId,
                profileCode,
                displayName,
                businessHandlerCode,
                currentVersionId,
                status
        );
    }

    public FileParseProfile withCurrentVersion(Long nextCurrentVersionId) {
        return new FileParseProfile(
                profileId,
                appId,
                profileCode,
                displayName,
                businessHandlerCode,
                nextCurrentVersionId,
                Status.ACTIVE
        );
    }

    public enum Status {
        DRAFT,
        ACTIVE,
        DISABLED,
        WITHDRAWN
    }

    private static void requireId(Long value, String message) {
        if (value == null) {
            throw new IllegalArgumentException(message);
        }
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(message);
        }
    }
}

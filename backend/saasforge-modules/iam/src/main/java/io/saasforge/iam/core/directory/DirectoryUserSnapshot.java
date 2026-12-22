package io.saasforge.iam.core.directory;

public record DirectoryUserSnapshot(String uuid, String dingUserId, String unionId, String displayName,
        String mobile, String email, String reportedUpdateTime, boolean departed) {
    public DirectoryUserSnapshot {
        if (!ExternalIdentityCoordinates.validExternalUuid(uuid)) {
            throw new IllegalArgumentException("External user UUID must use a stable provider identifier");
        }
        if (dingUserId == null || dingUserId.isBlank() || dingUserId.length() > 150
                || displayName == null || displayName.isBlank() || displayName.length() > 100) {
            throw new IllegalArgumentException("Directory user identifiers and name are required");
        }
        mobile = optional(mobile, 32);
        email = optional(email, 150);
        unionId = optional(unionId, 150);
        reportedUpdateTime = optional(reportedUpdateTime, 100);
    }

    private static String optional(String value, int limit) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String result = value.trim();
        if (result.length() > limit || result.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Directory field exceeds its contract");
        }
        return result;
    }
}

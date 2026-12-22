package io.saasforge.notification.application.recipient.iam;

import io.saasforge.error.ErrorType;
import io.saasforge.notification.application.NotificationException;

import java.util.List;
import java.util.Map;
import java.util.Set;

public final class IamAudienceConfigParser {

    private static final Set<String> SUPPORTED_FIELDS = Set.of(
            "audienceMode",
            "userIds",
            "roleIds",
            "orgIds",
            "includeChildOrgs",
            "onlyActiveUsers"
    );

    public IamAudienceConfig parse(Map<String, Object> payload) {
        Map<String, Object> config = payload == null ? Map.of() : payload;
        if (!SUPPORTED_FIELDS.containsAll(config.keySet())) {
            throw invalid("iam audience config contains unsupported fields");
        }
        IamAudienceMode audienceMode = audienceMode(config.get("audienceMode"));
        List<Long> userIds = ids(config.get("userIds"), "userIds");
        List<Long> roleIds = ids(config.get("roleIds"), "roleIds");
        List<Long> orgIds = ids(config.get("orgIds"), "orgIds");
        boolean includeChildOrgs = booleanValue(config.get("includeChildOrgs"), false, "includeChildOrgs");
        boolean onlyActiveUsers = booleanValue(config.get("onlyActiveUsers"), true, "onlyActiveUsers");

        if (!onlyActiveUsers) {
            throw invalid("onlyActiveUsers must be true");
        }
        if (audienceMode == IamAudienceMode.SELECTED
                && userIds.isEmpty()
                && roleIds.isEmpty()
                && orgIds.isEmpty()) {
            throw invalid("at least one audience selector is required");
        }
        if (audienceMode == IamAudienceMode.ALL_ACTIVE_USERS
                && (!userIds.isEmpty() || !roleIds.isEmpty() || !orgIds.isEmpty())) {
            throw invalid("all active users audience cannot contain selectors");
        }
        return new IamAudienceConfig(
                audienceMode,
                userIds,
                roleIds,
                orgIds,
                includeChildOrgs,
                true
        );
    }

    private static IamAudienceMode audienceMode(Object value) {
        if (!(value instanceof String rawMode) || rawMode.isBlank()) {
            throw invalid("audienceMode is required");
        }
        try {
            return IamAudienceMode.valueOf(rawMode);
        } catch (IllegalArgumentException exception) {
            throw invalid("audienceMode is invalid");
        }
    }

    private static List<Long> ids(Object value, String fieldName) {
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?> rawValues)) {
            throw invalid(fieldName + " must be an array");
        }
        return rawValues.stream()
                .map(rawValue -> id(rawValue, fieldName))
                .toList();
    }

    private static Long id(Object value, String fieldName) {
        Long id = switch (value) {
            case String text when !text.isBlank() -> parseLong(text, fieldName);
            case Byte number -> number.longValue();
            case Short number -> number.longValue();
            case Integer number -> number.longValue();
            case Long number -> number;
            default -> throw invalid(fieldName + " must contain positive ids");
        };
        if (id <= 0) {
            throw invalid(fieldName + " must contain positive ids");
        }
        return id;
    }

    private static Long parseLong(String value, String fieldName) {
        try {
            return Long.valueOf(value);
        } catch (NumberFormatException exception) {
            throw invalid(fieldName + " must contain positive ids");
        }
    }

    private static boolean booleanValue(Object value, boolean defaultValue, String fieldName) {
        if (value == null) {
            return defaultValue;
        }
        if (value instanceof Boolean booleanValue) {
            return booleanValue;
        }
        throw invalid(fieldName + " must be boolean");
    }

    private static NotificationException invalid(String message) {
        return new NotificationException(ErrorType.BAD_REQUEST, "NOTIFICATION_IAM_AUDIENCE_INVALID", message);
    }
}

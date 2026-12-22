package io.saasforge.notification.domain;

import java.util.regex.Pattern;

/** Logical reference only; target ownership and availability belong to the dispatch port. */
public final class NotificationMqTargetCode {
    private static final Pattern CODE = Pattern.compile("[a-z0-9][a-z0-9._-]{1,127}");

    private NotificationMqTargetCode() { }

    public static String optional(String value) {
        if (value != null && !CODE.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid notification MQ target code");
        }
        return value;
    }
}

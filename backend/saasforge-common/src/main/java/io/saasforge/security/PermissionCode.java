package io.saasforge.security;

import java.util.Objects;
import java.util.regex.Pattern;

/** Canonical module, resource and action identity, independent from data-scope evaluation. */
public record PermissionCode(String module, String resource, String action) {
    private static final Pattern SEGMENT = Pattern.compile("[a-z][a-z0-9-]*");

    public PermissionCode {
        requireSegment(module, "module");
        requireSegment(resource, "resource");
        if (!"*".equals(action)) requireSegment(action, "action");
    }

    public static PermissionCode parse(String value) {
        Objects.requireNonNull(value, "permission code");
        String[] segments = value.split(":", -1);
        if (segments.length != 3) {
            throw new IllegalArgumentException("permission code must be module:resource:action");
        }
        return new PermissionCode(segments[0], segments[1], segments[2]);
    }

    public String resourceCode() {
        return module + ":" + resource;
    }

    public boolean wildcard() {
        return "*".equals(action);
    }

    private static void requireSegment(String value, String field) {
        if (value == null || !SEGMENT.matcher(value).matches()) {
            throw new IllegalArgumentException("permission " + field + " must use lowercase letters, digits or hyphens");
        }
    }
}

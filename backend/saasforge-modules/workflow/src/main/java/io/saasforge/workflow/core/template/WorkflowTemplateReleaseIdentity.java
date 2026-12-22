package io.saasforge.workflow.core.template;

import java.util.Objects;
import java.util.regex.Pattern;

final class WorkflowTemplateReleaseIdentity {
    private static final Pattern SHA_256 = Pattern.compile("^sha256:[0-9a-f]{64}$");
    private WorkflowTemplateReleaseIdentity() { }

    static void validate(Long templateId, Long appId, Long tenantId, String flowCode, int version, String digest) {
        requirePositive(templateId, "templateId");
        requirePositive(appId, "appId");
        if (tenantId != null && tenantId <= 0) {
            throw new IllegalArgumentException("tenantId must be positive when present");
        }
        if (flowCode == null || flowCode.isBlank()) {
            throw new IllegalArgumentException("flowCode must not be blank");
        }
        if (version < 1) {
            throw new IllegalArgumentException("version must be at least 1");
        }
        if (digest == null || !SHA_256.matcher(digest).matches()) {
            throw new IllegalArgumentException("authoringDigest must be a lowercase SHA-256 digest");
        }
    }

    private static void requirePositive(Long value, String name) {
        Objects.requireNonNull(value, name + " must not be null");
        if (value <= 0) { throw new IllegalArgumentException(name + " must be positive"); }
    }
}

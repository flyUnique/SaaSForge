package io.saasforge.sandbox.core.metadata;


import io.saasforge.sandbox.core.scope.SandboxMetadataScope;

import java.time.Instant;
import java.util.Objects;

public record SandboxTemplate(
        Long id,
        SandboxMetadataScope scope,
        String code,
        Integer version,
        String digest,
        String templateSnapshot,
        boolean enabled,
        Instant publishedAt
) {

    public SandboxTemplate {
        requirePositive(id, "id");
        Objects.requireNonNull(scope, "scope must not be null");
        requireText(code, "code");
        if (version == null || version <= 0) {
            throw new IllegalArgumentException("version must be positive");
        }
        requireDigest(digest, "digest");
        templateSnapshot = SandboxTemplateSpec.fromJson(templateSnapshot).canonicalJson();
        Objects.requireNonNull(publishedAt, "publishedAt must not be null");
    }

    public SandboxTemplateSpec spec() {
        return SandboxTemplateSpec.fromJson(templateSnapshot);
    }

    private static void requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }

    private static void requireDigest(String value, String name) {
        requireText(value, name);
        if (!value.matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException(name + " must be a sha256 digest");
        }
    }
}

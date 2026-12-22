package io.saasforge.ai.core;

import io.saasforge.metadata.MetadataScope;

import java.time.Instant;
import java.util.Objects;

/** APP and GLOBAL model configuration. Only registered SYS_USER actors may maintain it. */
public record AiManagedModelProfile(Long id, Long appId, String code, AiModelProfileSettings settings,
        boolean enabled, Long versionNo, Long createdBy, Long updatedBy, Instant createdAt, Instant updatedAt,
        MetadataScope metadataScope, String gatewayKey) {
    public AiManagedModelProfile {
        requireId(id, "id");
        switch (Objects.requireNonNull(metadataScope, "metadataScope must not be null")) {
            case APP -> {
                requireId(appId, "appId");
                if (gatewayKey != null) throw new IllegalArgumentException("APP model cannot have a gateway key");
            }
            case GLOBAL -> {
                if (appId != null || gatewayKey == null || !gatewayKey.matches("[0-9a-f]{64}")) {
                    throw new IllegalArgumentException("GLOBAL model requires a gateway key and an empty appId");
                }
            }
            default -> throw new IllegalArgumentException("unsupported AI model metadata scope");
        }
        requireId(createdBy, "createdBy"); requireId(updatedBy, "updatedBy");
        code = requireCode(code);
        Objects.requireNonNull(settings, "settings must not be null");
        if (versionNo == null || versionNo < 0) throw new IllegalArgumentException("versionNo must not be negative");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
    }
    public AiManagedModelProfile change(AiModelProfileSettings next, boolean nextEnabled, Long actor, Instant at) {
        return new AiManagedModelProfile(id, appId, code, next, nextEnabled, Math.addExact(versionNo, 1L),
                createdBy, actor, createdAt, at, metadataScope, gatewayKey);
    }
    public static Long requireId(Long value, String field) {
        if (value == null || value <= 0) throw new IllegalArgumentException(field + " must be positive");
        return value;
    }
    public static String requireCode(String value) {
        if (value == null || value.isBlank() || value.trim().length() > 100
                || !value.trim().matches("[A-Za-z0-9][A-Za-z0-9._-]*")) {
            throw new IllegalArgumentException("code must contain 1..100 letters, digits, dots, underscores or hyphens");
        }
        return value.trim();
    }
}

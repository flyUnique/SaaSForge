package io.saasforge.file.domain;

import java.time.Instant;
import java.util.Objects;

public record FileBinding(
        Long bindingId,
        Long tenantId,
        Long sourceAppId,
        Long fileId,
        String bizType,
        String bizId,
        String bizRole,
        FileVisibility visibility,
        Integer sortOrder,
        FileActorType boundByType,
        Long boundById,
        Instant boundAt,
        Instant unboundAt,
        String boundExecutionReference,
        FileActorType unboundByType,
        Long unboundById,
        String unboundExecutionReference
) {
    public FileBinding {
        Objects.requireNonNull(bindingId, "bindingId must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        if (sourceAppId == null || sourceAppId <= 0) {
            throw new IllegalArgumentException("sourceAppId must be positive");
        }
        Objects.requireNonNull(fileId, "fileId must not be null");
        requireText(bizType, "bizType must not be blank");
        requireText(bizId, "bizId must not be blank");
        requireText(bizRole, "bizRole must not be blank");
        Objects.requireNonNull(visibility, "visibility must not be null");
        sortOrder = sortOrder == null ? 0 : sortOrder;
        Objects.requireNonNull(boundByType, "boundByType must not be null");
        requireActor(boundByType, boundById, boundExecutionReference);
        if (unboundAt == null) {
            if (unboundByType != null || unboundById != null || unboundExecutionReference != null) {
                throw new IllegalArgumentException("active binding cannot declare an unbind actor");
            }
        } else {
            requireActor(unboundByType, unboundById, unboundExecutionReference);
        }
        Objects.requireNonNull(boundAt, "boundAt must not be null");
    }

    public boolean matches(String bizType, String bizId) {
        return this.bizType.equals(bizType) && this.bizId.equals(bizId) && unboundAt == null;
    }

    public boolean matchesRole(String bizType, String bizId, String bizRole) {
        return matches(bizType, bizId) && this.bizRole.equals(bizRole);
    }

    public FileBinding unbind(FileActorType actorType, Long actorId, String executionReference, Instant unboundAt) {
        Objects.requireNonNull(unboundAt, "unboundAt must not be null");
        if (this.unboundAt != null) {
            return this;
        }
        return new FileBinding(
                bindingId,
                tenantId,
                sourceAppId,
                fileId,
                bizType,
                bizId,
                bizRole,
                visibility,
                sortOrder,
                boundByType,
                boundById,
                boundAt,
                unboundAt,
                boundExecutionReference,
                actorType,
                actorId,
                executionReference
        );
    }

    private static void requireActor(FileActorType type, Long id, String executionReference) {
        Objects.requireNonNull(type, "binding actor type must not be null");
        if (id == null) {
            if (type != FileActorType.SYSTEM) {
                throw new IllegalArgumentException("registered binding actor ID is required");
            }
            requireText(executionReference, "binding execution reference is required");
        } else if (id <= 0) {
            throw new IllegalArgumentException("registered binding actor ID must be positive");
        }
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}

package io.saasforge.ai.core;

import java.util.Objects;

public record AiInvocationPayloadContext(
        Long sourceAppId,
        Long tenantId,
        Long invocationId,
        AiInvocationType invocationType,
        Purpose purpose
) {

    public AiInvocationPayloadContext {
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(invocationId, "invocationId must not be null");
        if (sourceAppId <= 0 || tenantId <= 0 || invocationId <= 0) {
            throw new IllegalArgumentException("AI payload scope and identity must be positive");
        }
        Objects.requireNonNull(invocationType, "invocationType must not be null");
        Objects.requireNonNull(purpose, "purpose must not be null");
    }

    public enum Purpose {
        REQUEST,
        RESPONSE
    }
}

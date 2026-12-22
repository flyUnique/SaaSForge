package io.saasforge.ai.port;

import com.fasterxml.jackson.annotation.JsonIgnore;
import io.saasforge.common.http.ProviderHttpCredentials;

import java.util.Objects;

public record AiModelInvocationContext(
        Long sourceAppId,
        Long tenantId,
        String traceId,
        @JsonIgnore ProviderHttpCredentials.Attempt attempt
) {

    public AiModelInvocationContext(Long sourceAppId, Long tenantId, String traceId) {
        this(sourceAppId, tenantId, traceId, null);
    }

    public AiModelInvocationContext {
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        if (attempt != null && (!sourceAppId.equals(attempt.sourceAppId()) || !tenantId.equals(attempt.tenantId()))) {
            throw new IllegalArgumentException("AI invocation scope mismatch");
        }
        traceId = traceId == null || traceId.isBlank() ? null : traceId.trim();
    }
}

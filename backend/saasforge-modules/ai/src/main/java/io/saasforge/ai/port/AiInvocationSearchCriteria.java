package io.saasforge.ai.port;

import io.saasforge.ai.core.AiInvocationStatus;
import io.saasforge.ai.core.AiInvocationType;

import java.time.Instant;

public record AiInvocationSearchCriteria(
        AiInvocationType invocationType,
        AiInvocationStatus status,
        String providerCode,
        String modelName,
        String bizType,
        String bizId,
        Instant createdFrom,
        Instant createdTo
) {
    public AiInvocationSearchCriteria {
        providerCode = normalize(providerCode);
        modelName = normalize(modelName);
        bizType = normalize(bizType);
        bizId = normalize(bizId);
        if (createdFrom != null && createdTo != null && !createdFrom.isBefore(createdTo)) {
            throw new IllegalArgumentException("createdFrom must be before createdTo");
        }
    }

    public boolean empty() {
        return invocationType == null && status == null && providerCode == null && modelName == null
                && bizType == null && bizId == null && createdFrom == null && createdTo == null;
    }

    public static AiInvocationSearchCriteria emptyCriteria() {
        return new AiInvocationSearchCriteria(null, null, null, null, null, null, null, null);
    }

    private static String normalize(String value) {
        if (value == null) return null;
        String normalized = value.trim();
        return normalized.isEmpty() ? null : normalized;
    }
}

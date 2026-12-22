package io.saasforge.app.retention.web;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.saasforge.retention.application.CreateRetentionHoldCommand;
import io.saasforge.security.SecurityContext;

import java.time.Instant;
import java.util.Objects;

public final class CreateDataRetentionHoldRequest {

    private final Long tenantId;
    private final String targetCode;
    private final Long resourceId;
    private final String reason;
    private final Instant holdUntil;

    @JsonCreator
    public CreateDataRetentionHoldRequest(
            @JsonProperty("tenantId") Long tenantId,
            @JsonProperty("targetCode") String targetCode,
            @JsonProperty("resourceId") Long resourceId,
            @JsonProperty("reason") String reason,
            @JsonProperty("holdUntil") Instant holdUntil
    ) {
        this.tenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
        if (tenantId < 1) {
            throw new IllegalArgumentException("tenantId must be positive");
        }
        if (targetCode == null || targetCode.isBlank()) {
            throw new IllegalArgumentException("targetCode must not be blank");
        }
        if (resourceId != null && resourceId < 1) {
            throw new IllegalArgumentException("resourceId must be positive");
        }
        if (reason == null || reason.isBlank() || reason.length() > 500) {
            throw new IllegalArgumentException("reason must contain between 1 and 500 characters");
        }
        this.targetCode = targetCode;
        this.resourceId = resourceId;
        this.reason = reason;
        this.holdUntil = holdUntil;
    }

    @JsonAnySetter
    public void rejectUnknownField(String fieldName, Object value) {
        throw new IllegalArgumentException("unsupported data retention hold field: " + fieldName);
    }

    public CreateRetentionHoldCommand toCommand(SecurityContext context) {
        Objects.requireNonNull(context, "context must not be null");
        return new CreateRetentionHoldCommand(
                context.appId(),
                tenantId,
                targetCode,
                resourceId,
                reason,
                holdUntil
        );
    }
}

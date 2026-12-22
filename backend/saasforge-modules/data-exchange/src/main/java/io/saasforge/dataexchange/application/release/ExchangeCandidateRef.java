package io.saasforge.dataexchange.application.release;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeInstallationReference;

import java.util.Objects;

/** Exact owned installation identity; operation tenant is separate from metadata ownership. */
public record ExchangeCandidateRef(
        NativeMetadataOwner owner,
        ExchangeResourceType type,
        @JsonSerialize(using = ToStringSerializer.class) Long resourceId,
        @JsonSerialize(using = ToStringSerializer.class) Long versionId,
        NativeInstallationReference preparation,
        @JsonSerialize(using = ToStringSerializer.class) Long operationTenantId,
        String stepKey
) {
    public ExchangeCandidateRef {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(type, "type");
        if (owner.scope().equals(MetadataScope.GLOBAL)) throw new IllegalArgumentException("EXCHANGE_CANDIDATE_OWNER_INVALID");
        positive(resourceId, "resourceId");
        positive(versionId, "versionId");
        Objects.requireNonNull(preparation, "preparation");
        positive(operationTenantId, "operationTenantId");
        if (stepKey == null || stepKey.isBlank() || !stepKey.equals(stepKey.trim()) || stepKey.length() > 1000) {
            throw new IllegalArgumentException("EXCHANGE_CANDIDATE_STEP_INVALID");
        }
    }

    static Long positive(Long value, String name) {
        if (value == null || value <= 0) throw new IllegalArgumentException(name + " must be positive");
        return value;
    }
}

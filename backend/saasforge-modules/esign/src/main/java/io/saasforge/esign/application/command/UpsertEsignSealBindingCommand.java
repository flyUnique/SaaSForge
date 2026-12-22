package io.saasforge.esign.application.command;

import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignProviderBindingStatus;

import java.util.Objects;

public record UpsertEsignSealBindingCommand(
        Long bindingId,
        Long versionNo,
        EsignProvider provider,
        Long sealProfileId,
        String providerSealId,
        EsignProviderBindingStatus status
) {

    public UpsertEsignSealBindingCommand {
        Objects.requireNonNull(provider, "provider must not be null");
        Objects.requireNonNull(status, "status must not be null");
        if (sealProfileId == null || sealProfileId <= 0) {
            throw new IllegalArgumentException("sealProfileId must be positive");
        }
        if ((bindingId == null) != (versionNo == null)) {
            throw new IllegalArgumentException("bindingId and versionNo must be provided together");
        }
        if (bindingId != null && (bindingId <= 0 || versionNo < 0)) {
            throw new IllegalArgumentException("bindingId must be positive and versionNo must not be negative");
        }
    }
}

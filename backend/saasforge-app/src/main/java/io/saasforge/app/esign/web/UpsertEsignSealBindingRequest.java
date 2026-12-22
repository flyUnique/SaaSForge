package io.saasforge.app.esign.web;

import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignProviderBindingStatus;

public record UpsertEsignSealBindingRequest(
        String id,
        String versionNo,
        EsignProvider provider,
        String sealProfileId,
        String providerSealId,
        EsignProviderBindingStatus status
) {
}

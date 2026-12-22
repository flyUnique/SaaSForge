package io.saasforge.app.esign.web;

import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignSubjectRef;

public record EsignProviderReadinessRequest(
        EsignProvider provider,
        EsignSubjectRef accountSubjectRef,
        EsignSubjectRef organizationSubjectRef,
        EsignSubjectRef sealSubjectRef
) {
}

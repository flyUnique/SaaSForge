package io.saasforge.esign.application.command;

import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignSubjectRef;

import java.util.Objects;

public record EsignProviderReadinessCommand(
        EsignProvider provider,
        EsignSubjectRef accountSubjectRef,
        EsignSubjectRef organizationSubjectRef,
        EsignSubjectRef sealSubjectRef
) {

    public EsignProviderReadinessCommand {
        Objects.requireNonNull(provider, "provider must not be null");
    }
}

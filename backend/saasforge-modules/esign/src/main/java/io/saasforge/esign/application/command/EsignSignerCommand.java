package io.saasforge.esign.application.command;

import io.saasforge.esign.domain.EsignSignerType;
import io.saasforge.esign.domain.EsignSubjectRef;

import java.util.Objects;

public record EsignSignerCommand(
        String signerKey,
        EsignSignerType signerType,
        String signerRole,
        String name,
        String mobile,
        String email,
        String organizationName,
        String organizationCertNo,
        String legalRepresentativeName,
        String operatorName,
        String operatorMobile,
        String refType,
        String refId,
        Integer signOrder,
        boolean required,
        EsignSubjectRef accountSubjectRef,
        EsignSubjectRef organizationSubjectRef,
        EsignSubjectRef sealSubjectRef
) {
    public EsignSignerCommand {
        Objects.requireNonNull(signerType, "signerType must not be null");
        requireText(signerKey, "signerKey must not be blank");
        requireText(signerRole, "signerRole must not be blank");
        requireText(refType, "refType must not be blank");
        requireText(refId, "refId must not be blank");
        if (signOrder != null && signOrder <= 0) throw new IllegalArgumentException("signOrder must be positive when present");
    }
    private static void requireText(String value, String message) { if (value == null || value.isBlank()) throw new IllegalArgumentException(message); }
}

package io.saasforge.esign.application.command;

import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignProviderBindingStatus;
import io.saasforge.esign.domain.EsignProviderSubjectType;

import java.util.Objects;

public record UpsertEsignSubjectBindingCommand(
        Long bindingId,
        Long versionNo,
        EsignProvider provider,
        EsignProviderSubjectType subjectType,
        String subjectId,
        String providerAccountId,
        String providerOrganizationId,
        EsignProviderBindingStatus status
) {

    public UpsertEsignSubjectBindingCommand {
        Objects.requireNonNull(provider, "provider must not be null");
        Objects.requireNonNull(subjectType, "subjectType must not be null");
        Objects.requireNonNull(status, "status must not be null");
        if (subjectId == null || subjectId.isBlank()) {
            throw new IllegalArgumentException("subjectId must not be blank");
        }
        subjectId = subjectId.trim();
        requireUpdatePair(bindingId, versionNo);
    }

    private static void requireUpdatePair(Long bindingId, Long versionNo) {
        if ((bindingId == null) != (versionNo == null)) {
            throw new IllegalArgumentException("bindingId and versionNo must be provided together");
        }
        if (bindingId != null && (bindingId <= 0 || versionNo < 0)) {
            throw new IllegalArgumentException("bindingId must be positive and versionNo must not be negative");
        }
    }
}

package io.saasforge.app.esign.web;

import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignProviderBindingStatus;
import io.saasforge.esign.domain.EsignProviderSubjectType;

public record UpsertEsignSubjectBindingRequest(
        String id,
        String versionNo,
        EsignProvider provider,
        EsignProviderSubjectType subjectType,
        String subjectId,
        String providerAccountId,
        String providerOrganizationId,
        EsignProviderBindingStatus status
) {
}

package io.saasforge.app.esign.web;

import io.saasforge.esign.application.EsignProviderBindingCatalog.SealBindingView;
import io.saasforge.esign.application.EsignProviderBindingCatalog.SubjectBindingView;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignProviderBindingStatus;
import io.saasforge.esign.domain.EsignProviderSealBinding;
import io.saasforge.esign.domain.EsignProviderSubjectBinding;
import io.saasforge.esign.domain.EsignProviderSubjectType;

public final class EsignProviderBindingResponse {

    private EsignProviderBindingResponse() {
    }

    public record Subject(
            Long id,
            EsignProvider provider,
            EsignProviderSubjectType subjectType,
            String subjectId,
            String providerAccountIdMasked,
            String providerOrganizationIdMasked,
            EsignProviderBindingStatus status,
            long versionNo
    ) {
        static Subject from(SubjectBindingView view) {
            return new Subject(
                    view.id(), view.provider(), view.subjectType(), view.subjectId(),
                    mask(view.providerAccountId()), mask(view.providerOrganizationId()), view.status(), view.versionNo()
            );
        }

        static Subject from(EsignProviderSubjectBinding binding) {
            return new Subject(
                    binding.id(), binding.provider(), binding.subjectType(), binding.subjectId(),
                    mask(binding.providerAccountId()), mask(binding.providerOrganizationId()),
                    binding.status(), binding.versionNo()
            );
        }
    }

    public record Seal(
            Long id,
            EsignProvider provider,
            Long sealProfileId,
            String providerSealIdMasked,
            EsignProviderBindingStatus status,
            long versionNo
    ) {
        static Seal from(SealBindingView view) {
            return new Seal(
                    view.id(), view.provider(), view.sealProfileId(), mask(view.providerSealId()),
                    view.status(), view.versionNo()
            );
        }

        static Seal from(EsignProviderSealBinding binding) {
            return new Seal(
                    binding.id(), binding.provider(), binding.sealProfileId(), mask(binding.providerSealId()),
                    binding.status(), binding.versionNo()
            );
        }
    }

    private static String mask(String value) {
        if (value == null || value.contains("****")) {
            return value;
        }
        if (value.length() <= 4) {
            return "****";
        }
        return value.substring(0, 2) + "****" + value.substring(value.length() - 2);
    }
}

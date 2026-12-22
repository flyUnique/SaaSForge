package io.saasforge.esign.application;

import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignProviderBindingStatus;
import io.saasforge.esign.domain.EsignProviderSealBinding;
import io.saasforge.esign.domain.EsignProviderSubjectBinding;
import io.saasforge.esign.domain.EsignProviderSubjectType;

import java.util.List;
import java.util.Objects;

public record EsignProviderBindingCatalog(
        List<SubjectBindingView> subjectBindings,
        List<SealBindingView> sealBindings
) {

    public EsignProviderBindingCatalog {
        subjectBindings = List.copyOf(Objects.requireNonNull(subjectBindings, "subjectBindings must not be null"));
        sealBindings = List.copyOf(Objects.requireNonNull(sealBindings, "sealBindings must not be null"));
    }

    public static EsignProviderBindingCatalog from(
            List<EsignProviderSubjectBinding> subjects,
            List<EsignProviderSealBinding> seals,
            boolean exposeProviderIds
    ) {
        return new EsignProviderBindingCatalog(
                subjects.stream().map(binding -> SubjectBindingView.from(binding, exposeProviderIds)).toList(),
                seals.stream().map(binding -> SealBindingView.from(binding, exposeProviderIds)).toList()
        );
    }

    public record SubjectBindingView(
            Long id,
            Long appId,
            EsignProvider provider,
            EsignProviderSubjectType subjectType,
            String subjectId,
            String providerAccountId,
            String providerOrganizationId,
            EsignProviderBindingStatus status,
            long versionNo
    ) {
        private static SubjectBindingView from(EsignProviderSubjectBinding binding, boolean exposeProviderIds) {
            return new SubjectBindingView(
                    binding.id(), binding.appId(), binding.provider(), binding.subjectType(), binding.subjectId(),
                    visible(binding.providerAccountId(), exposeProviderIds),
                    visible(binding.providerOrganizationId(), exposeProviderIds), binding.status(), binding.versionNo()
            );
        }
    }

    public record SealBindingView(
            Long id,
            Long appId,
            EsignProvider provider,
            Long sealProfileId,
            String providerSealId,
            EsignProviderBindingStatus status,
            long versionNo
    ) {
        private static SealBindingView from(EsignProviderSealBinding binding, boolean exposeProviderIds) {
            return new SealBindingView(
                    binding.id(), binding.appId(), binding.provider(), binding.sealProfileId(),
                    visible(binding.providerSealId(), exposeProviderIds), binding.status(), binding.versionNo()
            );
        }
    }

    private static String visible(String value, boolean expose) {
        if (value == null || expose) {
            return value;
        }
        if (value.length() <= 4) {
            return "****";
        }
        return value.substring(0, 2) + "****" + value.substring(value.length() - 2);
    }
}

package io.saasforge.esign.application;

import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignProviderBindingStatus;
import io.saasforge.esign.domain.EsignProviderSealBinding;
import io.saasforge.esign.domain.EsignProviderSubjectBinding;
import io.saasforge.esign.domain.EsignProviderSubjectType;
import io.saasforge.esign.domain.EsignResolvedProviderBinding;
import io.saasforge.esign.domain.EsignSubjectRef;
import io.saasforge.esign.domain.EsignSubjectRefType;
import io.saasforge.esign.port.EsignProviderSealBindingRepository;
import io.saasforge.esign.port.EsignProviderSubjectBindingRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class EsignProviderBindingResolverTest {

    private final EsignProviderSubjectBindingRepository subjectRepository =
            mock(EsignProviderSubjectBindingRepository.class);
    private final EsignProviderSealBindingRepository sealRepository = mock(EsignProviderSealBindingRepository.class);
    private final EsignProviderBindingResolver resolver =
            new EsignProviderBindingResolver(subjectRepository, sealRepository);

    @Test
    void resolvesAccountOrganizationAndSealFromThreeLogicalReferences() {
        when(subjectRepository.findActive(
                1L, EsignProvider.ESIGNBAO, EsignProviderSubjectType.SIGNER_PROFILE, "1201"))
                .thenReturn(Optional.of(subjectBinding(
                        21L, EsignProviderSubjectType.SIGNER_PROFILE, "1201", "account-1201", null)));
        when(subjectRepository.findActive(
                1L, EsignProvider.ESIGNBAO, EsignProviderSubjectType.SIGNING_ENTITY, "1101"))
                .thenReturn(Optional.of(subjectBinding(
                        22L, EsignProviderSubjectType.SIGNING_ENTITY, "1101", null, "org-1101")));
        when(sealRepository.findActive(1L, EsignProvider.ESIGNBAO, 1301L))
                .thenReturn(Optional.of(sealBinding(23L, 1301L, "seal-1301")));

        EsignResolvedProviderBinding resolved = resolver.resolve(
                1L,
                EsignProvider.ESIGNBAO,
                new EsignSubjectRef(EsignSubjectRefType.CONTRACT_SIGNER_PROFILE, "1201"),
                new EsignSubjectRef(EsignSubjectRefType.CONTRACT_SIGNING_ENTITY, "1101"),
                new EsignSubjectRef(EsignSubjectRefType.CONTRACT_SEAL_PROFILE, "1301")
        );

        assertThat(resolved.providerAccountId()).isEqualTo("account-1201");
        assertThat(resolved.providerOrganizationId()).isEqualTo("org-1101");
        assertThat(resolved.providerSealId()).isEqualTo("seal-1301");
    }

    @Test
    void acceptsInlineCustomerSignerWithoutLogicalReferences() {
        assertThat(resolver.resolve(1L, EsignProvider.ESIGNBAO, null, null, null))
                .isEqualTo(new EsignResolvedProviderBinding(null, null, null));
    }

    @Test
    void rejectsMissingOrDisabledOrganizationBinding() {
        when(subjectRepository.findActive(
                1L, EsignProvider.ESIGNBAO, EsignProviderSubjectType.SIGNING_ENTITY, "1101"))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> resolver.resolve(
                1L,
                EsignProvider.ESIGNBAO,
                null,
                new EsignSubjectRef(EsignSubjectRefType.CONTRACT_SIGNING_ENTITY, "1101"),
                null
        ))
                .isInstanceOf(EsignException.class)
                .hasMessageContaining("provider organization binding is unavailable");
    }

    @Test
    void rejectsReferenceUsedForWrongBindingSlot() {
        assertThatThrownBy(() -> resolver.resolve(
                1L,
                EsignProvider.ESIGNBAO,
                new EsignSubjectRef(EsignSubjectRefType.CONTRACT_SIGNING_ENTITY, "1101"),
                null,
                null
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("accountSubjectRef");
    }

    private static EsignProviderSubjectBinding subjectBinding(
            Long id,
            EsignProviderSubjectType type,
            String subjectId,
            String providerAccountId,
            String providerOrganizationId
    ) {
        return new EsignProviderSubjectBinding(
                id, 1L, EsignProvider.ESIGNBAO, type, subjectId, providerAccountId, providerOrganizationId,
                EsignProviderBindingStatus.ACTIVE, Instant.EPOCH, Instant.EPOCH, 0L
        );
    }

    private static EsignProviderSealBinding sealBinding(Long id, Long sealProfileId, String providerSealId) {
        return new EsignProviderSealBinding(
                id, 1L, EsignProvider.ESIGNBAO, sealProfileId, providerSealId,
                EsignProviderBindingStatus.ACTIVE, Instant.EPOCH, Instant.EPOCH, 0L
        );
    }
}

package io.saasforge.contract.adapter.esign;

import io.saasforge.contract.domain.ContractSealProfile;
import io.saasforge.contract.domain.ContractSignerProfile;
import io.saasforge.contract.domain.ContractSigningEntity;
import io.saasforge.contract.domain.ContractSigningIdentityStatus;
import io.saasforge.contract.port.ContractSealProfileRepository;
import io.saasforge.contract.port.ContractSignerProfileRepository;
import io.saasforge.contract.port.ContractSigningEntityRepository;
import io.saasforge.esign.domain.EsignSubjectRefType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ContractEsignBindingSubjectResolverTest {

    private final ContractSigningEntityRepository entityRepository = mock(ContractSigningEntityRepository.class);
    private final ContractSignerProfileRepository signerRepository = mock(ContractSignerProfileRepository.class);
    private final ContractSealProfileRepository sealRepository = mock(ContractSealProfileRepository.class);
    private final ContractEsignBindingSubjectResolver resolver =
            new ContractEsignBindingSubjectResolver(entityRepository, signerRepository, sealRepository);

    @Test
    void resolvesOnlyActiveSubjectsWithinRequestedApp() {
        when(entityRepository.findById(1L, 1101L)).thenReturn(Optional.of(signingEntity(1L)));
        when(signerRepository.findById(1L, 1201L)).thenReturn(Optional.of(signerProfile()));
        when(sealRepository.findById(1L, 1301L)).thenReturn(Optional.of(sealProfile()));

        assertThat(resolver.exists(1L, EsignSubjectRefType.CONTRACT_SIGNING_ENTITY, "1101")).isTrue();
        assertThat(resolver.exists(1L, EsignSubjectRefType.CONTRACT_SIGNER_PROFILE, "1201")).isTrue();
        assertThat(resolver.exists(1L, EsignSubjectRefType.CONTRACT_SEAL_PROFILE, "1301")).isTrue();
        assertThat(resolver.exists(2L, EsignSubjectRefType.CONTRACT_SIGNING_ENTITY, "1101")).isFalse();
    }

    @Test
    void rejectsDisabledAndMalformedSubjects() {
        when(entityRepository.findById(1L, 1101L)).thenReturn(Optional.of(new ContractSigningEntity(
                1101L, 1L, "SAASFORGE", "Platform Console Limited", null, null, null,
                ContractSigningIdentityStatus.DISABLED, Instant.EPOCH, Instant.EPOCH, 1L)));

        assertThat(resolver.exists(1L, EsignSubjectRefType.CONTRACT_SIGNING_ENTITY, "1101")).isFalse();
        assertThat(resolver.exists(1L, EsignSubjectRefType.CONTRACT_SIGNING_ENTITY, "not-a-long")).isFalse();
    }

    private static ContractSigningEntity signingEntity(Long appId) {
        return new ContractSigningEntity(
                1101L, appId, "SAASFORGE", "Platform Console Limited", null, null, null,
                ContractSigningIdentityStatus.ACTIVE, Instant.EPOCH, Instant.EPOCH, 0L
        );
    }

    private static ContractSignerProfile signerProfile() {
        return new ContractSignerProfile(
                1201L, 1L, "DIRECTOR", "Director", null, null,
                ContractSigningIdentityStatus.ACTIVE, Instant.EPOCH, Instant.EPOCH, 0L
        );
    }

    private static ContractSealProfile sealProfile() {
        return new ContractSealProfile(
                1301L, 1L, 1101L, "COMPANY_SEAL", "Company seal", "CONTRACT_SIGNING",
                ContractSigningIdentityStatus.ACTIVE, Instant.EPOCH, Instant.EPOCH, 0L
        );
    }
}

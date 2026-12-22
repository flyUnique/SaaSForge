package io.saasforge.contract.adapter.persistence.mybatis;

import io.saasforge.contract.domain.ContractSigningEntity;
import io.saasforge.contract.port.ContractSigningEntityRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ContractSigningIdentityRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-08-09T08:00:00Z");

    @Test
    void entityReadsAndUpdatesAreAlwaysScopedByAppAndExpectedVersion() {
        ContractSigningEntityMapper entityMapper = mock(ContractSigningEntityMapper.class);
        ContractSignerProfileMapper signerMapper = mock(ContractSignerProfileMapper.class);
        ContractSigningAuthorizationMapper authorizationMapper = mock(ContractSigningAuthorizationMapper.class);
        ContractSealProfileMapper sealMapper = mock(ContractSealProfileMapper.class);
        ContractSigningEntityEntity stored = ContractEntityConverter.toEntity(entity());
        when(entityMapper.selectByAppIdAndId(1L, 1101L)).thenReturn(stored);
        when(entityMapper.updateByAppIdAndVersion(
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.eq(0L)
        )).thenReturn(1);
        MybatisPlusContractSigningIdentityRepositories repositories =
                new MybatisPlusContractSigningIdentityRepositories(
                        entityMapper,
                        signerMapper,
                        authorizationMapper,
                        sealMapper
                );
        ContractSigningEntityRepository repository = repositories.entities();

        ContractSigningEntity loaded = repository.findById(1L, 1101L).orElseThrow();
        ContractSigningEntity updated = loaded.updateDetails(
                "SAASFORGE_HK",
                "Platform Console HK Limited",
                "CR-1002",
                "HK",
                "Wan Chai",
                NOW.plusSeconds(1)
        );

        assertThat(repository.update(updated, 0L)).isTrue();
        verify(entityMapper).selectByAppIdAndId(1L, 1101L);
        ArgumentCaptor<ContractSigningEntityEntity> entityCaptor =
                ArgumentCaptor.forClass(ContractSigningEntityEntity.class);
        verify(entityMapper).updateByAppIdAndVersion(entityCaptor.capture(), org.mockito.ArgumentMatchers.eq(0L));
        assertThat(entityCaptor.getValue().getAppId()).isEqualTo(1L);
        assertThat(entityCaptor.getValue().getId()).isEqualTo(1101L);
        assertThat(entityCaptor.getValue().getVersionNo()).isEqualTo(1L);
    }

    @Test
    void insertUsesTheRealDomainConversionWithoutDroppingSensitiveBusinessFields() {
        ContractSigningEntityMapper entityMapper = mock(ContractSigningEntityMapper.class);
        MybatisPlusContractSigningIdentityRepositories repositories =
                new MybatisPlusContractSigningIdentityRepositories(
                        entityMapper,
                        mock(ContractSignerProfileMapper.class),
                        mock(ContractSigningAuthorizationMapper.class),
                        mock(ContractSealProfileMapper.class)
                );

        repositories.entities().insert(entity());

        ArgumentCaptor<ContractSigningEntityEntity> captor =
                ArgumentCaptor.forClass(ContractSigningEntityEntity.class);
        verify(entityMapper).insert(captor.capture());
        assertThat(captor.getValue().getRegistrationNo()).isEqualTo("CR-1001");
        assertThat(captor.getValue().getRegisteredAddress()).isEqualTo("Central");
        assertThat(ContractEntityConverter.toDomain(captor.getValue())).isEqualTo(entity());
    }

    private static ContractSigningEntity entity() {
        return ContractSigningEntity.create(
                1101L,
                1L,
                "SAASFORGE_HK",
                "Platform Console Limited",
                "CR-1001",
                "HK",
                "Central",
                NOW
        );
    }
}

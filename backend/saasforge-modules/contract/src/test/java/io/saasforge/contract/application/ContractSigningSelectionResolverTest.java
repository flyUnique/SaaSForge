package io.saasforge.contract.application;

import io.saasforge.contract.application.command.ResolveContractSigningSelectionCommand;
import io.saasforge.contract.domain.ContractSealProfile;
import io.saasforge.contract.domain.ContractSignerProfile;
import io.saasforge.contract.domain.ContractSigningAuthorization;
import io.saasforge.contract.domain.ContractSigningCapacity;
import io.saasforge.contract.domain.ContractSigningEntity;
import io.saasforge.contract.domain.ContractSigningSelection;
import io.saasforge.contract.domain.ContractTemplateSigningPolicy;
import io.saasforge.contract.domain.ContractTemplateVersion;
import io.saasforge.contract.port.ContractSealProfileRepository;
import io.saasforge.contract.port.ContractSignerProfileRepository;
import io.saasforge.contract.port.ContractSigningAuthorizationRepository;
import io.saasforge.contract.port.ContractSigningEntityRepository;
import io.saasforge.contract.port.ContractTemplateVersionRepository;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ContractSigningSelectionResolverTest {

    private static final Instant NOW = Instant.parse("2026-08-09T08:00:00Z");

    private final ContractTemplateVersionRepository versions = mock(ContractTemplateVersionRepository.class);
    private final ContractSigningEntityRepository entities = mock(ContractSigningEntityRepository.class);
    private final ContractSignerProfileRepository signers = mock(ContractSignerProfileRepository.class);
    private final ContractSigningAuthorizationRepository authorizations =
            mock(ContractSigningAuthorizationRepository.class);
    private final ContractSealProfileRepository seals = mock(ContractSealProfileRepository.class);

    private ContractSigningSelectionResolver resolver;

    @BeforeEach
    void setUp() {
        resolver = new ContractSigningSelectionResolver(
                versions,
                entities,
                signers,
                authorizations,
                seals,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
        when(versions.findById(1L, 2101L))
                .thenReturn(Optional.of(ContractTemplateValidationServiceTest.validVersion()));
        when(entities.findById(1L, 1101L)).thenReturn(Optional.of(entity()));
        when(authorizations.findById(1L, 1301L)).thenReturn(Optional.of(authorization(null, null)));
        when(signers.findById(1L, 1201L)).thenReturn(Optional.of(signer()));
        when(seals.findById(1L, 1401L)).thenReturn(Optional.of(seal()));
    }

    @Test
    void resolvesDefaultEntityAuthorizationAndSeal() {
        ContractSigningSelection selection = resolver.resolve(command(null, null, null));

        assertThat(selection.signingEntityId()).isEqualTo(1101L);
        assertThat(selection.authorizationId()).isEqualTo(1301L);
        assertThat(selection.signerProfileId()).isEqualTo(1201L);
        assertThat(selection.sealProfileId()).isEqualTo(1401L);
        assertThat(selection.entitySnapshot().toString()).doesNotContain("provider");
    }

    @Test
    void rejectsExplicitValueOutsideAllowedOptionsWithoutFallingBackToDefault() {
        assertThatThrownBy(() -> resolver.resolve(command(9999L, null, null)))
                .isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_SIGNING_SELECTION_INVALID");
    }

    @Test
    void runtimeSelectionDisabledAcceptsOnlyTheDefaultCombination() {
        ContractTemplateVersion version = ContractTemplateValidationServiceTest.configuredVersion();
        ContractTemplateSigningPolicy fixedPolicy = new ContractTemplateSigningPolicy(
                version.signingPolicy().id(),
                version.appId(),
                version.id(),
                EsignSignMode.SEQUENTIAL,
                7,
                false,
                NOW,
                NOW,
                version.signingPolicy().versionNo()
        );
        ContractTemplateVersion fixedVersion = version.saveConfiguration(
                version.documentTemplateId(),
                7101L,
                version.documentMappingId(),
                version.variableSchema(),
                version.signerSchema(),
                version.signFieldSchema(),
                version.sampleData(),
                fixedPolicy,
                version.signingOptions(),
                version.changeSummary(),
                7001L,
                NOW
        ).markValidation(List.of(), 7001L, NOW).publish(7001L, NOW);
        when(versions.findById(1L, 2101L)).thenReturn(Optional.of(fixedVersion));

        assertThatThrownBy(() -> resolver.resolve(command(1101L, 1301L, 9999L)))
                .isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_SIGNING_SELECTION_INVALID");
    }

    @Test
    void rejectsExpiredAuthorizationAndDoesNotRetryWithDefault() {
        when(authorizations.findById(1L, 1301L)).thenReturn(Optional.of(authorization(
                NOW.minusSeconds(7200),
                NOW.minusSeconds(3600)
        )));

        assertThatThrownBy(() -> resolver.resolve(command(null, 1301L, null)))
                .isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_SIGNING_SELECTION_INVALID");
    }

    private static ResolveContractSigningSelectionCommand command(
            Long entityId,
            Long authorizationId,
            Long sealId
    ) {
        return new ResolveContractSigningSelectionCommand(
                context(),
                2101L,
                entityId,
                authorizationId,
                sealId
        );
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(101L, "tenant-101", "ADMIN", "Tenant 101", 0),
                new AppContext(1L, "platform", "Platform Console", 0),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 7001L, "Admin", "INTERNAL"),
                Set.of("CONTRACT_ADMIN"),
                Set.of("contract:instance:create"),
                List.of(),
                "trace-contract-selection"
        );
    }

    private static ContractSigningEntity entity() {
        return ContractSigningEntity.create(
                1101L, 1L, "SAASFORGE_HK", "Platform Console Limited", "CR-1", "HK", "Central", NOW
        );
    }

    private static ContractSignerProfile signer() {
        return ContractSignerProfile.create(
                1201L, 1L, "OPS_ALICE", "Alice", "85290000000", "alice@example.com", NOW
        );
    }

    private static ContractSigningAuthorization authorization(Instant from, Instant to) {
        return ContractSigningAuthorization.create(
                1301L,
                1L,
                1101L,
                1201L,
                ContractSigningCapacity.OPERATOR,
                from,
                to,
                NOW.minusSeconds(10000)
        );
    }

    private static ContractSealProfile seal() {
        return ContractSealProfile.create(
                1401L, 1L, 1101L, "COMPANY_SEAL", "Company Seal", "COMPANY_SEAL", NOW
        );
    }
}

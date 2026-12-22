package io.saasforge.contract.application;

import io.saasforge.contract.application.command.ResolveContractSigningSelectionCommand;
import io.saasforge.contract.domain.ContractSealProfile;
import io.saasforge.contract.domain.ContractSignerProfile;
import io.saasforge.contract.domain.ContractSigningAuthorization;
import io.saasforge.contract.domain.ContractSigningAuthorizationStatus;
import io.saasforge.contract.domain.ContractSigningEntity;
import io.saasforge.contract.domain.ContractSigningIdentityStatus;
import io.saasforge.contract.domain.ContractSigningSelection;
import io.saasforge.contract.domain.ContractTemplateVersion;
import io.saasforge.contract.domain.ContractTemplateVersion.ContractTemplateEntityOption;
import io.saasforge.contract.domain.ContractTemplateVersion.ContractTemplateSealOption;
import io.saasforge.contract.domain.ContractTemplateVersion.ContractTemplateSignerOption;
import io.saasforge.contract.domain.ContractTemplateVersionStatus;
import io.saasforge.contract.port.ContractSealProfileRepository;
import io.saasforge.contract.port.ContractSignerProfileRepository;
import io.saasforge.contract.port.ContractSigningAuthorizationRepository;
import io.saasforge.contract.port.ContractSigningEntityRepository;
import io.saasforge.contract.port.ContractTemplateVersionRepository;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class ContractSigningSelectionResolver {

    private final ContractTemplateVersionRepository versionRepository;
    private final ContractSigningEntityRepository entityRepository;
    private final ContractSignerProfileRepository signerRepository;
    private final ContractSigningAuthorizationRepository authorizationRepository;
    private final ContractSealProfileRepository sealRepository;
    private final Clock clock;

    public ContractSigningSelectionResolver(
            ContractTemplateVersionRepository versionRepository,
            ContractSigningEntityRepository entityRepository,
            ContractSignerProfileRepository signerRepository,
            ContractSigningAuthorizationRepository authorizationRepository,
            ContractSealProfileRepository sealRepository,
            Clock clock
    ) {
        this.versionRepository = Objects.requireNonNull(versionRepository, "versionRepository");
        this.entityRepository = Objects.requireNonNull(entityRepository, "entityRepository");
        this.signerRepository = Objects.requireNonNull(signerRepository, "signerRepository");
        this.authorizationRepository = Objects.requireNonNull(authorizationRepository, "authorizationRepository");
        this.sealRepository = Objects.requireNonNull(sealRepository, "sealRepository");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public ContractSigningSelection resolve(ResolveContractSigningSelectionCommand command) {
        ResolveContractSigningSelectionCommand requiredCommand = Objects.requireNonNull(
                command,
                "command must not be null"
        );
        Long appId = requiredCommand.context().appId();
        ContractTemplateVersion version = versionRepository.findById(appId, requiredCommand.templateVersionId())
                .orElseThrow(() -> ContractException.signingSelectionInvalid("template version is not available"));
        if (version.status() != ContractTemplateVersionStatus.PUBLISHED) {
            throw ContractException.signingSelectionInvalid("template version is not published");
        }
        if (version.signingPolicy() == null) {
            throw ContractException.signingSelectionInvalid("template version has no signing policy");
        }

        ContractTemplateEntityOption entityOption = selectEntity(version, requiredCommand.signingEntityId());
        ContractSigningEntity entity = entityRepository.findById(appId, entityOption.signingEntityId())
                .filter(candidate -> candidate.status() == ContractSigningIdentityStatus.ACTIVE)
                .orElseThrow(() -> ContractException.signingSelectionInvalid("selected signing entity is disabled"));

        SelectedAuthorization selectedAuthorization = selectAuthorization(
                version,
                entity.id(),
                requiredCommand.signingAuthorizationId()
        );
        ContractSigningAuthorization authorization = selectedAuthorization.authorization();
        Instant effectiveAt = clock.instant();
        if (authorization.authorizationStatus() != ContractSigningAuthorizationStatus.ACTIVE
                || !authorization.isEffective(effectiveAt)) {
            throw ContractException.signingSelectionInvalid("selected signing authorization is not effective");
        }
        ContractSignerProfile signer = signerRepository.findById(appId, authorization.signerProfileId())
                .filter(candidate -> candidate.status() == ContractSigningIdentityStatus.ACTIVE)
                .orElseThrow(() -> ContractException.signingSelectionInvalid("selected signer profile is disabled"));

        SelectedSeal selectedSeal = selectSeal(version, entity.id(), requiredCommand.sealProfileId());
        ContractSealProfile seal = selectedSeal.seal();

        enforceDefaultOnlyPolicy(
                version,
                entityOption,
                selectedAuthorization.option(),
                selectedSeal.option(),
                requiredCommand
        );
        return new ContractSigningSelection(
                entity.id(),
                signer.id(),
                authorization.id(),
                seal == null ? null : seal.id(),
                entity.snapshot(),
                signer.snapshot(),
                seal == null ? Map.of() : seal.snapshot()
        );
    }

    private ContractTemplateEntityOption selectEntity(ContractTemplateVersion version, Long requestedId) {
        if (requestedId != null) {
            return version.signingOptions().entities().stream()
                    .filter(option -> option.signingEntityId().equals(requestedId))
                    .findFirst()
                    .orElseThrow(() -> ContractException.signingSelectionInvalid(
                            "explicit signing entity is not allowed"
                    ));
        }
        return singleDefaultEntity(version.signingOptions().entities());
    }

    private SelectedAuthorization selectAuthorization(
            ContractTemplateVersion version,
            Long entityId,
            Long requestedId
    ) {
        List<ContractTemplateSignerOption> candidates = version.signingOptions().signers();
        if (requestedId != null) {
            ContractTemplateSignerOption option = candidates.stream()
                    .filter(candidate -> candidate.signingAuthorizationId().equals(requestedId))
                    .findFirst()
                    .orElseThrow(() -> ContractException.signingSelectionInvalid(
                            "explicit signing authorization is not allowed"
                    ));
            ContractSigningAuthorization authorization = loadAuthorization(version.appId(), option);
            requireAuthorizationEntity(authorization, entityId);
            return new SelectedAuthorization(option, authorization);
        }
        return candidates.stream()
                .filter(ContractTemplateSignerOption::defaultOption)
                .map(option -> new SelectedAuthorization(option, loadAuthorization(version.appId(), option)))
                .filter(selected -> selected.authorization().signingEntityId().equals(entityId))
                .reduce((first, second) -> {
                    throw ContractException.signingSelectionInvalid("selected entity has multiple default signers");
                })
                .orElseThrow(() -> ContractException.signingSelectionInvalid(
                        "selected entity has no default signer"
                ));
    }

    private SelectedSeal selectSeal(ContractTemplateVersion version, Long entityId, Long requestedId) {
        List<ContractTemplateSealOption> candidates = version.signingOptions().seals();
        if (requestedId != null) {
            ContractTemplateSealOption option = candidates.stream()
                    .filter(candidate -> candidate.sealProfileId().equals(requestedId))
                    .findFirst()
                    .orElseThrow(() -> ContractException.signingSelectionInvalid("explicit seal is not allowed"));
            ContractSealProfile seal = loadSeal(version.appId(), option);
            requireSealEntity(seal, entityId);
            return new SelectedSeal(option, seal);
        }
        List<SelectedSeal> defaults = candidates.stream()
                .filter(ContractTemplateSealOption::defaultOption)
                .map(option -> new SelectedSeal(option, loadSeal(version.appId(), option)))
                .filter(selected -> selected.seal().signingEntityId().equals(entityId))
                .toList();
        if (defaults.size() > 1) {
            throw ContractException.signingSelectionInvalid("selected entity has multiple default seals");
        }
        return defaults.isEmpty() ? new SelectedSeal(null, null) : defaults.getFirst();
    }

    private ContractSigningAuthorization loadAuthorization(Long appId, ContractTemplateSignerOption option) {
        return authorizationRepository.findById(appId, option.signingAuthorizationId())
                .orElseThrow(() -> ContractException.signingSelectionInvalid(
                        "selected signing authorization does not exist"
                ));
    }

    private ContractSealProfile loadSeal(Long appId, ContractTemplateSealOption option) {
        return sealRepository.findById(appId, option.sealProfileId())
                .filter(candidate -> candidate.status() == ContractSigningIdentityStatus.ACTIVE)
                .orElseThrow(() -> ContractException.signingSelectionInvalid("selected seal is disabled"));
    }

    private static ContractTemplateEntityOption singleDefaultEntity(List<ContractTemplateEntityOption> options) {
        List<ContractTemplateEntityOption> defaults = options.stream()
                .filter(ContractTemplateEntityOption::defaultOption)
                .toList();
        if (defaults.size() != 1) {
            throw ContractException.signingSelectionInvalid("template version must have one default entity");
        }
        return defaults.getFirst();
    }

    private static void requireAuthorizationEntity(ContractSigningAuthorization authorization, Long entityId) {
        if (!authorization.signingEntityId().equals(entityId)) {
            throw ContractException.signingSelectionInvalid(
                    "selected signing authorization does not belong to selected entity"
            );
        }
    }

    private static void requireSealEntity(ContractSealProfile seal, Long entityId) {
        if (!seal.signingEntityId().equals(entityId)) {
            throw ContractException.signingSelectionInvalid("selected seal does not belong to selected entity");
        }
    }

    private static void enforceDefaultOnlyPolicy(
            ContractTemplateVersion version,
            ContractTemplateEntityOption entityOption,
            ContractTemplateSignerOption signerOption,
            ContractTemplateSealOption sealOption,
            ResolveContractSigningSelectionCommand command
    ) {
        if (version.signingPolicy().allowRuntimeSelection()) {
            return;
        }
        if (!entityOption.defaultOption()
                || !signerOption.defaultOption()
                || (sealOption != null && !sealOption.defaultOption())) {
            throw ContractException.signingSelectionInvalid("runtime signing identity selection is disabled");
        }
        if (command.signingEntityId() != null && !command.signingEntityId().equals(entityOption.signingEntityId())) {
            throw ContractException.signingSelectionInvalid("runtime signing identity selection is disabled");
        }
    }

    private record SelectedAuthorization(
            ContractTemplateSignerOption option,
            ContractSigningAuthorization authorization
    ) {
    }

    private record SelectedSeal(ContractTemplateSealOption option, ContractSealProfile seal) {
    }
}

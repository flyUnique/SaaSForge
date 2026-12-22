package io.saasforge.contract.application;

import io.saasforge.contract.application.command.AuthorizeSignerCommand;
import io.saasforge.contract.application.command.CreateSealProfileCommand;
import io.saasforge.contract.application.command.CreateSignerProfileCommand;
import io.saasforge.contract.application.command.CreateSigningEntityCommand;
import io.saasforge.contract.application.command.UpdateSealProfileCommand;
import io.saasforge.contract.application.command.UpdateSignerProfileCommand;
import io.saasforge.contract.application.command.UpdateSigningAuthorizationCommand;
import io.saasforge.contract.application.command.UpdateSigningEntityCommand;
import io.saasforge.contract.domain.ContractSealProfile;
import io.saasforge.contract.domain.ContractSignerProfile;
import io.saasforge.contract.domain.ContractSigningAuthorization;
import io.saasforge.contract.domain.ContractSigningAuthorizationStatus;
import io.saasforge.contract.domain.ContractSigningCapacity;
import io.saasforge.contract.domain.ContractSigningEntity;
import io.saasforge.contract.domain.ContractSigningIdentityStatus;
import io.saasforge.contract.port.ContractSealProfileRepository;
import io.saasforge.contract.port.ContractSignerProfileRepository;
import io.saasforge.contract.port.ContractSigningAuthorizationRepository;
import io.saasforge.contract.port.ContractSigningEntityRepository;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

public class ContractSigningIdentityApplicationService {

    private final ContractSigningEntityRepository entityRepository;
    private final ContractSignerProfileRepository signerRepository;
    private final ContractSigningAuthorizationRepository authorizationRepository;
    private final ContractSealProfileRepository sealRepository;
    private final Supplier<Long> idGenerator;
    private final Clock clock;

    public ContractSigningIdentityApplicationService(
            ContractSigningEntityRepository entityRepository,
            ContractSignerProfileRepository signerRepository,
            ContractSigningAuthorizationRepository authorizationRepository,
            ContractSealProfileRepository sealRepository,
            Supplier<Long> idGenerator,
            Clock clock
    ) {
        this.entityRepository = Objects.requireNonNull(entityRepository, "entityRepository must not be null");
        this.signerRepository = Objects.requireNonNull(signerRepository, "signerRepository must not be null");
        this.authorizationRepository = Objects.requireNonNull(
                authorizationRepository,
                "authorizationRepository must not be null"
        );
        this.sealRepository = Objects.requireNonNull(sealRepository, "sealRepository must not be null");
        this.idGenerator = Objects.requireNonNull(idGenerator, "idGenerator must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional
    public ContractSigningEntity createEntity(SecurityContext context, CreateSigningEntityCommand command) {
        SecurityContext requiredContext = requireContext(context);
        CreateSigningEntityCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        Instant now = clock.instant();
        ContractSigningEntity entity = ContractSigningEntity.create(
                nextId(),
                requiredContext.appId(),
                requiredCommand.entityCode(),
                requiredCommand.entityName(),
                requiredCommand.registrationNo(),
                requiredCommand.jurisdiction(),
                requiredCommand.registeredAddress(),
                now
        );
        ensureEntityCodeAvailable(entity.appId(), entity.entityCode(), null);
        entityRepository.insert(entity);
        return entity;
    }

    @Transactional
    public ContractSigningEntity updateEntity(SecurityContext context, UpdateSigningEntityCommand command) {
        SecurityContext requiredContext = requireContext(context);
        UpdateSigningEntityCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        ContractSigningEntity current = findEntity(requiredContext.appId(), requiredCommand.entityId());
        ensureVersion(current.versionNo(), requiredCommand.versionNo());
        Instant now = clock.instant();
        ContractSigningEntity updated = current.updateDetails(
                requiredCommand.entityCode(),
                requiredCommand.entityName(),
                requiredCommand.registrationNo() == null ? current.registrationNo() : requiredCommand.registrationNo(),
                requiredCommand.jurisdiction(),
                requiredCommand.registeredAddress() == null
                        ? current.registeredAddress()
                        : requiredCommand.registeredAddress(),
                now
        );
        ensureEntityCodeAvailable(updated.appId(), updated.entityCode(), updated.id());
        updateOrThrow(entityRepository.update(updated, requiredCommand.versionNo()));
        return updated;
    }

    @Transactional
    public ContractSignerProfile createSigner(SecurityContext context, CreateSignerProfileCommand command) {
        SecurityContext requiredContext = requireContext(context);
        CreateSignerProfileCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        Instant now = clock.instant();
        ContractSignerProfile signer = ContractSignerProfile.create(
                nextId(),
                requiredContext.appId(),
                requiredCommand.signerCode(),
                requiredCommand.signerName(),
                requiredCommand.mobile(),
                requiredCommand.email(),
                now
        );
        ensureSignerCodeAvailable(signer.appId(), signer.signerCode(), null);
        signerRepository.insert(signer);
        return signer;
    }

    @Transactional
    public ContractSignerProfile updateSigner(SecurityContext context, UpdateSignerProfileCommand command) {
        SecurityContext requiredContext = requireContext(context);
        UpdateSignerProfileCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        ContractSignerProfile current = findSigner(requiredContext.appId(), requiredCommand.signerProfileId());
        ensureVersion(current.versionNo(), requiredCommand.versionNo());
        Instant now = clock.instant();
        ContractSignerProfile updated = current.updateDetails(
                requiredCommand.signerCode(),
                requiredCommand.signerName(),
                requiredCommand.mobile() == null ? current.mobile() : requiredCommand.mobile(),
                requiredCommand.email() == null ? current.email() : requiredCommand.email(),
                now
        );
        ensureSignerCodeAvailable(updated.appId(), updated.signerCode(), updated.id());
        updateOrThrow(signerRepository.update(updated, requiredCommand.versionNo()));
        return updated;
    }

    @Transactional
    public ContractSigningAuthorization authorize(SecurityContext context, AuthorizeSignerCommand command) {
        SecurityContext requiredContext = requireContext(context);
        AuthorizeSignerCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        ContractSigningEntity entity = findEntity(requiredContext.appId(), requiredCommand.signingEntityId());
        ContractSignerProfile signer = findSigner(requiredContext.appId(), requiredCommand.signerProfileId());
        requireActive(entity.status());
        requireActive(signer.status());
        Instant now = clock.instant();
        ContractSigningAuthorization authorization = ContractSigningAuthorization.create(
                nextId(),
                requiredContext.appId(),
                entity.id(),
                signer.id(),
                requiredCommand.capacity(),
                requiredCommand.effectiveFrom(),
                requiredCommand.effectiveTo(),
                now
        );
        ensureNoAuthorizationOverlap(authorization, null);
        authorizationRepository.insert(authorization);
        return authorization;
    }

    @Transactional
    public ContractSigningAuthorization updateAuthorization(
            SecurityContext context,
            UpdateSigningAuthorizationCommand command
    ) {
        SecurityContext requiredContext = requireContext(context);
        UpdateSigningAuthorizationCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        ContractSigningAuthorization current = findAuthorization(
                requiredContext.appId(),
                requiredCommand.authorizationId()
        );
        ensureVersion(current.versionNo(), requiredCommand.versionNo());
        Instant now = clock.instant();
        ContractSigningAuthorization updated = current.updateDetails(
                requiredCommand.capacity(),
                requiredCommand.effectiveFrom(),
                requiredCommand.effectiveTo(),
                now
        );
        ensureNoAuthorizationOverlap(updated, updated.id());
        updateOrThrow(authorizationRepository.update(updated, requiredCommand.versionNo()));
        return updated;
    }

    @Transactional
    public ContractSealProfile createSeal(SecurityContext context, CreateSealProfileCommand command) {
        SecurityContext requiredContext = requireContext(context);
        CreateSealProfileCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        ContractSigningEntity entity = findEntity(requiredContext.appId(), requiredCommand.signingEntityId());
        requireActive(entity.status());
        Instant now = clock.instant();
        ContractSealProfile seal = ContractSealProfile.create(
                nextId(),
                requiredContext.appId(),
                entity.id(),
                requiredCommand.sealCode(),
                requiredCommand.sealName(),
                requiredCommand.purpose(),
                now
        );
        ensureSealCodeAvailable(seal.appId(), seal.signingEntityId(), seal.sealCode(), null);
        sealRepository.insert(seal);
        return seal;
    }

    @Transactional
    public ContractSealProfile updateSeal(SecurityContext context, UpdateSealProfileCommand command) {
        SecurityContext requiredContext = requireContext(context);
        UpdateSealProfileCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        ContractSealProfile current = findSeal(requiredContext.appId(), requiredCommand.sealProfileId());
        ensureVersion(current.versionNo(), requiredCommand.versionNo());
        Instant now = clock.instant();
        ContractSealProfile updated = current.updateDetails(
                requiredCommand.sealCode(),
                requiredCommand.sealName(),
                requiredCommand.purpose(),
                now
        );
        ensureSealCodeAvailable(
                updated.appId(),
                updated.signingEntityId(),
                updated.sealCode(),
                updated.id()
        );
        updateOrThrow(sealRepository.update(updated, requiredCommand.versionNo()));
        return updated;
    }

    @Transactional(readOnly = true)
    public ContractSigningIdentityCatalog listCatalog(SecurityContext context, boolean includeDisabled) {
        SecurityContext requiredContext = requireContext(context);
        Long appId = requiredContext.appId();
        return ContractSigningIdentityCatalog.from(
                entityRepository.findAll(appId, includeDisabled),
                signerRepository.findAll(appId, includeDisabled),
                authorizationRepository.findAll(appId, includeDisabled),
                sealRepository.findAll(appId, includeDisabled)
        );
    }

    @Transactional
    public ContractSigningEntity disableEntity(SecurityContext context, Long entityId, long versionNo) {
        SecurityContext requiredContext = requireContext(context);
        ContractSigningEntity current = findEntity(requiredContext.appId(), entityId);
        ensureVersion(current.versionNo(), versionNo);
        Instant now = clock.instant();
        ContractSigningEntity disabled = current.disable(now);
        updateOrThrow(entityRepository.update(disabled, versionNo));
        return disabled;
    }

    @Transactional
    public ContractSignerProfile disableSigner(SecurityContext context, Long signerProfileId, long versionNo) {
        SecurityContext requiredContext = requireContext(context);
        ContractSignerProfile current = findSigner(requiredContext.appId(), signerProfileId);
        ensureVersion(current.versionNo(), versionNo);
        Instant now = clock.instant();
        ContractSignerProfile disabled = current.disable(now);
        updateOrThrow(signerRepository.update(disabled, versionNo));
        return disabled;
    }

    @Transactional
    public ContractSigningAuthorization disableAuthorization(
            SecurityContext context,
            Long authorizationId,
            long versionNo
    ) {
        SecurityContext requiredContext = requireContext(context);
        ContractSigningAuthorization current = findAuthorization(requiredContext.appId(), authorizationId);
        ensureVersion(current.versionNo(), versionNo);
        Instant now = clock.instant();
        ContractSigningAuthorization disabled = current.disable(now);
        updateOrThrow(authorizationRepository.update(disabled, versionNo));
        return disabled;
    }

    @Transactional
    public ContractSealProfile disableSeal(SecurityContext context, Long sealProfileId, long versionNo) {
        SecurityContext requiredContext = requireContext(context);
        ContractSealProfile current = findSeal(requiredContext.appId(), sealProfileId);
        ensureVersion(current.versionNo(), versionNo);
        Instant now = clock.instant();
        ContractSealProfile disabled = current.disable(now);
        updateOrThrow(sealRepository.update(disabled, versionNo));
        return disabled;
    }

    private void ensureEntityCodeAvailable(Long appId, String code, Long currentId) {
        entityRepository.findByCode(appId, code)
                .filter(existing -> !existing.id().equals(currentId))
                .ifPresent(existing -> { throw ContractException.signingIdentityConflict(); });
    }

    private void ensureSignerCodeAvailable(Long appId, String code, Long currentId) {
        signerRepository.findByCode(appId, code)
                .filter(existing -> !existing.id().equals(currentId))
                .ifPresent(existing -> { throw ContractException.signingIdentityConflict(); });
    }

    private void ensureSealCodeAvailable(Long appId, Long entityId, String code, Long currentId) {
        sealRepository.findByEntityAndCode(appId, entityId, code)
                .filter(existing -> !existing.id().equals(currentId))
                .ifPresent(existing -> { throw ContractException.signingIdentityConflict(); });
    }

    private void ensureNoAuthorizationOverlap(ContractSigningAuthorization candidate, Long currentId) {
        boolean overlaps = authorizationRepository.findByEntityAndSigner(
                        candidate.appId(),
                        candidate.signingEntityId(),
                        candidate.signerProfileId()
                ).stream()
                .filter(existing -> !existing.id().equals(currentId))
                .filter(existing -> existing.authorizationStatus() == ContractSigningAuthorizationStatus.ACTIVE)
                .filter(existing -> existing.capacity() == candidate.capacity())
                .anyMatch(existing -> rangesOverlap(
                        existing.effectiveFrom(),
                        existing.effectiveTo(),
                        candidate.effectiveFrom(),
                        candidate.effectiveTo()
                ));
        if (overlaps) {
            throw ContractException.signingAuthorizationOverlap();
        }
    }

    private static boolean rangesOverlap(Instant firstStart, Instant firstEnd, Instant secondStart, Instant secondEnd) {
        return startsBeforeEnd(firstStart, secondEnd) && startsBeforeEnd(secondStart, firstEnd);
    }

    private static boolean startsBeforeEnd(Instant start, Instant end) {
        return start == null || end == null || start.isBefore(end);
    }

    private ContractSigningEntity findEntity(Long appId, Long id) {
        return entityRepository.findById(appId, id).orElseThrow(ContractException::signingIdentityNotFound);
    }

    private ContractSignerProfile findSigner(Long appId, Long id) {
        return signerRepository.findById(appId, id).orElseThrow(ContractException::signingIdentityNotFound);
    }

    private ContractSigningAuthorization findAuthorization(Long appId, Long id) {
        return authorizationRepository.findById(appId, id)
                .orElseThrow(ContractException::signingIdentityNotFound);
    }

    private ContractSealProfile findSeal(Long appId, Long id) {
        return sealRepository.findById(appId, id).orElseThrow(ContractException::signingIdentityNotFound);
    }

    private static void requireActive(ContractSigningIdentityStatus status) {
        if (status != ContractSigningIdentityStatus.ACTIVE) {
            throw ContractException.invalidSigningIdentity("contract signing identity is disabled");
        }
    }

    private static void ensureVersion(long actualVersionNo, long expectedVersionNo) {
        if (actualVersionNo != expectedVersionNo) {
            throw ContractException.signingIdentityVersionConflict();
        }
    }

    private static void updateOrThrow(boolean updated) {
        if (!updated) {
            throw ContractException.signingIdentityVersionConflict();
        }
    }

    private Long nextId() {
        Long id = idGenerator.get();
        if (id == null || id <= 0) {
            throw new IllegalStateException("generated contract signing identity id must be positive");
        }
        return id;
    }

    private static Map<String, Object> authorizationSummary(ContractSigningAuthorization authorization) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("signingEntityId", authorization.signingEntityId());
        summary.put("signerProfileId", authorization.signerProfileId());
        summary.put("capacityType", authorization.capacity().name());
        summary.put("status", authorization.authorizationStatus().name());
        return Map.copyOf(summary);
    }

    private static Map<String, Object> sealSummary(ContractSealProfile seal) {
        return Map.of(
                "signingEntityId", seal.signingEntityId(),
                "code", seal.sealCode(),
                "status", seal.status().name()
        );
    }

    private static SecurityContext requireContext(SecurityContext context) {
        return Objects.requireNonNull(context, "context must not be null");
    }
}

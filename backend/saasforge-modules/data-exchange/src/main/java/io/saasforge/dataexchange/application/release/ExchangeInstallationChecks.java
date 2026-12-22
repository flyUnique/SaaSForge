package io.saasforge.dataexchange.application.release;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.util.Objects;
import java.util.Optional;

/** Shared exact candidate admission; native lifecycle and current IAM facts are always authoritative. */
final class ExchangeInstallationChecks {
    private ExchangeInstallationChecks() { }

    static MetadataOwnerAuthorizationPort.Authorization authorize(MetadataOwnerAuthorizationPort ownership,
            SecurityContext original, ExchangeCandidateRef ref, String permission) {
        Objects.requireNonNull(original); Objects.requireNonNull(ref);
        if (original.actor().actorType() != PrincipalType.SYS_USER || original.actor().actorId() == null
                || !ref.owner().appId().equals(original.appId()) || !ref.operationTenantId().equals(original.tenantId())
                || !original.hasPermission(permission)) throw new IllegalArgumentException("EXCHANGE_INSTALLATION_CONTEXT_DENIED");
        return authorizeOwner(ownership, original, ref.owner(), permission);
    }

    static MetadataOwnerAuthorizationPort.Authorization authorizeOwner(MetadataOwnerAuthorizationPort ownership,
            SecurityContext original, NativeMetadataOwner owner, String permission) {
        Objects.requireNonNull(original); Objects.requireNonNull(owner);
        if (owner.scope().equals(MetadataScope.GLOBAL) || original.actor().actorType() != PrincipalType.SYS_USER || original.actor().actorId() == null
                || !owner.appId().equals(original.appId()) || !original.hasPermission(permission))
            throw new IllegalArgumentException("EXCHANGE_INSTALLATION_CONTEXT_DENIED");
        var granted = Objects.requireNonNull(ownership.requireAllowed(original, owner, permission), "authorization");
        if (!granted.owner().equals(owner)) throw new IllegalArgumentException("EXCHANGE_INSTALLATION_CONTEXT_DENIED");
        if (owner.scope().equals(MetadataScope.APP) && (!original.isSuperAdmin() || !granted.superAdministrator()))
            throw new IllegalArgumentException("EXCHANGE_INSTALLATION_PLATFORM_PRIVILEGE_REQUIRED");
        return granted;
    }

    static ExchangeInstallationCandidateRepository.Candidate selected(
            Optional<ExchangeInstallationCandidateRepository.Candidate> found, String expectedDigest) {
        var candidate = found.orElseThrow(() -> new IllegalArgumentException("EXCHANGE_INSTALLATION_CANDIDATE_UNAVAILABLE"));
        if (candidate.status() != ExchangeVersionStatus.SEALED || !candidate.subjectDigest().equals(expectedDigest))
            throw new IllegalStateException("EXCHANGE_INSTALLATION_CANDIDATE_CHANGED");
        return candidate;
    }
    static void requireValidation(ExchangeInstallationCandidateRepository repository,
                                  ExchangeInstallationCandidateRepository.Candidate candidate) {
        var proof = repository.findValidation(candidate.ref()).orElseThrow(
                () -> new IllegalStateException("EXCHANGE_INSTALLATION_TARGET_VALIDATION_REQUIRED"));
        if (!proof.ref().equals(candidate.ref()) || !proof.subjectDigest().equals(candidate.subjectDigest()))
            throw new IllegalStateException("EXCHANGE_INSTALLATION_TARGET_VALIDATION_CHANGED");
        var now = repository.validationTime();
        if (proof.validatedAt().isAfter(now) || !proof.expiresAt().isAfter(now))
            throw new IllegalStateException("EXCHANGE_INSTALLATION_TARGET_VALIDATION_EXPIRED");
    }

}

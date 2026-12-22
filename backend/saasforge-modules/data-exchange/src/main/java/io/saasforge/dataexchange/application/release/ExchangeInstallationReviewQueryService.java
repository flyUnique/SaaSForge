package io.saasforge.dataexchange.application.release;

import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Reads owned immutable candidates and current review/proof facts after fresh owner authorization. */
public class ExchangeInstallationReviewQueryService {
    private final ExchangeInstallationCandidateRepository candidates;
    private final MetadataOwnerAuthorizationPort ownership;

    public ExchangeInstallationReviewQueryService(ExchangeInstallationCandidateRepository candidates, MetadataOwnerAuthorizationPort ownership) {
        this.candidates = Objects.requireNonNull(candidates, "candidates");
        this.ownership = Objects.requireNonNull(ownership, "ownership");
    }

    @Transactional(readOnly = true)
    public Optional<Inspection> inspect(SecurityContext original, ExchangeCandidateRef ref) {
        ExchangeInstallationChecks.authorize(ownership, original, ref, readPermission(ref.type()));
        if (candidates.findReuse(ref).isPresent()) return Optional.empty();
        var candidate = candidates.find(ref).orElseThrow(() -> new IllegalArgumentException("EXCHANGE_INSTALLATION_CANDIDATE_UNAVAILABLE"));
        if (!candidate.ref().equals(ref)) throw new IllegalStateException("EXCHANGE_INSTALLATION_CANDIDATE_CHANGED");
        if (candidate.status() != ExchangeVersionStatus.SEALED) return Optional.empty();
        var input = candidates.findPreparation(ref.owner(), ref.type(), ref.preparation(), ref.operationTenantId(), ref.stepKey())
                .orElseThrow(() -> new IllegalStateException("EXCHANGE_INSTALLATION_INPUT_REQUIRED"));
        if (!input.ref().equals(ref)) throw new IllegalStateException("EXCHANGE_INSTALLATION_INPUT_CHANGED");
        var review = candidates.findReview(ref).orElse(null);
        if (review != null) review.requireSubject(ref, candidate.contentDigest(), candidate.bindingDigest(), candidate.originAudit());
        var proof = candidates.findValidation(ref).orElse(null);
        ValidationState validation = ValidationState.MISSING;
        if (proof != null) {
            if (!proof.ref().equals(ref) || !proof.subjectDigest().equals(candidate.subjectDigest())) validation = ValidationState.CHANGED;
            else {
                var now = Objects.requireNonNull(candidates.validationTime(), "validationTime");
                validation = proof.validatedAt().isAfter(now) || !proof.expiresAt().isAfter(now) ? ValidationState.EXPIRED : ValidationState.VALID;
            }
        }
        boolean canSubmit = review == null && validation == ValidationState.VALID && allowed(original, ref, submitPermission(ref.type())) != null;
        boolean pending = review != null && review.decision() == null;
        var approval = pending ? allowed(original, ref, approvePermission(ref.type())) : null;
        var actor = original.actor().actorId();
        boolean independent = pending && !actor.equals(candidate.originAudit().createdBy()) && !actor.equals(candidate.originAudit().lastEditedBy())
                && !actor.equals(review.submittedBy());
        return Optional.of(new Inspection(candidate, input, review, validation, proof == null ? null : proof.expiresAt(), canSubmit,
                approval != null && independent, approval != null && original.isSuperAdmin() && approval.superAdministrator()));
    }

    private MetadataOwnerAuthorizationPort.Authorization allowed(SecurityContext original, ExchangeCandidateRef ref, String permission) {
        if (!original.hasPermission(permission)) return null;
        try { return ExchangeInstallationChecks.authorize(ownership, original, ref, permission); }
        catch (IllegalArgumentException denied) { if (isAccessDenied(denied)) return null; throw denied; }
    }

    public static boolean isAccessDenied(IllegalArgumentException failure) {
        return Set.of("METADATA_OWNER_ACCESS_DENIED", "EXCHANGE_INSTALLATION_CONTEXT_DENIED", "EXCHANGE_INSTALLATION_PLATFORM_PRIVILEGE_REQUIRED")
                .contains(failure.getMessage() == null ? "" : failure.getMessage());
    }

    public static String readPermission(ExchangeResourceType type) {
        return switch (type) {
            case DATA_SOURCE -> ExchangePermissionCodes.DATA_SOURCE_READ;
            case QUERY -> ExchangePermissionCodes.QUERY_READ;
            case TEMPLATE -> ExchangePermissionCodes.TEMPLATE_READ;
        };
    }
    private static String submitPermission(ExchangeResourceType type) {
        return switch (type) {
            case DATA_SOURCE -> ExchangePermissionCodes.DATA_SOURCE_SUBMIT;
            case QUERY -> ExchangePermissionCodes.QUERY_SUBMIT;
            case TEMPLATE -> ExchangePermissionCodes.TEMPLATE_SUBMIT;
        };
    }
    private static String approvePermission(ExchangeResourceType type) {
        return switch (type) {
            case DATA_SOURCE -> ExchangePermissionCodes.DATA_SOURCE_APPROVE;
            case QUERY -> ExchangePermissionCodes.QUERY_APPROVE;
            case TEMPLATE -> ExchangePermissionCodes.TEMPLATE_APPROVE;
        };
    }

    public enum ValidationState { VALID, MISSING, CHANGED, EXPIRED }
    public record Inspection(ExchangeInstallationCandidateRepository.Candidate candidate, ExchangePreparationInput input,
            ExchangeCandidateReview review, ValidationState validationState, Instant validationExpiresAt,
            boolean canSubmit, boolean canReview, boolean canOverride) { }
}

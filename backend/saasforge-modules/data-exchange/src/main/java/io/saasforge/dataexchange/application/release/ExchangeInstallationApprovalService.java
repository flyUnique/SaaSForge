package io.saasforge.dataexchange.application.release;

import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.Objects;
import java.util.Optional;

/** Native three-type review. Review never creates author versions, enables parents or changes runtime heads. */
public class ExchangeInstallationApprovalService {
    private final ExchangeInstallationCandidateRepository candidates;
    private final MetadataOwnerAuthorizationPort ownership;
    private final Clock clock;

    public ExchangeInstallationApprovalService(ExchangeInstallationCandidateRepository candidates,
                                               MetadataOwnerAuthorizationPort ownership, Clock clock) {
        this.candidates = Objects.requireNonNull(candidates);
        this.ownership = Objects.requireNonNull(ownership);
        this.clock = Objects.requireNonNull(clock);
    }

    @Transactional
    public ExchangeCandidateReview submitCandidate(SecurityContext original, ExchangeCandidateRef ref, String expectedDigest) {
        authorize(original, ref, submitPermission(ref.type()));
        var candidate = selected(candidates.lock(ref), expectedDigest);
        ExchangeInstallationChecks.requireValidation(candidates, candidate);
        var existing = candidates.findReview(ref);
        if (existing.isPresent()) {
            requireSubject(candidate, existing.get());
            return existing.get();
        }
        var submitted = ExchangeCandidateReview.submitted(ref, candidate.contentDigest(), candidate.bindingDigest(),
                candidate.originAudit(), original.actor().actorId(), clock.instant());
        candidates.submit(submitted);
        return submitted;
    }

    @Transactional
    public ExchangeCandidateReview recordCandidateDecision(SecurityContext original, ExchangeCandidateRef ref,
                                                           String expectedDigest, DecisionRequest request) {
        Objects.requireNonNull(request, "request");
        var granted = authorize(original, ref, approvePermission(ref.type()));
        if (request.superAdministratorOverride() && (!original.isSuperAdmin() || !granted.superAdministrator())) {
            throw new IllegalArgumentException("EXCHANGE_INSTALLATION_REVIEW_OVERRIDE_DENIED");
        }
        var candidate = selected(candidates.lock(ref), expectedDigest);
        if (request.outcome() == ExchangeCandidateReview.Outcome.APPROVED)
            ExchangeInstallationChecks.requireValidation(candidates, candidate);
        var submitted = candidates.findReview(ref).orElseThrow(() -> new IllegalStateException("EXCHANGE_INSTALLATION_SUBMISSION_REQUIRED"));
        requireSubject(candidate, submitted);
        var decided = submitted.decide(original.actor().actorId(), clock.instant(), request.outcome(),
                request.superAdministratorOverride() ? ExchangeCandidateReview.Authority.SUPER_ADMIN_OVERRIDE : ExchangeCandidateReview.Authority.ORDINARY,
                request.reason());
        if (!candidates.decide(decided)) throw new IllegalStateException("EXCHANGE_INSTALLATION_REVIEW_CHANGED");
        return decided;
    }

    @Transactional(readOnly = true)
    public ExchangeCandidateReview requireApprovedCandidate(SecurityContext original, ExchangeCandidateRef ref, String expectedDigest) {
        authorize(original, ref, readPermission(ref.type()));
        var candidate = selected(candidates.find(ref), expectedDigest);
        ExchangeInstallationChecks.requireValidation(candidates, candidate);
        var reviewed = candidates.findReview(ref).orElseThrow(() -> new IllegalStateException("EXCHANGE_INSTALLATION_SUBMISSION_REQUIRED"));
        requireSubject(candidate, reviewed);
        reviewed.publishedAudit();
        return reviewed;
    }

    private MetadataOwnerAuthorizationPort.Authorization authorize(SecurityContext original, ExchangeCandidateRef ref, String permission) {
        return ExchangeInstallationChecks.authorize(ownership, original, ref, permission);
    }

    private static ExchangeInstallationCandidateRepository.Candidate selected(Optional<ExchangeInstallationCandidateRepository.Candidate> found,
                                                                              String expectedDigest) {
        return ExchangeInstallationChecks.selected(found, expectedDigest);
    }

    private static void requireSubject(ExchangeInstallationCandidateRepository.Candidate candidate, ExchangeCandidateReview review) {
        review.requireSubject(candidate.ref(), candidate.contentDigest(), candidate.bindingDigest(), candidate.originAudit());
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

    private static String readPermission(ExchangeResourceType type) {
        return switch (type) {
            case DATA_SOURCE -> ExchangePermissionCodes.DATA_SOURCE_READ;
            case QUERY -> ExchangePermissionCodes.QUERY_READ;
            case TEMPLATE -> ExchangePermissionCodes.TEMPLATE_READ;
        };
    }

    /** No actor or owner is accepted from an untrusted decision payload. */
    public record DecisionRequest(ExchangeCandidateReview.Outcome outcome, boolean superAdministratorOverride, String reason) {
        public DecisionRequest {
            Objects.requireNonNull(outcome, "outcome");
        }
    }
}

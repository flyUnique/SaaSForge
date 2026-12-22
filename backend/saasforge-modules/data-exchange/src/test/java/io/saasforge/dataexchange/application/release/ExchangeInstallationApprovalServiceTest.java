package io.saasforge.dataexchange.application.release;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.common.VersionAudit;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExchangeInstallationApprovalServiceTest {
    private final Instant now = Instant.parse("2026-10-04T04:00:00Z");
    private final ExchangeInstallationCandidateRepository repository = mock(ExchangeInstallationCandidateRepository.class);
    private final MetadataOwnerAuthorizationPort authority = mock(MetadataOwnerAuthorizationPort.class);
    private final ExchangeInstallationApprovalService service = new ExchangeInstallationApprovalService(repository, authority, Clock.fixed(now.plusSeconds(2), ZoneOffset.UTC));

    @ParameterizedTest
    @EnumSource(ExchangeResourceType.class)
    void everyTypeUsesTheOriginalActualReviewerAndDoesNotPublishOrRewriteTheCandidate(ExchangeResourceType type) {
        var candidate = candidate(type);
        allowValidation(candidate);
        var review = ExchangeCandidateReview.submitted(candidate.ref(), candidate.contentDigest(), candidate.bindingDigest(), candidate.originAudit(), 703L, now.plusSeconds(1));
        when(repository.lock(candidate.ref())).thenReturn(Optional.of(candidate));
        when(repository.findReview(candidate.ref())).thenReturn(Optional.of(review));
        when(repository.decide(any())).thenReturn(true);
        when(authority.requireAllowed(any(), any(), any())).thenReturn(new MetadataOwnerAuthorizationPort.Authorization(candidate.ref().owner(), "tenant-9", false));
        var actual = service.recordCandidateDecision(context(704L, false), candidate.ref(), candidate.subjectDigest(),
                new ExchangeInstallationApprovalService.DecisionRequest(ExchangeCandidateReview.Outcome.APPROVED, false, "Reviewed target bindings"));
        assertThat(actual.decision().reviewedBy()).isEqualTo(704L);
        assertThat(actual.originAudit()).isEqualTo(candidate.originAudit());
        assertThat(actual.submittedBy()).isEqualTo(703L);
        assertThat(actual.decision().reviewedAt()).isEqualTo(now.plusSeconds(2));
        verify(repository).decide(actual);
        assertThatThrownBy(() -> service.recordCandidateDecision(context(702L, false), candidate.ref(), candidate.subjectDigest(),
                new ExchangeInstallationApprovalService.DecisionRequest(ExchangeCandidateReview.Outcome.REJECTED, false, null)))
                .isInstanceOf(IllegalStateException.class);
    }

    @ParameterizedTest
    @EnumSource(ExchangeResourceType.class)
    void aSealedCandidateCannotBeSubmittedWithoutPersistedCompleteTargetValidation(ExchangeResourceType type) {
        var candidate = candidate(type);
        when(repository.lock(candidate.ref())).thenReturn(Optional.of(candidate));
        when(authority.requireAllowed(any(), any(), any())).thenReturn(
                new MetadataOwnerAuthorizationPort.Authorization(candidate.ref().owner(), "tenant-9", false));
        assertThatThrownBy(() -> service.submitCandidate(context(703L, false), candidate.ref(), candidate.subjectDigest()))
                .hasMessage("EXCHANGE_INSTALLATION_TARGET_VALIDATION_REQUIRED");
        verify(repository, never()).submit(any());
    }

    @Test
    void staleSuperAdministratorRoleCannotAuthorizeAControlledException() {
        var candidate = candidate(ExchangeResourceType.QUERY);
        when(authority.requireAllowed(any(), any(), any())).thenReturn(new MetadataOwnerAuthorizationPort.Authorization(candidate.ref().owner(), "tenant-9", false));
        assertThatThrownBy(() -> service.recordCandidateDecision(context(703L, true), candidate.ref(), candidate.subjectDigest(),
                new ExchangeInstallationApprovalService.DecisionRequest(ExchangeCandidateReview.Outcome.APPROVED, true, "Explicit controlled installation")))
                .hasMessage("EXCHANGE_INSTALLATION_REVIEW_OVERRIDE_DENIED");
        verify(repository, never()).decide(any());
    }

    @Test
    void targetRestampingOrRebindingCannotUseAStaleSubjectDigest() {
        var candidate = candidate(ExchangeResourceType.TEMPLATE);
        var changed = new ExchangeInstallationCandidateRepository.Candidate(candidate.ref(), candidate.contentDigest(), bindings(candidate.ref(), true),
                candidate.originAudit(), candidate.status());
        when(repository.lock(candidate.ref())).thenReturn(Optional.of(changed));
        when(authority.requireAllowed(any(), any(), any())).thenReturn(new MetadataOwnerAuthorizationPort.Authorization(candidate.ref().owner(), "tenant-9", false));
        assertThatThrownBy(() -> service.submitCandidate(context(703L, false), candidate.ref(), candidate.subjectDigest()))
                .hasMessage("EXCHANGE_INSTALLATION_CANDIDATE_CHANGED");
        verify(repository, never()).submit(any());
    }

    @Test
    void submissionUsesTrustedActorAndExactTargetOwnerWithoutReplacingOperationTenant() {
        var candidate = candidate(ExchangeResourceType.DATA_SOURCE);
        allowValidation(candidate);
        when(repository.lock(candidate.ref())).thenReturn(Optional.of(candidate));
        when(repository.findReview(candidate.ref())).thenReturn(Optional.empty());
        when(authority.requireAllowed(any(), any(), any())).thenReturn(new MetadataOwnerAuthorizationPort.Authorization(candidate.ref().owner(), "tenant-9", false));
        var caller = context(703L, false);
        var review = service.submitCandidate(caller, candidate.ref(), candidate.subjectDigest());
        assertThat(review.submittedBy()).isEqualTo(caller.actor().actorId());
        assertThat(review.ref().owner().tenantId()).isEqualTo(9L);
        assertThat(caller.tenantId()).isEqualTo(7L);
        assertThat(review.decision()).isNull();
        verify(repository).submit(review);
        var wrongOperation = new ExchangeCandidateRef(candidate.ref().owner(), candidate.ref().type(), 101L, 111L, new NativeInstallationReference(901L, 3, "d".repeat(64)), 8L, "resource");
        assertThatThrownBy(() -> service.submitCandidate(caller, wrongOperation, candidate.subjectDigest()))
                .hasMessage("EXCHANGE_INSTALLATION_CONTEXT_DENIED");
    }

    @Test
    void proofExpiryUsesTheDatabaseClockIndependentlyOfTheApplicationAuditClock() {
        var candidate = candidate(ExchangeResourceType.QUERY);
        when(repository.lock(candidate.ref())).thenReturn(Optional.of(candidate));
        when(authority.requireAllowed(any(), any(), any())).thenReturn(new MetadataOwnerAuthorizationPort.Authorization(
                candidate.ref().owner(), "tenant-9", false));
        when(repository.validationTime()).thenReturn(now.plusSeconds(30));
        when(repository.findValidation(candidate.ref())).thenReturn(Optional.of(new ExchangeInstallationValidationService.Validation(
                candidate.ref(), candidate.subjectDigest(), 703L, now.plusSeconds(29), now.plusSeconds(629))));
        assertThat(service.submitCandidate(context(703L, false), candidate.ref(), candidate.subjectDigest()).submittedAt())
                .isEqualTo(now.plusSeconds(2));
        when(repository.validationTime()).thenReturn(now.plusSeconds(629));
        assertThatThrownBy(() -> service.submitCandidate(context(703L, false), candidate.ref(), candidate.subjectDigest()))
                .hasMessage("EXCHANGE_INSTALLATION_TARGET_VALIDATION_EXPIRED");
    }

    @Test
    void expiredOrDifferentSubjectValidationCannotApproveButCanRejectASubmittedCandidate() {
        when(repository.validationTime()).thenReturn(now.plusSeconds(2));
        var candidate = candidate(ExchangeResourceType.QUERY);
        var submitted = ExchangeCandidateReview.submitted(candidate.ref(), candidate.contentDigest(), candidate.bindingDigest(),
                candidate.originAudit(), 703L, now.plusSeconds(1));
        when(repository.lock(candidate.ref())).thenReturn(Optional.of(candidate));
        when(repository.findReview(candidate.ref())).thenReturn(Optional.of(submitted));
        when(repository.decide(any())).thenReturn(true);
        when(authority.requireAllowed(any(), any(), any())).thenReturn(new MetadataOwnerAuthorizationPort.Authorization(
                candidate.ref().owner(), "tenant-9", false));
        when(repository.findValidation(candidate.ref())).thenReturn(Optional.of(new ExchangeInstallationValidationService.Validation(
                candidate.ref(), candidate.subjectDigest(), 703L, now.minusSeconds(600), now)));
        assertThatThrownBy(() -> service.recordCandidateDecision(context(704L, false), candidate.ref(), candidate.subjectDigest(),
                new ExchangeInstallationApprovalService.DecisionRequest(ExchangeCandidateReview.Outcome.APPROVED, false, null)))
                .hasMessage("EXCHANGE_INSTALLATION_TARGET_VALIDATION_EXPIRED");
        assertThat(service.recordCandidateDecision(context(704L, false), candidate.ref(), candidate.subjectDigest(),
                new ExchangeInstallationApprovalService.DecisionRequest(ExchangeCandidateReview.Outcome.REJECTED, false, "Target unavailable"))
                .decision().outcome()).isEqualTo(ExchangeCandidateReview.Outcome.REJECTED);
        when(repository.findValidation(candidate.ref())).thenReturn(Optional.of(new ExchangeInstallationValidationService.Validation(
                candidate.ref(), "f".repeat(64), 703L, now, now.plusSeconds(600))));
        assertThatThrownBy(() -> service.recordCandidateDecision(context(704L, false), candidate.ref(), candidate.subjectDigest(),
                new ExchangeInstallationApprovalService.DecisionRequest(ExchangeCandidateReview.Outcome.APPROVED, false, null)))
                .hasMessage("EXCHANGE_INSTALLATION_TARGET_VALIDATION_CHANGED");
    }

    private void allowValidation(ExchangeInstallationCandidateRepository.Candidate candidate) {
        when(repository.validationTime()).thenReturn(now.plusSeconds(2));
        when(repository.findValidation(candidate.ref())).thenReturn(Optional.of(new ExchangeInstallationValidationService.Validation(
                candidate.ref(), candidate.subjectDigest(), 703L, now, now.plusSeconds(600))));
    }

    private ExchangeInstallationCandidateRepository.Candidate candidate(ExchangeResourceType type) {
        var ref = new ExchangeCandidateRef(new NativeMetadataOwner(MetadataScope.TENANT, 11L, 9L), type, 101L, 111L, new NativeInstallationReference(901L, 3, "d".repeat(64)), 7L, "resource");
        return new ExchangeInstallationCandidateRepository.Candidate(ref, "a".repeat(64), bindings(ref, false),
                VersionAudit.created(701L, now).edit(702L), ExchangeVersionStatus.SEALED);
    }

    private ExchangeCandidateBindings bindings(ExchangeCandidateRef ref, boolean enabled) {
        var source = ref.type() == ExchangeResourceType.DATA_SOURCE ? ref : new ExchangeCandidateRef(ref.owner(),
                ExchangeResourceType.DATA_SOURCE, 102L, 112L, ref.preparation(), ref.operationTenantId(), "source");
        var target = new ExchangeCandidateBindings.DataSourceTarget(source.owner(), source.resourceId(), source.versionId(),
                "a".repeat(64), 301L, "b".repeat(64), "c".repeat(64), false, source);
        return new ExchangeCandidateBindings(ref, enabled, ref.type() == ExchangeResourceType.TEMPLATE ? null : target,
                null, null, null);
    }

    private SecurityContext context(Long actor, boolean admin) {
        return new SecurityContext(new TenantContext(7L, "tenant-7", "ORGANIZATION", "Tenant", 1L), new AppContext(11L, "app", "App", 1L),
                new SecurityActor(PrincipalType.SYS_USER, actor, "Actual operator", "INTERNAL"), admin ? Set.of("SUPER_ADMIN") : Set.of(),
                Set.of("data-exchange:data-source:submit", "data-exchange:data-source:approve", "data-exchange:query:submit", "data-exchange:query:approve",
                        "data-exchange:template:submit", "data-exchange:template:approve"), List.of(), "review");
    }
}

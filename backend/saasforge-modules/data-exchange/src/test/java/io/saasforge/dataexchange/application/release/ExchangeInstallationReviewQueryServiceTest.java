package io.saasforge.dataexchange.application.release;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.common.VersionAudit;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Instant;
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

class ExchangeInstallationReviewQueryServiceTest {
    private final Instant now = Instant.parse("2026-10-07T04:00:00Z");
    private final ExchangeInstallationCandidateRepository repository = mock(ExchangeInstallationCandidateRepository.class);
    private final MetadataOwnerAuthorizationPort ownership = mock(MetadataOwnerAuthorizationPort.class);
    private final ExchangeInstallationReviewQueryService service = new ExchangeInstallationReviewQueryService(repository, ownership);

    @ParameterizedTest
    @EnumSource(ExchangeResourceType.class)
    void readsRealCandidateInputAndReviewWithFreshOwnerAuthorityAndDatabaseProofTime(ExchangeResourceType type) {
        var candidate = candidate(type);
        allow(candidate);
        var input = ExchangePreparationInput.create(candidate.ref(), "{\"resourceCode\":\"actual-target\"}");
        when(repository.findPreparation(candidate.ref().owner(), type, candidate.ref().preparation(), 7L, "resource"))
                .thenReturn(Optional.of(input));
        var review = ExchangeCandidateReview.submitted(candidate.ref(), candidate.contentDigest(), candidate.bindingDigest(), candidate.originAudit(), 703L, now);
        when(repository.findReview(candidate.ref())).thenReturn(Optional.of(review));
        var result = service.inspect(context(704L, false), candidate.ref()).orElseThrow();
        assertThat(result.candidate()).isEqualTo(candidate);
        assertThat(result.input()).isEqualTo(input);
        assertThat(result.review()).isEqualTo(review);
        assertThat(result.validationState().name()).isEqualTo("VALID");
        assertThat(result.canSubmit()).isFalse();
        assertThat(result.canReview()).isTrue();
        assertThat(result.canOverride()).isFalse();
        verify(ownership).requireAllowed(any(), org.mockito.ArgumentMatchers.eq(candidate.ref().owner()),
                org.mockito.ArgumentMatchers.eq(ExchangeInstallationReviewQueryService.readPermission(type)));
    }

    @Test
    void checksFreshReadAuthorityBeforeReadingAnyCandidateOrInput() {
        var candidate = candidate(ExchangeResourceType.QUERY);
        when(ownership.requireAllowed(any(), any(), any())).thenThrow(new IllegalArgumentException("EXCHANGE_INSTALLATION_CONTEXT_DENIED"));
        assertThatThrownBy(() -> service.inspect(context(704L, false), candidate.ref()))
                .hasMessage("EXCHANGE_INSTALLATION_CONTEXT_DENIED");
        verify(repository, never()).find(any());
        verify(repository, never()).findPreparation(any(), any(), any(), any(), any());
    }

    @Test
    void participatingReviewerNeedsAnExplicitFreshSuperAdministratorException() {
        var candidate = candidate(ExchangeResourceType.QUERY);
        allow(candidate);
        when(repository.findReview(candidate.ref())).thenReturn(Optional.of(ExchangeCandidateReview.submitted(candidate.ref(),
                candidate.contentDigest(), candidate.bindingDigest(), candidate.originAudit(), 703L, now)));
        var ordinary = service.inspect(context(703L, false), candidate.ref()).orElseThrow();
        assertThat(ordinary.canReview()).isFalse();
        assertThat(ordinary.canOverride()).isFalse();
        when(ownership.requireAllowed(any(), any(), any())).thenReturn(new MetadataOwnerAuthorizationPort.Authorization(candidate.ref().owner(), "target-tenant", true));
        var privileged = service.inspect(context(703L, true), candidate.ref()).orElseThrow();
        assertThat(privileged.canReview()).isFalse();
        assertThat(privileged.canOverride()).isTrue();
        when(ownership.requireAllowed(any(), any(), any())).thenReturn(new MetadataOwnerAuthorizationPort.Authorization(candidate.ref().owner(), "target-tenant", false));
        assertThat(service.inspect(context(703L, true), candidate.ref()).orElseThrow().canOverride()).isFalse();
    }

    @Test
    void expiredProofCannotOfferSubmissionAndChangedReviewCannotBePresentedAsCurrent() {
        var candidate = candidate(ExchangeResourceType.DATA_SOURCE);
        allow(candidate);
        when(repository.validationTime()).thenReturn(now.plusSeconds(600));
        var expired = service.inspect(context(704L, false), candidate.ref()).orElseThrow();
        assertThat(expired.validationState().name()).isEqualTo("EXPIRED");
        assertThat(expired.canSubmit()).isFalse();
        var changed = ExchangeCandidateReview.submitted(candidate.ref(), "f".repeat(64), candidate.bindingDigest(), candidate.originAudit(), 703L, now);
        when(repository.findReview(candidate.ref())).thenReturn(Optional.of(changed));
        assertThatThrownBy(() -> service.inspect(context(704L, false), candidate.ref()))
                .isInstanceOf(IllegalStateException.class);
    }

    private void allow(ExchangeInstallationCandidateRepository.Candidate candidate) {
        when(ownership.requireAllowed(any(), any(), any())).thenReturn(new MetadataOwnerAuthorizationPort.Authorization(candidate.ref().owner(), "target-tenant", false));
        when(repository.find(candidate.ref())).thenReturn(Optional.of(candidate));
        when(repository.findPreparation(candidate.ref().owner(), candidate.ref().type(), candidate.ref().preparation(), 7L, "resource"))
                .thenReturn(Optional.of(ExchangePreparationInput.create(candidate.ref(), "{}")));
        when(repository.findValidation(candidate.ref())).thenReturn(Optional.of(new ExchangeInstallationValidationService.Validation(candidate.ref(), candidate.subjectDigest(), 701L, now, now.plusSeconds(600))));
        when(repository.validationTime()).thenReturn(now.plusSeconds(1));
    }

    private ExchangeInstallationCandidateRepository.Candidate candidate(ExchangeResourceType type) {
        var ref = new ExchangeCandidateRef(new NativeMetadataOwner(MetadataScope.TENANT, 11L, 9L), type, 101L, 111L,
                new NativeInstallationReference(901L, 3, "d".repeat(64)), 7L, "resource");
        var source = type == ExchangeResourceType.DATA_SOURCE ? ref : new ExchangeCandidateRef(ref.owner(), ExchangeResourceType.DATA_SOURCE,
                102L, 112L, ref.preparation(), 7L, "source");
        var target = new ExchangeCandidateBindings.DataSourceTarget(source.owner(), source.resourceId(), source.versionId(), "a".repeat(64),
                301L, "b".repeat(64), "c".repeat(64), false, source);
        var bindings = new ExchangeCandidateBindings(ref, false, type == ExchangeResourceType.TEMPLATE ? null : target, null, null, null);
        return new ExchangeInstallationCandidateRepository.Candidate(ref, "a".repeat(64), bindings,
                VersionAudit.created(701L, now).edit(702L), ExchangeVersionStatus.SEALED);
    }

    private SecurityContext context(Long actor, boolean admin) {
        return new SecurityContext(new TenantContext(7L, "operation", "ORGANIZATION", "Operation tenant", 1L),
                new AppContext(11L, "app", "App", 1L), new SecurityActor(PrincipalType.SYS_USER, actor, "Actual actor", "INTERNAL"),
                admin ? Set.of("SUPER_ADMIN") : Set.of(), Set.of("data-exchange:data-source:read", "data-exchange:data-source:submit", "data-exchange:data-source:approve",
                "data-exchange:query:read", "data-exchange:query:submit", "data-exchange:query:approve", "data-exchange:template:read", "data-exchange:template:submit", "data-exchange:template:approve"),
                List.of(), "review-query");
    }
}

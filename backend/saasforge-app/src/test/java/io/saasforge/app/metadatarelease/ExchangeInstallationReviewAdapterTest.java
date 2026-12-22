package io.saasforge.app.metadatarelease;

import io.saasforge.app.metadatarelease.adapter.ExchangeInstallationReviewAdapter;
import io.saasforge.app.metadatarelease.adapter.ExchangeMetadataContributor;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.application.release.ExchangeCandidateBindings;
import io.saasforge.dataexchange.application.release.ExchangeCandidateRef;
import io.saasforge.dataexchange.application.release.ExchangeInstallationApprovalService;
import io.saasforge.dataexchange.application.release.ExchangeInstallationReviewQueryService;
import io.saasforge.dataexchange.application.release.ExchangePreparationInput;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.common.VersionAudit;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ExchangeInstallationReviewAdapterTest {
    private final Instant now = Instant.parse("2026-10-07T04:00:00Z");
    private final ReleaseInstallationRepository installations = mock(ReleaseInstallationRepository.class);
    private final InstallationMaterialRepository materials = mock(InstallationMaterialRepository.class);
    private final ExchangeInstallationReviewQueryService queries = mock(ExchangeInstallationReviewQueryService.class);
    private final ExchangeInstallationApprovalService approvals = mock(ExchangeInstallationApprovalService.class);
    private final ExchangeInstallationReviewAdapter adapter = new ExchangeInstallationReviewAdapter(installations, materials, queries, approvals);
    private final InstallationMaterialRepository.Scope scope = new InstallationMaterialRepository.Scope(11L, 7L, 901L, 1);

    @Test
    void listsRealPreparedCandidateAndSubmissionResolvesNativeReferenceFromCurrentMaterial() {
        var access = access(true);
        var prepared = MetadataApplicationTestData.prepared(11, 7, 901, "EXCHANGE_QUERY_VERSION", "target-query", 81, 101, 111, Map.of(), now);
        var ref = ExchangeMetadataContributor.nativeReference(access, prepared.reference());
        var candidate = candidate(ref);
        installation(7L);
        when(materials.list(scope)).thenReturn(List.of(prepared.material()));
        when(materials.prepared(scope, 81L)).thenReturn(Optional.of(prepared));
        when(queries.inspect(any(), eq(ref))).thenReturn(Optional.of(new ExchangeInstallationReviewQueryService.Inspection(candidate,
                ExchangePreparationInput.create(ref, "{\"sql\":\"select id from sample\"}"), null,
                ExchangeInstallationReviewQueryService.ValidationState.VALID, now.plusSeconds(600), true, false, false)));
        var page = adapter.list(access, 901L, 1, 10);
        assertThat(page.total()).isEqualTo(1);
        assertThat(page.items().getFirst().versionId()).isEqualTo(111L);
        assertThat(page.items().getFirst().resourceCode()).isEqualTo("target-query");
        assertThat(page.items().getFirst().subjectDigest()).isEqualTo(candidate.subjectDigest());
        adapter.submit(access, 901L, 111L, candidate.subjectDigest());
        verify(approvals).submitCandidate(access.securityContext(), ref, candidate.subjectDigest());
    }

    @Test
    void excludesUnreadableTypesBeforeLoadingPreparedCandidateOrNativeInput() {
        var prepared = MetadataApplicationTestData.prepared(11, 7, 901, "EXCHANGE_QUERY_VERSION", "hidden-query", 81, 101, 111, Map.of(), now);
        installation(7L);
        when(materials.list(scope)).thenReturn(List.of(prepared.material()));
        assertThat(adapter.list(access(false), 901L, 1, 10).items()).isEmpty();
        verifyNoInteractions(queries, approvals);
    }

    @Test
    void foreignOperationTenantAndUnknownNativeVersionCannotReachOwnedMutation() {
        installation(8L);
        assertThatThrownBy(() -> adapter.list(access(true), 901L, 1, 10)).hasMessage("METADATA_RELEASE_INSTALLATION_SCOPE_DENIED");
        verifyNoInteractions(materials, queries, approvals);
        installation(7L);
        when(materials.list(scope)).thenReturn(List.of());
        assertThatThrownBy(() -> adapter.submit(access(true), 901L, 777L, "a".repeat(64))).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(approvals);
    }

    private void installation(Long operationTenant) {
        when(installations.findInstallation(11L, 901L)).thenReturn(Optional.of(new ReleaseInstallationRepository.InstallationRecord(
                901L, 11L, 801L, InstallationState.APPROVAL_REQUIRED, 1, "a".repeat(64), "b".repeat(64), "c".repeat(64), 1, operationTenant)));
    }

    private ExchangeInstallationCandidateRepository.Candidate candidate(ExchangeCandidateRef ref) {
        var source = new ExchangeCandidateRef(ref.owner(), ExchangeResourceType.DATA_SOURCE, 102L, 112L, ref.preparation(), 7L, "source");
        var target = new ExchangeCandidateBindings.DataSourceTarget(source.owner(), source.resourceId(), source.versionId(), "a".repeat(64),
                301L, "b".repeat(64), "c".repeat(64), false, source);
        return new ExchangeInstallationCandidateRepository.Candidate(ref, "a".repeat(64), new ExchangeCandidateBindings(ref, false, target, null, null, null),
                VersionAudit.created(701L, now).edit(702L), ExchangeVersionStatus.SEALED);
    }

    private ReleaseAccess access(boolean admin) {
        var context = new SecurityContext(new TenantContext(7L, "operation", "ORGANIZATION", "Operation tenant", 1L),
                new AppContext(11L, "app-11", "App", 1L), new SecurityActor(PrincipalType.SYS_USER, 703L, "Actual operator", "INTERNAL"),
                admin ? Set.of("SUPER_ADMIN") : Set.of(), Set.of("metadata-release:installation:read"), List.of(), "review-adapter");
        return new ReleaseAccess(11L, "app-11", 7L, new ReleaseActor(PrincipalType.SYS_USER, 703L, null), context);
    }
}

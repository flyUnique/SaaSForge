package io.saasforge.app.metadatachange.adapter;

import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataResourceRegistry;
import io.saasforge.metadatachange.application.MetadataRevisionQueryService;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import io.saasforge.reporting.domain.definition.ReportDatasetBinding;
import io.saasforge.reporting.domain.formula.ReportExpression;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.definition.ReportVersionPage;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.domain.definition.ReportDefinition;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.definition.ReportVersionStatus;
import io.saasforge.reporting.domain.definition.ReportWorkbook;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class ReportMetadataVersionProviderTest {
    @Test void reportProjectionUsesTheSharedCacheAndStillReauthorizesEveryRead() {
        var values = new java.util.HashMap<io.saasforge.metadatachange.core.MetadataContentReference, io.saasforge.metadatachange.core.MetadataSnapshot>();
        var loads = new java.util.concurrent.atomic.AtomicInteger();
        var cachingCodec = new MetadataSnapshotCodec(MetadataSnapshotCodec.DEFAULT_MAXIMUM_BYTES,
                (reference, loader) -> values.computeIfAbsent(reference, ignored -> { loads.incrementAndGet(); return loader.get(); }));
        var cachingProvider = new ReportMetadataVersionProvider(definitions, versions, new ReportAccessPolicy(), new ReportCanonicalJson(), cachingCodec);
        var context = context(2L, "ADMIN", Set.of("report:definition:read"));
        when(definitions.findByCode(2L, "same")).thenReturn(Optional.of(definition(2L)));
        when(versions.findById(2L, 202L)).thenReturn(Optional.of(ReportVersion.draft(202L, 2L, 10L, 2, payload("First"), "raw-one", 42L, Instant.EPOCH)));
        var first = cachingProvider.get(context, identity(2L), 202L);
        assertThat(cachingProvider.get(context, identity(2L), 202L).snapshot()).isEqualTo(first.snapshot());
        assertThat(loads).hasValue(1);
        when(versions.findById(2L, 202L)).thenReturn(Optional.of(ReportVersion.draft(202L, 2L, 10L, 2, payload("Changed"), "raw-two", 42L, Instant.EPOCH)));
        assertThat(cachingProvider.get(context, identity(2L), 202L).snapshot().canonicalJson()).contains("Changed");
        assertThat(loads).hasValue(2);
        assertThatThrownBy(() -> cachingProvider.get(context(2L, "ADMIN", Set.of()), identity(2L), 202L)).isInstanceOf(RuntimeException.class);
        assertThat(loads).hasValue(2);
        verify(definitions, org.mockito.Mockito.times(3)).findByCode(2L, "same");
    }
    private final ReportDefinitionRepository definitions = mock(ReportDefinitionRepository.class);
    private final ReportVersionRepository versions = mock(ReportVersionRepository.class);
    private final ReportMetadataVersionProvider provider = new ReportMetadataVersionProvider(definitions, versions,
            new ReportAccessPolicy(), new ReportCanonicalJson(), new MetadataSnapshotCodec());

    @Test void nativeListAcceptsLegalNearOneMiBReportEvenWhenStringIdsExpandItsDisplay() {
        var reader = largeReportReader();
        var result = reader.list(context(2L, "ADMIN", Set.of("report:definition:read")), identity(2L), 1, 20);
        assertThat(result.items()).hasSize(2);
        assertThat(result.items().getFirst().snapshot().canonicalJson().getBytes(StandardCharsets.UTF_8).length)
                .isGreaterThan(1024 * 1024);
    }
    @Test void nativeDetailAcceptsLegalNearOneMiBReport() {
        var reader = largeReportReader();
        assertThat(reader.get(context(2L, "ADMIN", Set.of("report:definition:read")), identity(2L), 202L)
                .snapshot().canonicalJson()).contains("datasetVersionId\":\"9007199254740993\"");
    }
    @Test void nativeCompareUsesItsResourceOwnedLimit() {
        var reader = largeReportReader();
        var comparison = reader.compare(context(2L, "ADMIN", Set.of("report:definition:read")), identity(2L), 101L, 202L);
        assertThat(comparison.compatible()).isTrue();
        assertThat(comparison.differences()).hasSize(1);
        assertThat(comparison.differences().getFirst().path()).isEqualTo("/title");
    }
    @Test void nativeReferenceIdsAreStringsWithoutChangingTheAuthoritativePayloadOrDigest() {
        var payload = payloadWithReferences("References");
        var canonical = new ReportCanonicalJson();
        String nativeJson = canonical.write(payload);
        var version = ReportVersion.draft(202L, 2L, 10L, 2, payload, "native-digest", 42L, Instant.EPOCH);
        when(definitions.findByCode(2L, "same")).thenReturn(Optional.of(definition(2L)));
        when(versions.findById(2L, 202L)).thenReturn(Optional.of(version));
        var revision = provider.get(context(2L, "ADMIN", Set.of("report:definition:read")), identity(2L), 202L);
        assertThat(revision.snapshot().canonicalJson()).contains("\"datasetVersionId\":\"9007199254740993\"",
                "\"metricVersionId\":\"9007199254740995\"", "\"metricId\":\"19\"",
                "\"maximumRows\":100").doesNotContain("\"datasetId\"");
        assertThat(canonical.write(payload)).isEqualTo(nativeJson).contains("\"datasetVersionId\":9007199254740993");
        assertThat(version.currentDefinitionContentDigest()).isEqualTo("native-digest");
        assertThat(revision.contentRevision()).isEqualTo("202:0:native-digest");
    }
    @Test void oversizedNativeSourceStillFailsAtItsOwnOneMiBLimit() {
        var payload = payloadWithReferences("x".repeat(1024 * 1024));
        when(definitions.findByCode(2L, "same")).thenReturn(Optional.of(definition(2L)));
        when(versions.findById(2L, 202L)).thenReturn(Optional.of(
                ReportVersion.draft(202L, 2L, 10L, 2, payload, "native-digest", 42L, Instant.EPOCH)));
        assertThatThrownBy(() -> provider.get(context(2L, "ADMIN", Set.of("report:definition:read")), identity(2L), 202L))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("1048576");
    }
    private MetadataRevisionQueryService largeReportReader() {
        var canonical = new ReportCanonicalJson();
        int fixedBytes = canonical.write(payloadWithReferences("x")).getBytes(StandardCharsets.UTF_8).length - 1;
        var oldPayload = payloadWithReferences("a".repeat(1024 * 1024 - fixedBytes));
        var newPayload = payloadWithReferences("b".repeat(1024 * 1024 - fixedBytes));
        assertThat(canonical.write(newPayload).getBytes(StandardCharsets.UTF_8)).hasSize(1024 * 1024);
        var oldVersion = ReportVersion.draft(101L, 2L, 10L, 1, oldPayload, "old", 42L, Instant.EPOCH);
        var newVersion = ReportVersion.draft(202L, 2L, 10L, 2, newPayload, "new", 42L, Instant.EPOCH);
        when(definitions.findByCode(2L, "same")).thenReturn(Optional.of(definition(2L)));
        when(versions.findById(2L, 101L)).thenReturn(Optional.of(oldVersion));
        when(versions.findById(2L, 202L)).thenReturn(Optional.of(newVersion));
        when(versions.pageByDefinition(2L, 10L, 0, 20)).thenReturn(new ReportVersionPage(List.of(newVersion, oldVersion), 2, 0, 20));
        return new MetadataRevisionQueryService(mock(MetadataRevisionRepository.class),
                new MetadataResourceRegistry(List.of(), List.of(), List.of(provider)), new MetadataSnapshotCodec(), List.of());
    }
    private static ReportDefinitionPayload payloadWithReferences(String title) {
        return new ReportDefinitionPayload(1, title, List.of(), List.of(
                new ReportDatasetBinding("pinned", 9007199254740993L,
                        Map.of("metric", new ReportExpression.MetricRef(null, 9007199254740995L),
                                "live_metric", new ReportExpression.MetricRef(19L, null)),
                        List.of(), List.of(), Set.of(), 100)),
                new ReportWorkbook(List.of()), List.of(), ReportPresentation.workbook(), ZoneId.of("UTC"), Locale.ROOT);
    }

    @Test void twoAppsReadTheirNativeVersionsWithoutWritingAndSeparatePublicationFromLatest() {
        for (Long appId : List.of(2L, 3L)) {
            var identity = identity(appId);
            var draft = ReportVersion.draft(202L, appId, 10L, 2, payload("Draft"), "draft-digest", 42L, Instant.EPOCH);
            var published = mock(ReportVersion.class);
            when(published.id()).thenReturn(101L);
            when(published.appId()).thenReturn(appId);
            when(published.reportDefinitionId()).thenReturn(10L);
            when(published.revisionNo()).thenReturn(1);
            when(published.status()).thenReturn(ReportVersionStatus.PUBLISHED);
            when(published.payload()).thenReturn(payload("Published"));
            when(published.audit()).thenReturn(draft.audit());
            when(definitions.findByCode(appId, "same")).thenReturn(Optional.of(definition(appId)));
            when(versions.pageByDefinition(appId, 10L, 0, 20)).thenReturn(new ReportVersionPage(List.of(draft, published), 2, 0, 20));
            var result = provider.list(context(appId, "ADMIN", Set.of("report:definition:read")), identity, 1, 20);
            assertThat(result.items()).hasSize(2);
            assertThat(result.items().getFirst().lifecycle()).isEqualTo("DRAFT");
            assertThat(result.items().getFirst().effective()).isFalse();
            assertThat(result.items().get(1).effective()).isTrue();
            assertThat(result.items().getFirst().operation()).isNull();
            assertThat(result.items().getFirst().entryAppId()).isNull();
            assertThat(result.items().getFirst().changedBy()).isEqualTo(42L);
            assertThat(provider.canRestore(result.items().get(1))).isFalse();
            assertThat(result.items().get(1).restoreUnavailableReason()).isEqualTo("REPORT_NATIVE_RESTORE_UNSUPPORTED");
        }
        verify(definitions).findByCode(2L, "same");
        verify(definitions).findByCode(3L, "same");
        verify(versions).pageByDefinition(2L, 10L, 0, 20);
        verify(versions).pageByDefinition(3L, 10L, 0, 20);
        verifyNoMoreInteractions(definitions, versions);
    }
    @Test void draftMutationChangesContentRevisionWithoutChangingBusinessVersion() {
        var draft = ReportVersion.draft(202L, 2L, 10L, 2, payload("Before"), "before", 42L, Instant.EPOCH);
        when(definitions.findByCode(2L, "same")).thenReturn(Optional.of(definition(2L)));
        when(versions.findById(2L, 202L)).thenReturn(Optional.of(draft),
                Optional.of(draft.replaceDraft(payload("After"), "after", 43L, Instant.EPOCH.plusSeconds(1))));
        var context = context(2L, "ADMIN", Set.of("report:definition:read"));
        var before = provider.get(context, identity(2L), 202L);
        var after = provider.get(context, identity(2L), 202L);
        assertThat(after.id()).isEqualTo(before.id());
        assertThat(after.versionNo()).isEqualTo(before.versionNo());
        assertThat(after.contentRevision()).isNotEqualTo(before.contentRevision());
        assertThat(after.snapshot().digest()).isNotEqualTo(before.snapshot().digest());
    }
    @Test void checksPermissionTenantScopeAndIdentityBeforeRead() {
        assertThatThrownBy(() -> provider.list(context(2L, "ADMIN", Set.of("audit:operation-log:read")), identity(2L), 1, 20)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> provider.list(context(2L, "CUSTOMER", Set.of("report:definition:read")), identity(2L), 1, 20)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> provider.list(context(3L, "ADMIN", Set.of("report:definition:read")), identity(2L), 1, 20)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> provider.list(context(2L, "ADMIN", Set.of("report:definition:read")), new MetadataIdentity(MetadataScope.GLOBAL, null, "REPORT", "same"), 1, 20)).isInstanceOf(RuntimeException.class);
        verifyNoInteractions(definitions, versions);
    }
    @Test void archivedDefinitionKeepsReadableHistoryWithoutAnEffectiveVersion() {
        var context = context(2L, "ADMIN", Set.of("report:definition:read"));
        when(definitions.findByCode(2L, "same")).thenReturn(Optional.of(definition(2L).archive(42L, Instant.EPOCH)));
        when(versions.findById(2L, 202L)).thenReturn(Optional.of(
                ReportVersion.draft(202L, 2L, 10L, 2, payload("Draft"), "draft", 42L, Instant.EPOCH)));
        var revision = provider.get(context, identity(2L), 202L);
        assertThat(revision.snapshot().canonicalJson()).contains("Draft");
        assertThat(revision.effective()).isFalse();
        assertThat(provider.canRestore(revision)).isFalse();
    }
    @Test void rejectsVersionOfDifferentDefinitionAndBoundsPagination() {
        var context = context(2L, "ADMIN", Set.of("report:definition:read"));
        when(definitions.findByCode(2L, "same")).thenReturn(Optional.of(definition(2L)));
        when(versions.findById(2L, 202L)).thenReturn(Optional.of(ReportVersion.draft(202L, 2L, 99L, 1, payload("Other"), "other", 42L, Instant.EPOCH)));
        assertThatThrownBy(() -> provider.get(context, identity(2L), 202L)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> provider.list(context, identity(2L), 0, 20)).isInstanceOf(IllegalArgumentException.class);
        when(versions.pageByDefinition(2L, 10L, 10, 10)).thenReturn(new ReportVersionPage(List.of(), 2, 10, 10));
        assertThat(provider.list(context, identity(2L), 2, 10).total()).isEqualTo(2);
    }
    private static ReportDefinition definition(Long appId) {
        return ReportDefinition.create(10L, appId, "same", "Report", null, 101L, 42L, Instant.EPOCH)
                .publish(101L, 42L, Instant.EPOCH).createDraft(202L, 42L, Instant.EPOCH);
    }
    private static ReportDefinitionPayload payload(String title) {
        return new ReportDefinitionPayload(1, title, List.of(), List.of(), new ReportWorkbook(List.of()),
                List.of(), ReportPresentation.workbook(), ZoneId.of("UTC"), Locale.ROOT);
    }
    private static MetadataIdentity identity(Long appId) { return new MetadataIdentity(MetadataScope.APP, appId, "REPORT", "same"); }
    static SecurityContext context(Long appId, String tenantType, Set<String> permissions) {
        return new SecurityContext(new TenantContext(9L, "t", tenantType, "Tenant", 1), new AppContext(appId, "app", "App", 1),
                Set.of(9L), new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 42L, "Editor", "INTERNAL"), Set.of(), permissions,
                List.of(), null, Set.of(), Set.of(), "test", AuthenticationMethod.BEARER, 55L);
    }
}

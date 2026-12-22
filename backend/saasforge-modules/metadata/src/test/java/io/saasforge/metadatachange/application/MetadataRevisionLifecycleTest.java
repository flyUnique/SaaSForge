package io.saasforge.metadatachange.application;

import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataOperation;
import io.saasforge.metadatachange.core.MetadataResourceRegistry;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.core.MetadataRevisionPage;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.port.MetadataResourceAccessPolicy;
import io.saasforge.metadatachange.port.MetadataResourceSchema;
import io.saasforge.metadatachange.port.MetadataRevisionLifecycleProvider;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MetadataRevisionLifecycleTest {
    private final MetadataIdentity identity = new MetadataIdentity(MetadataScope.APP, 2L, "CONFIG", "same");
    private final MetadataRevisionRepository repository = mock(MetadataRevisionRepository.class);
    private final MetadataSnapshotCodec codec = new MetadataSnapshotCodec();

    @Test void decoratesOnePageInOneBatchWithoutReplacingContentIdentity() {
        var calls = new AtomicInteger();
        var first = revision(101L);
        var second = revision(100L);
        var lifecycle = provider((context, target, rows) -> {
            calls.incrementAndGet();
            assertThat(target).isEqualTo(identity);
            return rows.stream().map(row -> decorated(row, row.id().equals(101L) ? "DRAFT" : "PUBLISHED", row.id().equals(100L))).toList();
        });
        when(repository.listApp(2L, "CONFIG", "same", 0, 20)).thenReturn(new MetadataRevisionPage(List.of(first, second), 2));
        var page = reader(lifecycle).list(context(), identity, 1, 20);
        assertThat(calls.get()).isEqualTo(1);
        assertThat(page.currentRevisionId()).isEqualTo(101L);
        assertThat(page.items()).extracting(MetadataRevision::effective).containsExactly(false, true);
        assertThat(page.items()).extracting(MetadataRevision::snapshot).containsExactly(first.snapshot(), second.snapshot());
    }

    @Test void rejectsLifecycleProviderThatReplacesAuthoritativeContent() {
        when(repository.listApp(2L, "CONFIG", "same", 0, 20)).thenReturn(new MetadataRevisionPage(List.of(revision(101L)), 1));
        assertThatThrownBy(() -> reader(provider((context, target, rows) -> List.of(revision(999L))))
                .list(context(), identity, 1, 20)).isInstanceOf(IllegalStateException.class);
    }

    private MetadataRevisionQueryService reader(MetadataRevisionLifecycleProvider lifecycle) {
        var schema = mock(MetadataResourceSchema.class);
        var access = mock(MetadataResourceAccessPolicy.class);
        when(schema.resourceType()).thenReturn("CONFIG");
        when(access.resourceType()).thenReturn("CONFIG");
        return new MetadataRevisionQueryService(repository, new MetadataResourceRegistry(List.of(schema), List.of(access)), codec, List.of(lifecycle));
    }
    private MetadataRevisionLifecycleProvider provider(Decoration decoration) {
        return new MetadataRevisionLifecycleProvider() {
            public String resourceType() { return "CONFIG"; }
            public List<MetadataRevision> decorate(SecurityContext context, MetadataIdentity target, List<MetadataRevision> rows) {
                return decoration.apply(context, target, rows);
            }
        };
    }
    private MetadataRevision revision(Long id) {
        return new MetadataRevision(id, identity, id, null, MetadataOperation.UPDATE, codec.encode(1, "{\"mode\":\"LOCAL\"}", Set.of("mode")),
                null, 42L, 2L, 9L, Instant.EPOCH, null, null, id.toString(), null);
    }
    private MetadataRevision decorated(MetadataRevision row, String lifecycle, boolean effective) {
        return new MetadataRevision(row.id(), row.identity(), row.versionNo(), row.predecessorId(), row.operation(), row.snapshot(),
                row.restoredFromRevisionId(), row.changedBy(), row.entryAppId(), row.entryTenantId(), row.changedAt(), lifecycle, effective,
                row.contentRevision(), row.restoreUnavailableReason());
    }
    private SecurityContext context() {
        return new SecurityContext(new TenantContext(9L, "t", "PLATFORM", "Tenant", 1), new AppContext(2L, "app", "App", 1),
                new SecurityActor(PrincipalType.SYS_USER, 42L, "Editor", "INTERNAL"), Set.of(), Set.of(), List.of(), "test");
    }
    @FunctionalInterface private interface Decoration {
        List<MetadataRevision> apply(SecurityContext context, MetadataIdentity identity, List<MetadataRevision> revisions);
    }
}

package io.saasforge.metadatachange.application;

import io.saasforge.metadatachange.core.MetadataChangeCommand;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataOperation;
import io.saasforge.metadatachange.core.MetadataResourceRegistry;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.core.MetadataRevisionPage;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.port.MetadataResourceSchema;
import io.saasforge.metadatachange.port.MetadataResourceAccessPolicy;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import io.saasforge.metadatachange.port.MetadataVersionProvider;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class NativeMetadataVersionTest {
    private final MetadataVersionProvider provider = mock(MetadataVersionProvider.class);
    private final MetadataRevisionRepository repository = mock(MetadataRevisionRepository.class);
    private final MetadataIdentity identity = identity(2L);
    private MetadataResourceRegistry registry() {
        when(provider.resourceType()).thenReturn("NATIVE");
        return new MetadataResourceRegistry(List.of(), List.of(), List.of(provider));
    }
    private MetadataRevisionQueryService reader() {
        return new MetadataRevisionQueryService(repository, registry(), new MetadataSnapshotCodec(), List.of());
    }
    @Test void dispatchesScopedPagesAndDetailsWithoutWritingUnifiedHistory() {
        var reader = reader();
        for (Long appId : List.of(2L, 3L)) {
            var id = identity(appId);
            var c = context(appId);
            var revision = revision(id);
            when(provider.list(c, id, 2, 10)).thenReturn(new MetadataRevisionPage(List.of(revision), 11));
            when(provider.list(c, id, 1, 1)).thenReturn(new MetadataRevisionPage(List.of(revision), 11));
            when(provider.get(c, id, 100L)).thenReturn(revision);
            assertThat(reader.list(c, id, 2, 10).items()).containsExactly(revision);
            assertThat(reader.get(c, id, 100L)).isEqualTo(revision);
            verify(provider, times(2)).requireRead(c, id);
        }
        verifyNoInteractions(repository);
    }
    @Test void privateNativeHistoriesKeepTheirFullIdentityAndNeverUseStoredOrGlobalFallback() {
        var reader = reader();
        for (long[] namespace : new long[][] {{2L, 9L}, {2L, 10L}, {3L, 9L}}) {
            var id = new MetadataIdentity(MetadataScope.TENANT, namespace[0], namespace[1], "NATIVE", "same");
            var c = context(namespace[0], namespace[1]);
            var revision = revision(id);
            when(provider.list(c, id, 1, 10)).thenReturn(new MetadataRevisionPage(List.of(revision), 1));
            when(provider.get(c, id, 100L)).thenReturn(revision);
            assertThat(reader.list(c, id, 1, 10).items()).containsExactly(revision);
            assertThat(reader.get(c, id, 100L).identity()).isEqualTo(id);
        }
        var privateIdentity = new MetadataIdentity(MetadataScope.TENANT, 2L, 9L, "NATIVE", "same");
        assertThatThrownBy(() -> reader.get(context(2L, 10L), privateIdentity, 100L))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
        verifyNoInteractions(repository);
    }

    @Test void comparisonHonorsCustomNativeBudgetWithoutChangingStoredDefaults() {
        var c = context(2L);
        var snapshot = new MetadataSnapshotCodec(512 * 1024).encode(1,
                "{\"mode\":\"" + "x".repeat(400 * 1024) + "\"}", Set.of("mode"));
        var revision = new MetadataRevision(100L, identity, 1, null, null, snapshot, null, 42L, null, null, Instant.EPOCH, null, null, String.valueOf(100L), null);
        var reader = reader();
        when(provider.get(c, identity, 100L)).thenReturn(revision);
        when(provider.maximumSnapshotBytes()).thenReturn(512 * 1024);
        assertThat(reader.compare(c, identity, 100L, 100L).differences()).isEmpty();
        when(provider.maximumSnapshotBytes()).thenReturn(256 * 1024);
        assertThatThrownBy(() -> reader.compare(c, identity, 100L, 100L)).isInstanceOf(IllegalArgumentException.class);
        when(provider.maximumSnapshotBytes()).thenReturn(2 * 1024 * 1024 + 1);
        assertThatThrownBy(() -> reader.compare(c, identity, 100L, 100L)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void rejectsDuplicateNativeAndStoredSources() {
        registry();
        assertThatThrownBy(() -> new MetadataResourceRegistry(List.of(), List.of(), List.of(provider, provider)))
                .isInstanceOf(IllegalArgumentException.class);
        var schema = mock(MetadataResourceSchema.class);
        var policy = mock(MetadataResourceAccessPolicy.class);
        when(schema.resourceType()).thenReturn("NATIVE");
        when(policy.resourceType()).thenReturn("NATIVE");
        assertThatThrownBy(() -> new MetadataResourceRegistry(List.of(schema), List.of(policy), List.of(provider)))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void rejectsCrossAppInvalidPageAndFaultyProviderIdentity() {
        var reader = reader();
        assertThatThrownBy(() -> reader.get(context(3L), identity, 100L)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> reader.list(context(2L), identity, 0, 10)).isInstanceOf(IllegalArgumentException.class);
        when(provider.get(any(), eq(identity), eq(100L))).thenReturn(revision(identity(3L)));
        assertThatThrownBy(() -> reader.get(context(2L), identity, 100L)).isInstanceOf(RuntimeException.class);
        when(provider.list(any(), eq(identity), eq(1), eq(10)))
                .thenReturn(new MetadataRevisionPage(List.of(revision(identity(3L))), 1));
        assertThatThrownBy(() -> reader.list(context(2L), identity, 1, 10)).isInstanceOf(RuntimeException.class);
        verifyNoInteractions(repository);
    }
    @Test void storedRecorderRetainsTheDefaultLimitEvenIfASchemaUsesALargerCodec() {
        var stored = new MetadataIdentity(MetadataScope.APP, 2L, "STORED", "same");
        var schema = mock(MetadataResourceSchema.class);
        var policy = mock(MetadataResourceAccessPolicy.class);
        when(schema.resourceType()).thenReturn("STORED");
        when(policy.resourceType()).thenReturn("STORED");
        var snapshot = new io.saasforge.metadatachange.core.MetadataSnapshot(1,
                "{\"mode\":\"" + "x".repeat(300 * 1024) + "\"}", "a".repeat(64));
        when(schema.encode(1, snapshot.canonicalJson())).thenReturn(snapshot);
        var service = new MetadataChangeService(repository, new MetadataResourceRegistry(List.of(schema), List.of(policy)), Clock.systemUTC());
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThatThrownBy(() -> service.append(context(2L), new MetadataChangeCommand(stored, 0,
                    MetadataOperation.CREATE, snapshot, null))).isInstanceOf(IllegalArgumentException.class);
            verifyNoInteractions(repository);
        } finally { TransactionSynchronizationManager.clear(); }
    }
    @Test void recorderRejectsNativeDoubleWrite() {
        var service = new MetadataChangeService(repository, registry(), Clock.systemUTC());
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThatThrownBy(() -> service.append(context(2L), new MetadataChangeCommand(identity, 0,
                    MetadataOperation.DELETE, null, null))).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("native");
            verifyNoInteractions(repository);
        } finally { TransactionSynchronizationManager.clear(); }
    }
    private static MetadataIdentity identity(Long appId) { return new MetadataIdentity(MetadataScope.APP, appId, "NATIVE", "same"); }
    private static MetadataRevision revision(MetadataIdentity identity) {
        return new MetadataRevision(100L, identity, 1, null, null, null, null, 42L, null, null, Instant.EPOCH, null, null, String.valueOf(100L), null);
    }
    private static SecurityContext context(Long appId) { return context(appId, 9L); }
    private static SecurityContext context(Long appId, Long tenantId) {
        return new SecurityContext(new TenantContext(tenantId, "t", "ADMIN", "Tenant", 1),
                new AppContext(appId, "app", "App", 1), new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 42L, "Editor", "INTERNAL"),
                Set.of(), Set.of(), List.of(), "test");
    }
}

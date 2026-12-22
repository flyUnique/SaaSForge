package io.saasforge.metadatachange.adapter.persistence.mybatis;

import io.saasforge.metadatachange.core.MetadataContentReference;
import io.saasforge.metadatachange.core.MetadataSnapshot;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MetadataRevisionContentCacheTest {
    @Test void aColdPageLoadsMissingBodiesInOneExactOwnerBatchInsteadOfOneQueryPerRow() {
        var revisions = mock(MetadataRevisionMapper.class);
        var values = new HashMap<MetadataContentReference, MetadataSnapshot>();
        var repository = new MybatisMetadataRevisionRepository(mock(MetadataResourceHeadMapper.class), revisions,
                (reference, loader) -> values.computeIfAbsent(reference, ignored -> loader.get()));
        var snapshot = new MetadataSnapshotCodec().encode(1, "{\"mode\":\"LOCAL\"}", Set.of("mode"));
        var firstHeader = row("APP", 2L, null, null, snapshot);
        var secondHeader = new MetadataRevisionEntity(11L, "APP", 2L, null, "CONFIG", "same", 2L, 10L, "UPDATE", 1,
                null, snapshot.digest(), null, 42L, 2L, 9L, Instant.EPOCH);
        var secondBody = new MetadataRevisionEntity(11L, "APP", 2L, null, "CONFIG", "same", 2L, 10L, "UPDATE", 1,
                snapshot.canonicalJson(), snapshot.digest(), null, 42L, 2L, 9L, Instant.EPOCH);
        var identity = new MetadataIdentity(MetadataScope.APP, 2L, "CONFIG", "same");
        when(revisions.listAppReferences(2L, "CONFIG", "same", 0, 20)).thenReturn(List.of(firstHeader, secondHeader));
        when(revisions.countApp(2L, "CONFIG", "same")).thenReturn(2L);
        when(revisions.findExactBodies(identity, List.of(10L, 11L)))
                .thenReturn(List.of(row("APP", 2L, null, snapshot.canonicalJson(), snapshot), secondBody));
        assertThat(repository.listApp(2L, "CONFIG", "same", 0, 20).items()).hasSize(2);
        assertThat(repository.listApp(2L, "CONFIG", "same", 0, 20).items()).hasSize(2);
        verify(revisions, times(1)).findExactBodies(identity, List.of(10L, 11L));
        verify(revisions, times(2)).listAppReferences(2L, "CONFIG", "same", 0, 20);
        verify(revisions, times(0)).findApp(2L, "CONFIG", "same", 10L);
    }
    @Test void everyReadRechecksExactScopeAndImmutableReferenceWhileOnlyTheBodyIsCached() {
        var revisions = mock(MetadataRevisionMapper.class);
        var heads = mock(MetadataResourceHeadMapper.class);
        var values = new HashMap<MetadataContentReference, MetadataSnapshot>();
        var repository = new MybatisMetadataRevisionRepository(heads, revisions,
                (reference, loader) -> values.computeIfAbsent(reference, ignored -> loader.get()));
        var snapshot = new MetadataSnapshotCodec().encode(1, "{\"mode\":\"LOCAL\"}", Set.of("mode"));
        var header = row("APP", 2L, null, null, snapshot);
        var body = row("APP", 2L, null, snapshot.canonicalJson(), snapshot);
        when(revisions.findAppReference(2L, "CONFIG", "same", 10L)).thenReturn(header);
        when(revisions.findApp(2L, "CONFIG", "same", 10L)).thenReturn(body);
        when(revisions.listAppReferences(2L, "CONFIG", "same", 0, 20)).thenReturn(List.of(header));
        when(revisions.countApp(2L, "CONFIG", "same")).thenReturn(1L);
        assertThat(repository.findApp(2L, "CONFIG", "same", 10L).orElseThrow().snapshot()).isEqualTo(snapshot);
        assertThat(repository.findApp(2L, "CONFIG", "same", 10L).orElseThrow().snapshot()).isEqualTo(snapshot);
        assertThat(repository.listApp(2L, "CONFIG", "same", 0, 20).items()).hasSize(1);
        assertThat(repository.findApp(3L, "CONFIG", "same", 10L)).isEmpty();
        verify(revisions, times(2)).findAppReference(2L, "CONFIG", "same", 10L);
        verify(revisions, times(1)).findApp(2L, "CONFIG", "same", 10L);
        verify(revisions, times(1)).findAppReference(3L, "CONFIG", "same", 10L);
        assertThat(values).hasSize(1);
    }

    private static MetadataRevisionEntity row(String scope, Long app, Long tenant, String json, MetadataSnapshot snapshot) {
        return new MetadataRevisionEntity(10L, scope, app, tenant, "CONFIG", "same", 1L, null, "CREATE", 1,
                json, snapshot.digest(), null, 42L, 2L, 9L, Instant.EPOCH);
    }
}

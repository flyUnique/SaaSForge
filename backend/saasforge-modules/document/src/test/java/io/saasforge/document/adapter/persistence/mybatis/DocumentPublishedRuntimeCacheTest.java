package io.saasforge.document.adapter.persistence.mybatis;

import io.saasforge.cache.adapter.caffeine.CaffeineCacheLayer;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentCache;
import io.saasforge.cache.adapter.transaction.SpringCacheReadGuard;
import io.saasforge.cache.core.CacheLoadCoordinator;
import io.saasforge.cache.core.DefaultCacheGateway;
import io.saasforge.cache.core.ResolvedCachePolicy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DocumentPublishedRuntimeCacheTest {
    @Test void publishedPointerIsReadEveryTimeWhileExactSnapshotIsCached() {
        var clock = Clock.systemUTC();
        try (var loads = new CacheLoadCoordinator(4, Duration.ofSeconds(2))) {
            var cache = new NativeMetadataContentCache(new DefaultCacheGateway("document-test",
                    (scene, scope) -> new ResolvedCachePolicy(DocumentRevisionContent.DEFINITION.scene().defaultPolicy(), "one"),
                    new CaffeineCacheLayer(clock, 1048576), null, loads, new SpringCacheReadGuard(), clock));
            var mapper = mock(DocumentTemplateRevisionMapper.class); AtomicLong pointer = new AtomicLong(10);
            when(mapper.publishedDescriptor(1L, 2L)).thenAnswer(call -> row(pointer.get(), null));
            when(mapper.exactContent(any())).thenAnswer(call -> List.of(row(pointer.get(), "{\"revision\":" + pointer.get() + "}")));
            var repository = new MybatisDocumentTemplateRevisionRepository(mapper, cache);
            assertThat(repository.published(1L, 2L).orElseThrow().snapshotJson()).isEqualTo("{\"revision\":10}");
            assertThat(repository.published(1L, 2L).orElseThrow().snapshotJson()).isEqualTo("{\"revision\":10}");
            pointer.set(11);
            assertThat(repository.published(1L, 2L).orElseThrow().snapshotJson()).isEqualTo("{\"revision\":11}");
            verify(mapper, times(3)).publishedDescriptor(1L, 2L); verify(mapper, times(2)).exactContent(any());
            when(mapper.publishedDescriptor(1L, 2L)).thenReturn(null);
            assertThat(repository.published(1L, 2L)).isEmpty(); verify(mapper, times(2)).exactContent(any());
        }
    }

    private static DocumentRevisionReadRow row(long id, String snapshot) {
        var row = new DocumentRevisionReadRow(); row.id = id; row.appId = 1L; row.templateId = 2L;
        row.revisionNo = id; row.snapshotJson = snapshot; row.digest = Long.toString(id).repeat(32).substring(0, 64);
        row.changedByType = "SYS_USER"; row.changedBy = 3L; row.changedAt = Instant.EPOCH; return row;
    }
}

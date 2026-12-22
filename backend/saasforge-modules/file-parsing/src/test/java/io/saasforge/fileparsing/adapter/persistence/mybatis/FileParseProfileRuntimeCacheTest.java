package io.saasforge.fileparsing.adapter.persistence.mybatis;

import tools.jackson.databind.ObjectMapper;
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

class FileParseProfileRuntimeCacheTest {
    @Test void nativeProfileSelectionIsLiveWhileExactVersionBodyIsReused() {
        var configuration = new com.baomidou.mybatisplus.core.MybatisConfiguration();
        var assistant = new org.apache.ibatis.builder.MapperBuilderAssistant(configuration, "profile-test");
        assistant.setCurrentNamespace(FileParseProfileVersionMapper.class.getName());
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(assistant, FileParseProfileVersionEntity.class);
        var clock = Clock.systemUTC();
        try (var loads = new CacheLoadCoordinator(4, Duration.ofSeconds(2))) {
            var gateway = new DefaultCacheGateway("profile-test", (scene, scope) -> new ResolvedCachePolicy(
                    FileParseProfileContent.DEFINITION.scene().defaultPolicy(), "one"),
                    new CaffeineCacheLayer(clock, 1048576), null, loads, new SpringCacheReadGuard(), clock);
            var profiles = mock(FileParseProfileMapper.class);
            var versions = mock(FileParseProfileVersionMapper.class);
            AtomicLong selected = new AtomicLong(10);
            when(profiles.selectRuntimeRow(any())).thenAnswer(call -> {
                var row = new FileParseProfileEntity(); row.id = 2L; row.appId = 1L; row.profileCode = "generic";
                row.currentVersionId = selected.get(); return row;
            });
            when(versions.selectRuntimeRow(any())).thenAnswer(call -> header(selected.get()));
            when(versions.selectExactContent(any())).thenAnswer(call -> {
                var row = header(selected.get()); row.inputPolicy = "{\"allowedContentTypes\":[\"image/png\"],\"maxBytes\":1024,\"maxPages\":1,\"maxPixelsPerPage\":1000}"; row.stageConfig = "[]";
                row.outputSchema = "{\"type\":\"object\"}"; row.qualityPolicy = "{\"minQualityScore\":80}"; row.reviewPolicy = "{\"required\":true}";
                row.retentionPolicy = "{\"intermediateDays\":7}"; return List.of(row);
            });
            var repository = new MybatisFileParseProfileRepository(profiles, versions,
                    new FileParsingEntityConverter(new tools.jackson.databind.json.JsonMapper()), new NativeMetadataContentCache(gateway));
            var first = repository.findCurrentPublishedVersion(1L, "generic").orElseThrow();
            ((tools.jackson.databind.node.ObjectNode) first.outputSchema()).put("caller", "changed");
            var second = repository.findCurrentPublishedVersion(1L, "generic").orElseThrow();
            assertThat(second.outputSchema().has("caller")).isFalse();
            assertThat(second.profileVersionId()).isEqualTo(10L);
            selected.set(11);
            assertThat(repository.findCurrentPublishedVersion(1L, "generic").orElseThrow().profileVersionId()).isEqualTo(11L);
            verify(versions, times(2)).selectExactContent(any()); verify(profiles, times(3)).selectRuntimeRow(any());
        }
    }

    private static FileParseProfileVersionEntity header(long id) {
        var row = new FileParseProfileVersionEntity(); row.id = id; row.appId = 1L; row.profileId = 2L;
        row.versionNo = 1; row.rowVersionNo = 0L; row.businessHandlerCode = "generic"; row.status = "PUBLISHED";
        row.contentHash = "a".repeat(64); row.createdAt = Instant.EPOCH; row.publishedAt = Instant.EPOCH;
        return row;
    }
}

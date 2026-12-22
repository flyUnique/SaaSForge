package io.saasforge.ai.adapter.persistence.mybatis;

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
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AiPromptRuntimeCacheTest {
    @Test void exactContentIsReusedWhileEffectiveSelectionRemainsLive() {
        var clock = Clock.systemUTC();
        try (var loads = new CacheLoadCoordinator(4, Duration.ofSeconds(2))) {
            var cache = new NativeMetadataContentCache(new DefaultCacheGateway("prompt-test",
                    (scene, scope) -> new ResolvedCachePolicy(AiPromptContentDefinition.DEFINITION.scene().defaultPolicy(), "one"),
                    new CaffeineCacheLayer(clock, 1048576), null, loads, new SpringCacheReadGuard(), clock));
            var configuration = new com.baomidou.mybatisplus.core.MybatisConfiguration();
            var assistant = new org.apache.ibatis.builder.MapperBuilderAssistant(configuration, "prompt-test");
            assistant.setCurrentNamespace(AiPromptTemplateMapper.class.getName());
            com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(assistant, AiPromptTemplateEntity.class);
            var mapper = mock(AiPromptTemplateMapper.class); var retired = new AtomicBoolean();
            when(mapper.selectRuntimeRow(any())).thenAnswer(call -> retired.get() ? null : row(false));
            when(mapper.selectExactContent(any())).thenAnswer(call -> List.of(row(true)));
            var repository = new MybatisPlusAiPromptTemplateRepository(mapper, new AiPromptTemplateEntityConverter(), cache);
            assertThat(repository.findEffectiveActive(1L, 3L, "generic", 1).orElseThrow().systemPromptTemplate()).isEqualTo("system");
            assertThat(repository.findEffectiveActive(1L, 3L, "generic", 1).orElseThrow().systemPromptTemplate()).isEqualTo("system");
            retired.set(true);
            assertThat(repository.findEffectiveActive(1L, 3L, "generic", 1)).isEmpty();
            verify(mapper, times(1)).selectExactContent(any()); verify(mapper, times(3)).selectRuntimeRow(any());
        }
    }
    private static AiPromptTemplateEntity row(boolean content) {
        var row = new AiPromptTemplateEntity(); row.id = 10L; row.appId = 1L; row.tenantId = 3L; row.useCaseCode = "generic";
        row.templateVersion = 1; row.maxOutputTokens = 100; row.temperature = java.math.BigDecimal.ZERO;
        row.status = "ACTIVE"; row.createdBy = 4L; row.updatedBy = 4L; row.createdAt = Instant.EPOCH; row.updatedAt = Instant.EPOCH; row.versionNo = 0L;
        if (content) { row.systemPromptTemplate = "system"; row.userPromptTemplate = "user"; row.variableSchemaJson = "{}"; row.outputJsonSchema = "{}"; }
        return row;
    }
}

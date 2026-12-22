package io.saasforge.notification.adapter.persistence.mybatis;

import io.saasforge.cache.adapter.caffeine.CaffeineCacheLayer;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentCache;
import io.saasforge.cache.adapter.transaction.SpringCacheReadGuard;
import io.saasforge.cache.core.CacheLoadCoordinator;
import io.saasforge.cache.core.DefaultCacheGateway;
import io.saasforge.cache.core.ResolvedCachePolicy;
import io.saasforge.notification.domain.MessageTriggerKey;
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

class NotificationRuleRuntimeCacheTest {
    @Test void disabledPrivateRuleStillShadowsSharedRuleAndColdWinnersAreOneBodyBatch() {
        var clock = Clock.systemUTC();
        try (var loads = new CacheLoadCoordinator(4, Duration.ofSeconds(2))) {
            var cache = new NativeMetadataContentCache(new DefaultCacheGateway("rule-test",
                    (scene, scope) -> new ResolvedCachePolicy(NotificationRuntimeContents.RULE.scene().defaultPolicy(), "one"),
                    new CaffeineCacheLayer(clock, 1048576), null, loads, new SpringCacheReadGuard(), clock));
            var configuration = new com.baomidou.mybatisplus.core.MybatisConfiguration();
            var assistant = new org.apache.ibatis.builder.MapperBuilderAssistant(configuration, "rule-test");
            assistant.setCurrentNamespace(MessageEventRuleMapper.class.getName());
            com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(assistant, MessageEventRuleEntity.class);
            var rules = mock(MessageEventRuleMapper.class); var disabled = new AtomicBoolean();
            when(rules.selectRuntimeRows(any())).thenAnswer(call -> List.of(row(10L, null, "same", "ENABLED", false),
                    row(11L, 3L, "same", disabled.get() ? "DISABLED" : "ENABLED", false), row(12L, null, "other", "ENABLED", false)));
            when(rules.selectExactContent(any())).thenAnswer(call -> List.of(row(11L, 3L, "same", "ENABLED", true), row(12L, null, "other", "ENABLED", true)));
            var repository = new MybatisPlusNotificationRepository( mock(MessageTemplateMapper.class), rules,
                    mock(MessageRequestMapper.class), mock(MessageDeliveryMapper.class), mock(InboxMessageMapper.class),
                    mock(MessageChannelAccountMapper.class), new NotificationEntityConverter(), cache);
            var trigger = MessageTriggerKey.event("generic.event", 1);
            assertThat(repository.findEnabledEventRules(1L, 3L, trigger)).extracting(rule -> rule.id()).containsExactly(11L, 12L);
            assertThat(repository.findEnabledEventRules(1L, 3L, trigger)).extracting(rule -> rule.conditionPayload())
                    .containsExactly("{\"value\":11}", "{\"value\":12}");
            disabled.set(true);
            assertThat(repository.findEnabledEventRules(1L, 3L, trigger)).extracting(rule -> rule.id()).containsExactly(12L);
            verify(rules, times(1)).selectExactContent(any()); verify(rules, times(3)).selectRuntimeRows(any());
        }
    }

    private static MessageEventRuleEntity row(Long id, Long tenant, String code, String status, boolean content) {
        var row = new MessageEventRuleEntity(); row.id = id; row.appId = 1L; row.tenantId = tenant; row.ruleCode = code;
        row.ruleName = code; row.triggerKind = "EVENT"; row.triggerCode = "generic.event"; row.triggerSchemaVersion = 1;
        row.status = status; row.priority = 0; row.createdBy = 4L; row.updatedBy = 4L; row.createdAt = Instant.EPOCH;
        row.updatedAt = Instant.EPOCH; row.versionNo = 0L;
        if (content) {
            row.conditionPayload = "{\"value\":" + id + "}"; row.recipientStrategy = "[]"; row.templateBindings = "[]";
            row.contextEnrichments = "[]"; row.throttlePolicy = "{}"; row.idempotencyPolicy = "{}";
        }
        return row;
    }
}

package io.saasforge.notification.autoconfigure;

import io.saasforge.notification.adapter.persistence.mybatis.InboxMessageMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageChannelAccountMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageDeliveryMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageEventRuleMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageRequestMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageTemplateMapper;
import io.saasforge.notification.adapter.retention.NotificationDeleteRetentionContributor;
import io.saasforge.notification.application.NotificationSecretCleanupService;
import io.saasforge.notification.domain.MessageDeliveryStatus;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.notification.port.NotificationSmsEffectPort;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionClass;
import io.saasforge.retention.core.RetentionResourceScope;
import io.saasforge.retention.port.RetentionCleanupContributor;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationPersistenceAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(NotificationPersistenceAutoConfiguration.class))
            .withBean(SqlSessionFactory.class, () -> mock(SqlSessionFactory.class))
            .withBean(io.saasforge.notification.adapter.persistence.mybatis.NotificationMqRuleReferenceMapper.class, () -> mock(io.saasforge.notification.adapter.persistence.mybatis.NotificationMqRuleReferenceMapper.class))
                .withBean(MessageTemplateMapper.class, () -> mock(MessageTemplateMapper.class))
            .withBean(MessageEventRuleMapper.class, () -> mock(MessageEventRuleMapper.class))
            .withBean(MessageRequestMapper.class, () -> mock(MessageRequestMapper.class))
            .withBean(MessageDeliveryMapper.class, () -> mock(MessageDeliveryMapper.class))
            .withBean(InboxMessageMapper.class, () -> mock(InboxMessageMapper.class))
            .withBean(MessageChannelAccountMapper.class, () -> mock(MessageChannelAccountMapper.class));

    @Test void nativeRuntimeRepositoryUsesTheRegisteredSharedCacheGateway() {
        var policyChecks = new java.util.concurrent.atomic.AtomicInteger();
        contextRunner
                .withConfiguration(AutoConfigurations.of(io.saasforge.cache.autoconfigure.CacheCoreAutoConfiguration.class, NotificationCacheAutoConfiguration.class))
                .withBean(java.time.Clock.class, java.time.Clock::systemUTC)
                .withBean(io.saasforge.cache.core.CachePolicyResolver.class, () -> (code, scope) -> {
                    policyChecks.incrementAndGet();
                    return new io.saasforge.cache.core.ResolvedCachePolicy(io.saasforge.cache.core.CachePolicy.off(), "test");
                })
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(io.saasforge.cache.core.CacheSceneRegistry.class).require("message-template-content").defaultPolicy().mode())
                            .isEqualTo(io.saasforge.cache.core.CacheMode.LOCAL);
                    assertThat(context.getBean(io.saasforge.notification.port.NotificationRepository.class).findRuntimeTemplateById(1L, 2L, 3L)).isEmpty();
                    assertThat(policyChecks).hasValue(1);
                });
    }

    @Test
    void registersNotificationRepositoryWhenMappersExist() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(NotificationRepository.class);
            assertThat(context).hasSingleBean(io.saasforge.notification.application.NotificationSecretStartupNormalizer.class);
            assertThat(context.getBeansOfType(RetentionCleanupContributor.class)).hasSize(3);
        });
    }

    @Test
    void registersIndependentSecretMaintenanceWithoutRetentionTargets() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(io.saasforge.notification.application.NotificationSecretCleanupService.class);
            assertThat(context.getBeansOfType(RetentionCleanupContributor.class).values())
                    .allMatch(contributor -> contributor.policy().action() == io.saasforge.retention.core.RetentionAction.DELETE);
        });
    }

    @Test
    void assemblesNativeSmsEffectsIntoSecretExpiryAndRetentionWhenPresent() {
        var effects = mock(NotificationSmsEffectPort.class);
        var now = Instant.parse("2026-11-11T04:00:00Z");
        var claim = new MessageDeliveryMapper.SmsDeliveryClaim(5L, 3L, 2L, MessageDeliveryStatus.SENDING);
        when(effects.find(7L, 11L, 5L, 2L)).thenReturn(Optional.of(new NotificationSmsEffectPort.Effect(2L, now, null)));
        contextRunner.withBean(NotificationSmsEffectPort.class, () -> effects).run(context -> {
            var requests = context.getBean(MessageRequestMapper.class);
            var deliveries = context.getBean(MessageDeliveryMapper.class);
            when(requests.lockDueSecretRequests(7L, 11L, now, List.of(3L))).thenReturn(List.of(3L));
            when(requests.clearExpiredSecrets(7L, 11L, now, List.of(3L))).thenReturn(1);
            when(deliveries.lockSmsDeliveryClaims(7L, 11L, List.of(3L), true)).thenReturn(List.of(claim));
            when(deliveries.projectNativeSmsSecretOutcome(7L, 11L, claim, false, null, null, now)).thenReturn(1);
            assertThat(context.getBean(NotificationSecretCleanupService.class).expireAndClear(7L, 11L, now, List.of(3L))).isOne();
            verify(deliveries).projectNativeSmsSecretOutcome(7L, 11L, claim, false, null, null, now);

            when(requests.lockDueRequests(7L, 11L, RetentionClass.OPERATIONAL.name(), now, false, List.of(3L)))
                    .thenReturn(List.of(3L));
            when(deliveries.lockSmsDeliveryClaims(7L, 11L, List.of(3L), false)).thenReturn(List.of(claim));
            var retention = context.getBean("notificationOperationalRetentionContributor", NotificationDeleteRetentionContributor.class);
            var scope = new RetentionCleanupContext(7L, 11L, 9L, now, now, false, RetentionResourceScope.APP);
            assertThat(retention.apply(scope, RetentionAction.DELETE, List.of(3L)).deletedCount()).isZero();
            verify(deliveries).lockSmsDeliveryClaims(7L, 11L, List.of(3L), false);
        });
    }

    @Test
    void backsOffWhenRepositoryAlreadyExists() {
        NotificationRepository customRepository = mock(NotificationRepository.class);

        contextRunner
                .withBean(NotificationRepository.class, () -> customRepository)
                .run(context -> assertThat(context).getBean(NotificationRepository.class).isSameAs(customRepository));
    }
}

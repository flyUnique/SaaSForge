package io.saasforge.notification.autoconfigure;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import io.saasforge.notification.adapter.persistence.mybatis.InboxMessageMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageChannelAccountMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageDeliveryMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageEventRuleMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageRequestMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageTemplateMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MybatisPlusNotificationRepository;
import io.saasforge.notification.adapter.retention.NotificationDeleteRetentionContributor;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.notification.port.NotificationSmsEffectPort;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.util.Optional;

@AutoConfiguration(after = MybatisPlusAutoConfiguration.class)
@ConditionalOnClass({
        SqlSessionFactory.class,
        MessageTemplateMapper.class,
        MessageEventRuleMapper.class,
        MessageRequestMapper.class,
        MessageDeliveryMapper.class,
        InboxMessageMapper.class,
        MessageChannelAccountMapper.class
})
@ConditionalOnBean(SqlSessionFactory.class)
public class NotificationPersistenceAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean({
            MessageTemplateMapper.class,
            MessageEventRuleMapper.class,
            MessageRequestMapper.class,
            MessageDeliveryMapper.class,
            InboxMessageMapper.class,
            MessageChannelAccountMapper.class
    })
    public static MapperScannerConfigurer notificationMapperScannerConfigurer() {
        MapperScannerConfigurer configurer = new MapperScannerConfigurer();
        configurer.setBasePackage("io.saasforge.notification.adapter.persistence.mybatis");
        configurer.setAnnotationClass(Mapper.class);
        return configurer;
    }

    @Bean
    @ConditionalOnMissingBean(NotificationRepository.class)
    public NotificationRepository notificationRepository(
            MessageTemplateMapper templateMapper,
            MessageEventRuleMapper eventRuleMapper,
            MessageRequestMapper requestMapper,
            MessageDeliveryMapper deliveryMapper,
            InboxMessageMapper inboxMapper,
            MessageChannelAccountMapper channelAccountMapper,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.cache.adapter.metadata.NativeMetadataContentCache> cache
    ) {
        return new MybatisPlusNotificationRepository(
                templateMapper,
                eventRuleMapper,
                requestMapper,
                deliveryMapper,
                inboxMapper,
                channelAccountMapper,
                new io.saasforge.notification.adapter.persistence.mybatis.NotificationEntityConverter(),
                cache.getIfAvailable()
        );
    }

    @Bean
    @org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization
    @ConditionalOnMissingBean(io.saasforge.notification.application.NotificationSecretStartupNormalizer.class)
    public io.saasforge.notification.application.NotificationSecretStartupNormalizer notificationSecretStartupNormalizer(
            MessageRequestMapper requests, MessageDeliveryMapper deliveries, InboxMessageMapper inbox,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.notification.application.NotificationSecretCodec> codec,
            org.springframework.beans.factory.ObjectProvider<org.springframework.transaction.PlatformTransactionManager> transactions,
            org.springframework.beans.factory.ObjectProvider<java.time.Clock> clock) {
        return new io.saasforge.notification.application.NotificationSecretStartupNormalizer(requests,deliveries,inbox,
                codec::getIfAvailable, new org.springframework.transaction.support.TransactionTemplate(transactions.getIfAvailable()),
                clock.getIfAvailable(java.time.Clock::systemUTC));
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.notification.application.NotificationSecretCleanupService.class)
    public io.saasforge.notification.application.NotificationSecretCleanupService notificationSecretCleanupService(
            MessageRequestMapper requests, MessageDeliveryMapper deliveries, InboxMessageMapper inbox,
            Optional<NotificationSmsEffectPort> nativeSmsEffects) {
        return new io.saasforge.notification.application.NotificationSecretCleanupService(requests, deliveries, inbox, nativeSmsEffects);
    }

    @Bean
    @ConditionalOnMissingBean(name = "notificationOperationalRetentionContributor")
    public NotificationDeleteRetentionContributor notificationOperationalRetentionContributor(
            MessageRequestMapper requestMapper,
            MessageDeliveryMapper deliveryMapper,
            InboxMessageMapper inboxMapper,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.notification.port.NotificationHttpRetentionPort> httpRetention,
            Optional<NotificationSmsEffectPort> nativeSmsEffects
    ) {
        return NotificationDeleteRetentionContributor.operational(requestMapper, deliveryMapper, inboxMapper,
                () -> httpRetention.getIfAvailable(io.saasforge.notification.port.NotificationHttpRetentionPort::none), nativeSmsEffects);
    }

    @Bean
    @ConditionalOnMissingBean(name = "notificationSecurityRetentionContributor")
    public NotificationDeleteRetentionContributor notificationSecurityRetentionContributor(
            MessageRequestMapper requestMapper,
            MessageDeliveryMapper deliveryMapper,
            InboxMessageMapper inboxMapper,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.notification.port.NotificationHttpRetentionPort> httpRetention,
            Optional<NotificationSmsEffectPort> nativeSmsEffects
    ) {
        return NotificationDeleteRetentionContributor.security(requestMapper, deliveryMapper, inboxMapper,
                () -> httpRetention.getIfAvailable(io.saasforge.notification.port.NotificationHttpRetentionPort::none), nativeSmsEffects);
    }

    @Bean
    @ConditionalOnMissingBean(name = "notificationRegulatedRetentionContributor")
    public NotificationDeleteRetentionContributor notificationRegulatedRetentionContributor(
            MessageRequestMapper requestMapper,
            MessageDeliveryMapper deliveryMapper,
            InboxMessageMapper inboxMapper,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.notification.port.NotificationHttpRetentionPort> httpRetention,
            Optional<NotificationSmsEffectPort> nativeSmsEffects
    ) {
        return NotificationDeleteRetentionContributor.regulated(requestMapper, deliveryMapper, inboxMapper,
                () -> httpRetention.getIfAvailable(io.saasforge.notification.port.NotificationHttpRetentionPort::none), nativeSmsEffects);
    }
    @Bean
    @ConditionalOnMissingBean(io.saasforge.notification.port.NotificationMqRuleReferences.class)
    public io.saasforge.notification.port.NotificationMqRuleReferences notificationMqRuleReferences(
            io.saasforge.notification.adapter.persistence.mybatis.NotificationMqRuleReferenceMapper mapper) {
        return mapper::hasPublishedReference;
    }

}

package io.saasforge.messaging.autoconfigure;

import io.saasforge.messaging.core.config.MessagingChannelDefinition;
import io.saasforge.messaging.core.config.MessagingHandlerDefinition;
import io.saasforge.messaging.core.config.service.MessagingConnectionService;
import io.saasforge.messaging.core.config.service.MessagingBindingService;
import io.saasforge.messaging.core.config.service.MessagingSubscriptionService;
import io.saasforge.messaging.core.config.service.MessagingConfigurationErrors;
import io.saasforge.messaging.port.config.MessagingConnectionRepository;
import io.saasforge.messaging.port.config.MessagingBindingRepository;
import io.saasforge.messaging.port.config.MessagingSubscriptionRepository;
import io.saasforge.messaging.port.config.MessagingConfigurationActionWriter;
import io.saasforge.messaging.port.config.MessagingManagedCredentialPort;
import io.saasforge.messaging.port.config.MessagingChannelCatalog;
import io.saasforge.messaging.port.config.MessagingHandlerCatalog;
import io.saasforge.messaging.port.config.SystemMessageTargetCatalog;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.messaging.core.MessagingProbeRegistry;
import io.saasforge.messaging.core.MessagingTargetResolver;
import io.saasforge.messaging.port.MessageHandler;
import org.apache.ibatis.session.SqlSessionFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import java.time.Clock;

@AutoConfiguration(after = MessagingConfigurationPersistenceAutoConfiguration.class)
@ConditionalOnBean(SqlSessionFactory.class)
public class MessagingConfigurationAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(Clock.class)
    public Clock messagingConfigurationClock() { return Clock.systemUTC(); }

    @Bean
    @ConditionalOnMissingBean(MessagingChannelCatalog.class)
    public MessagingChannelCatalog messagingChannelCatalog(ObjectProvider<MessagingChannelDefinition> channels) {
        return code -> {
            var matches = channels.stream().filter(value -> value.code().equals(code)).toList();
            if (matches.size()!=1) throw new IllegalArgumentException("messaging channel must have exactly one registered definition");
            return matches.getFirst();
        };
    }

    @Bean
    @ConditionalOnMissingBean(MessagingHandlerCatalog.class)
    public MessagingHandlerCatalog messagingHandlerCatalog(ObjectProvider<MessageHandler> handlers) {
        return code -> {
            var matches = handlers.stream().filter(value -> value.consumerCode().equals(code)).toList();
            if (matches.size()!=1) throw new IllegalArgumentException("messaging consumer must have exactly one registered Handler");
            return new MessagingHandlerDefinition(code,matches.getFirst().channelCode());
        };
    }

    @Bean
    @ConditionalOnMissingBean(SystemMessageTargetCatalog.class)
    public SystemMessageTargetCatalog systemMessageTargetCatalog() {
        return (context,owner,channel,connection) -> { throw MessagingConfigurationErrors.forbidden(); };
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.messaging.port.config.MessagingSubscriptionCatalog.class)
    public io.saasforge.messaging.port.config.MessagingSubscriptionCatalog messagingSubscriptionCatalog(
            io.saasforge.messaging.port.config.MessagingSubscriptionRuntimeRepository runtime,
            MessagingSubscriptionRepository subscriptions,MessagingTargetResolver targets,io.saasforge.messaging.port.config.MessagingConfigurationReadRepository reads) {
        return new io.saasforge.messaging.adapter.runtime.PersistentMessagingSubscriptionCatalog(runtime,subscriptions,targets,reads);
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.messaging.port.config.MessagingConnectionAccessResolver.class)
    public io.saasforge.messaging.port.config.MessagingConnectionAccessResolver messagingConnectionAccessResolver(MessagingTargetResolver targets,
            MessagingConnectionRepository connections,io.saasforge.messaging.port.config.MessagingSubscriptionCatalog catalog,
            ObjectProvider<MessagingManagedCredentialPort> managed) {
        return new io.saasforge.messaging.adapter.runtime.PersistentMessagingConnectionAccessResolver(targets,connections,catalog,managed.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean(MessagingTargetResolver.class)
    public MessagingTargetResolver messagingTargetResolver(MessagingConnectionRepository connections, MessagingBindingRepository bindings,
            SystemMessageTargetCatalog systemTargets) {
        return new MessagingTargetResolver(connections,bindings,systemTargets);
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.messaging.port.config.MessagingConnectionSettingsValidator.class)
    public io.saasforge.messaging.port.config.MessagingConnectionSettingsValidator messagingConnectionSettingsValidator(java.util.List<io.saasforge.messaging.port.BrokerClientFactory> factories) {
        return new io.saasforge.messaging.adapter.runtime.RegisteredBrokerSettingsValidator(factories);
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.messaging.core.config.service.MessagingConfigurationQueryService.class)
    public io.saasforge.messaging.core.config.service.MessagingConfigurationQueryService messagingConfigurationQueryService(
            MessagingConnectionRepository connections,MessagingBindingRepository bindings,MessagingSubscriptionRepository subscriptions,
            io.saasforge.messaging.port.config.MessagingConfigurationReadRepository reads,Clock clock) {
        return new io.saasforge.messaging.core.config.service.MessagingConfigurationQueryService(connections,bindings,subscriptions,reads,clock,java.time.Duration.ofSeconds(60));
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.messaging.core.config.service.MessagingConfigurationInspectionService.class)
    public io.saasforge.messaging.core.config.service.MessagingConfigurationInspectionService messagingConfigurationInspectionService(
            MessagingConnectionRepository repository,java.util.List<io.saasforge.messaging.port.BrokerClientFactory> factories,Clock clock,
            ObjectProvider<MessagingManagedCredentialPort> managed, ObjectProvider<MessagingProbeRegistry> probes) {
        return new io.saasforge.messaging.core.config.service.MessagingConfigurationInspectionService(repository,factories,clock,
                managed.getIfAvailable(),probes.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean(MessagingConnectionService.class)
    public MessagingConnectionService messagingConnectionService(MessagingConnectionRepository repository, MessagingConfigurationActionWriter actions, Clock clock, io.saasforge.messaging.port.config.MessagingConnectionSettingsValidator settingsValidator,
            ObjectProvider<MessagingManagedCredentialPort> managed) {
        return new MessagingConnectionService(repository,actions,clock,MybatisPlusIdGenerator::nextId,settingsValidator,managed.getIfAvailable());
    }
    @Bean
    @ConditionalOnMissingBean(MessagingBindingService.class)
    public MessagingBindingService messagingBindingService(MessagingBindingRepository repository, MessagingConnectionRepository connections,
            MessagingConfigurationActionWriter actions, SystemMessageTargetCatalog targets, MessagingChannelCatalog channels, Clock clock,
            java.util.List<io.saasforge.messaging.port.config.MessagingBindingReferenceContributor> references) {
        return new MessagingBindingService(repository,connections,actions,targets,channels,clock,MybatisPlusIdGenerator::nextId,references);
    }
    @Bean
    @ConditionalOnMissingBean(MessagingSubscriptionService.class)
    public MessagingSubscriptionService messagingSubscriptionService(MessagingSubscriptionRepository repository, MessagingBindingRepository bindings,
            MessagingConnectionRepository connections, MessagingConfigurationActionWriter actions, MessagingHandlerCatalog handlers, Clock clock, io.saasforge.messaging.port.config.MessagingConnectionSettingsValidator settingsValidator) {
        return new MessagingSubscriptionService(repository,bindings,connections,actions,handlers,clock,MybatisPlusIdGenerator::nextId,settingsValidator);
    }
}

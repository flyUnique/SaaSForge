package io.saasforge.app.credential.broker;

import io.saasforge.app.credential.broker.BrokerCredentialPolicy.Slot;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.credential.port.ScopedCredentialConsumerPort;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.iam.port.IamAppClientRepository;
import io.saasforge.messaging.adapter.runtime.MessagingClientRegistry;
import io.saasforge.messaging.adapter.runtime.MessagingSubscriptionCoordinator;
import io.saasforge.messaging.core.MessagingNodeIdentity;
import io.saasforge.messaging.core.MessagingTargetResolver;
import io.saasforge.messaging.port.MessageFrameProvenance;
import io.saasforge.messaging.port.config.MessagingConnectionRepository;
import io.saasforge.messaging.port.config.MessagingSubscriptionCatalog;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.security.AppContextResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.TaskScheduler;

import java.time.Clock;
import java.util.concurrent.RejectedExecutionException;

@Configuration(proxyBeanMethods = false)
public class ManagedBrokerCredentialConfiguration {
    @Bean
    @Lazy(false)
    BrokerCredentialSlots brokerCredentialSlots(JdbcTemplate jdbc, CredentialAdoptionReadiness readiness) {
        readiness.requireReady(BrokerCredentialPolicy.TYPE, BrokerCredentialSlots.STAGE, false);
        readiness.requireReady(BrokerCredentialSlots.NATIVE_BATCH, BrokerCredentialSlots.NATIVE_STAGE, false);
        var slots = new BrokerCredentialSlots(jdbc);
        slots.requireCompleteAdoption();
        slots.requireCompleteNativeAdoption();
        return slots;
    }

    @Bean
    ManagedBrokerCredentials managedBrokerCredentials(BrokerCredentialSlots slots, MessagingConnectionRepository connections,
            ObjectProvider<MessagingTargetResolver> targets, ObjectProvider<MessagingSubscriptionCatalog> subscriptions,
            ObjectProvider<MessagingNodeIdentity> node, CurrentCredentialUser users, IamTenantService tenants, AppContextResolver apps,
            IamAppClientRepository appClients, CredentialRepository records, CredentialBindingRepository bindings, ObjectProvider<CredentialBindingService> bindingService,
            ObjectProvider<CredentialAccessService> access, ObjectProvider<CredentialUnitOfWork> transactions,
            ObjectProvider<MessageFrameProvenance> provenance, Clock clock, ObjectProvider<TaskScheduler> scheduler,
            ObjectProvider<MessagingClientRegistry> clients, ObjectProvider<MessagingSubscriptionCoordinator> coordinator) {
        return new ManagedBrokerCredentials(slots, connections, targets, subscriptions, node, users, tenants, apps,
                appClients, records, bindings, bindingService, access, transactions, provenance, clock, binding -> {
                    var scope = binding.consumerScope();
                    var owner = new MetadataOwner(scope.ownerScope(), scope.appId(), scope.tenantId());
                    try {
                        scheduler.ifAvailable(tasks -> tasks.schedule(() -> {
                            clients.ifAvailable(registry -> registry.invalidateBinding(owner, binding.id(), binding.bindingGeneration()));
                            coordinator.ifAvailable(runtime -> runtime.invalidateBinding(owner, binding.id(), binding.bindingGeneration()));
                        }, clock.instant()));
                    } catch (RejectedExecutionException stopping) {
                        // Each node independently checks the persisted generation during reconciliation.
                    }
                });
    }

    @Bean
    ScopedCredentialConsumerPort kafkaCredentialConsumer(ManagedBrokerCredentials owner) {
        return owner.consumerPort(Slot.KAFKA);
    }

    @Bean
    ScopedCredentialConsumerPort rocketMqCredentialConsumer(ManagedBrokerCredentials owner) {
        return owner.consumerPort(Slot.ROCKETMQ);
    }

    @Bean
    ScopedCredentialConsumerPort rabbitAmqpCredentialConsumer(ManagedBrokerCredentials owner) {
        return owner.consumerPort(Slot.RABBITMQ_AMQP);
    }

    @Bean
    ScopedCredentialConsumerPort rabbitManagementCredentialConsumer(ManagedBrokerCredentials owner) {
        return owner.consumerPort(Slot.RABBITMQ_MANAGEMENT);
    }
}

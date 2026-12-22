package io.saasforge.app.credential.fileparsing;

import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.fileparsing.adapter.delivery.JdbcFileParseDeliverySubscriptions;
import io.saasforge.fileparsing.application.delivery.FileParseDeliverySubscriptionRepository;
import io.saasforge.fileparsing.application.delivery.FileParseDeliverySubscriptionService;
import io.saasforge.fileparsing.config.FileParseDeliveryProperties;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.iam.port.IamAppClientRepository;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.AuthorizationPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
public class ManagedFileParseDeliveryConfiguration {
    @Bean
    @Lazy(false)
    FileParseDeliverySubscriptionRepository fileParseDeliverySubscriptions(JdbcTemplate jdbc,
            CredentialAdoptionReadiness readiness, Environment environment) {
        FileParseDeliveryCutover.requireReady(readiness, jdbc, environment);
        return new JdbcFileParseDeliverySubscriptions(jdbc);
    }

    @Bean
    FileParseDeliveryAuthority fileParseDeliveryAuthority(FileParseDeliverySubscriptionRepository subscriptions,
            AsyncJobRepository jobs, AppContextResolver apps, IamTenantService tenants, IamAppClientRepository appClients,
            CurrentCredentialUser users, AuthorizationPort authorization, ObjectMapper mapper, Clock clock, FileParseDeliveryProperties properties) {
        return new FileParseDeliveryAuthority(subscriptions, jobs, apps, tenants, appClients, users, authorization, mapper, clock, properties);
    }

    @Bean
    ManagedFileParseDeliveryCredentials managedFileParseDeliveryCredentials(FileParseDeliverySubscriptionRepository subscriptions,
            FileParseDeliveryAuthority authority, CredentialRepository records, CredentialBindingRepository bindings,
            CredentialBindingService bindingService, CredentialAccessService access, Clock clock) {
        return new ManagedFileParseDeliveryCredentials(subscriptions, authority, records, bindings, bindingService, access, clock);
    }

    @Bean
    FileParseDeliverySubscriptionService fileParseDeliverySubscriptionService(FileParseDeliverySubscriptionRepository subscriptions,
            ManagedFileParseDeliveryCredentials access, Clock clock) {
        return new FileParseDeliverySubscriptionService(subscriptions, access, MybatisPlusIdGenerator::nextId, clock);
    }
}

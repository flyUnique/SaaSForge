package io.saasforge.app.credential.smtp;

import io.saasforge.app.credential.notification.NotificationCredentialExecutionAuthority;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.notification.adapter.channel.email.EmailChannelProperties;
import io.saasforge.notification.adapter.channel.email.SmtpConnection;
import io.saasforge.notification.port.NotificationRepository;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
public class ManagedSmtpCredentialConfiguration {
    @Bean
    @Lazy(false)
    SmtpCredentialSlots smtpCredentialSlots(JdbcTemplate jdbc, CredentialAdoptionReadiness readiness,
            EmailChannelProperties properties, Environment environment) {
        SmtpCredentialCutover.requireReady(readiness, properties, environment, jdbc);
        return new SmtpCredentialSlots(jdbc);
    }

    @Bean
    SmtpCredentialAuthority smtpCredentialAuthority(EmailChannelProperties properties, SmtpCredentialSlots slots,
            JdbcTemplate jdbc, CurrentCredentialUser users, NotificationCredentialExecutionAuthority executions) {
        return new SmtpCredentialAuthority(connection(properties), slots, jdbc, users, executions);
    }

    @Bean
    ManagedSmtpCredentials managedSmtpCredentials(EmailChannelProperties properties, SmtpCredentialSlots slots,
            SmtpCredentialAuthority authority, JdbcTemplate jdbc, CredentialRepository records, CredentialBindingRepository bindings,
            CredentialBindingService bindingService, CredentialAccessService access, CredentialUnitOfWork transactions,
            CurrentCredentialUser users, Clock clock, NotificationRepository notifications) {
        return new ManagedSmtpCredentials(connection(properties), slots, authority, jdbc, records, bindings, bindingService,
                access, transactions, users, clock, notifications);
    }

    private static SmtpConnection connection(EmailChannelProperties properties) {
        return properties.isEnabled() && properties.isAuthEnabled() ? SmtpConnection.from(properties) : null;
    }
}

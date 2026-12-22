package io.saasforge.app.credential.wrappedsms;

import io.saasforge.app.credential.notification.NotificationCredentialExecutionAuthority;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.notification.adapter.channel.sms.aliyun.AliyunWrappedSmsProperties;
import io.saasforge.notification.port.MessageChannelPort;
import io.saasforge.notification.port.NotificationRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
public class ManagedWrappedSmsCredentialConfiguration {

    @Bean
    @Lazy(false)
    WrappedSmsCredentialBinding wrappedSmsCredentialBinding(JdbcTemplate jdbc, CredentialAdoptionReadiness readiness,
            Environment environment) {
        WrappedSmsCredentialCutover.requireReady(readiness, environment);
        return new WrappedSmsCredentialBinding(jdbc);
    }

    @Bean
    WrappedSmsCredentialAuthority wrappedSmsCredentialAuthority(AliyunWrappedSmsProperties properties,
            WrappedSmsCredentialBinding slots, JdbcTemplate jdbc, CurrentCredentialUser users,
            NotificationCredentialExecutionAuthority executions, @Qualifier("smsMessageChannelPort") ObjectProvider<MessageChannelPort> smsChannel) {
        return new WrappedSmsCredentialAuthority(WrappedSmsCredentialBinding.routes(properties), slots, jdbc, users, executions, smsChannel);
    }

    @Bean
    ManagedWrappedSmsCredentials managedWrappedSmsCredentials(AliyunWrappedSmsProperties properties,
            WrappedSmsCredentialBinding slots, WrappedSmsCredentialAuthority authority, JdbcTemplate jdbc,
            CredentialRepository records, CredentialBindingRepository bindings, CredentialBindingService bindingService,
            CredentialAccessService access, CredentialUnitOfWork transactions, CurrentCredentialUser users, Clock clock,
            NotificationRepository notifications) {
        return new ManagedWrappedSmsCredentials(WrappedSmsCredentialBinding.routes(properties), slots, authority, jdbc,
                records, bindings, bindingService, access, transactions, users, clock, notifications);
    }
}

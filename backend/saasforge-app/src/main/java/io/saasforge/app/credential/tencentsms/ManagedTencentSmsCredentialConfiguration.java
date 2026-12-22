package io.saasforge.app.credential.tencentsms;

import io.saasforge.app.credential.notification.NotificationCredentialExecutionAuthority;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.notification.adapter.channel.sms.tencent.TencentCloudSmsProperties;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.port.MessageChannelPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.net.URI;

@Configuration(proxyBeanMethods = false)
public class ManagedTencentSmsCredentialConfiguration {

    @Bean
    @DependsOnDatabaseInitialization
    JdbcTencentSmsOwner jdbcTencentSmsOwner(JdbcTemplate jdbc) {
        return new JdbcTencentSmsOwner(jdbc);
    }

    @Bean
    TencentSmsManagement.TargetPolicy tencentSmsTargetPolicy() {
        return origin -> {
            if (!URI.create("https://sms.tencentcloudapi.com").equals(origin)
                    && !URI.create("https://sms.tencentcloudapi.com:443").equals(origin)) {
                throw new IllegalArgumentException("TENCENT_SMS_TARGET_INVALID");
            }
        };
    }

    @Bean
    TencentSmsManagement tencentSmsManagement(JdbcTencentSmsOwner owner, JdbcTemplate jdbc, CurrentCredentialUser users,
            CredentialBindingRepository bindings, CredentialBindingService bindingService, ManagedTencentSmsCredentials credentials,
            NotificationCredentialExecutionAuthority executions, TencentCloudSmsProperties properties,
            TencentSmsManagement.TargetPolicy targets, CredentialAdoptionReadiness readiness) {
        return new TencentSmsManagement(owner, jdbc, users, bindings, bindingService, credentials, executions, properties, targets, readiness);
    }

    @Bean
    @Lazy(false)
    ManagedTencentSmsCredentials managedTencentSmsCredentials(JdbcTencentSmsOwner owner, JdbcTemplate jdbc,
            CredentialAdoptionReadiness readiness, TencentCloudSmsProperties properties,
            ObjectProvider<CredentialAccessService> access, ObjectProvider<CredentialBindingService> bindingService,
            CredentialBindingRepository bindings, CredentialRepository records, Clock clock,
            NotificationCredentialExecutionAuthority executions, CurrentCredentialUser users,
            ObjectProvider<NotificationApplicationService> notifications,
            @Qualifier("smsMessageChannelPort") ObjectProvider<MessageChannelPort> smsChannel) {
        return new ManagedTencentSmsCredentials(owner, TencentSmsCredentialCutover.managed(owner, readiness, properties, jdbc), readiness,
                access, bindingService, bindings, records, clock, executions, users, jdbc, notifications, smsChannel);
    }
}

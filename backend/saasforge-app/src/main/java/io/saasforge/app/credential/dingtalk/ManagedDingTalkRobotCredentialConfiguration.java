package io.saasforge.app.credential.dingtalk;

import io.saasforge.app.credential.notification.NotificationCredentialExecutionAuthority;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.notification.application.NotificationSecretCodec;
import io.saasforge.notification.port.NotificationRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
public class ManagedDingTalkRobotCredentialConfiguration {
    @Bean
    @Lazy(false)
    DingTalkRobotCredentialSlots dingTalkRobotCredentialSlots(JdbcTemplate jdbc, CredentialAdoptionReadiness readiness) {
        readiness.requireReady(DingTalkRobotCredentialCutover.BATCH, DingTalkRobotCredentialCutover.STAGE, false);
        return new DingTalkRobotCredentialSlots(jdbc);
    }

    @Bean
    DingTalkRobotCredentialAuthority dingTalkRobotCredentialAuthority(DingTalkRobotCredentialSlots slots,
            NotificationRepository notifications, JdbcTemplate jdbc, CurrentCredentialUser users,
            NotificationCredentialExecutionAuthority executions, ObjectProvider<NotificationSecretCodec> secretCodec, Clock clock) {
        return new DingTalkRobotCredentialAuthority(slots, notifications, jdbc, users, executions,
                secretCodec.getIfAvailable(NotificationSecretCodec::unavailable), clock);
    }

    @Bean
    ManagedDingTalkRobotCredentials managedDingTalkRobotCredentials(DingTalkRobotCredentialSlots slots,
            DingTalkRobotCredentialAuthority authority, CredentialRepository records,
            CredentialBindingRepository bindings, CredentialBindingService writes, CredentialAccessService access,
            CurrentCredentialUser users, Clock clock, NotificationRepository notifications) {
        return new ManagedDingTalkRobotCredentials(slots, authority, records, bindings, writes, access, users, clock, notifications);
    }
}

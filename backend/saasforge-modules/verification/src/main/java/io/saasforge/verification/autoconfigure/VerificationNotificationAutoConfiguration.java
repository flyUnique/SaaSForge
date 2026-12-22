package io.saasforge.verification.autoconfigure;

import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.verification.adapter.notification.NotificationVerificationNotificationPort;
import io.saasforge.verification.port.VerificationNotificationPort;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(
        after = VerificationRuntimeAutoConfiguration.class,
        afterName = "io.saasforge.notification.autoconfigure.NotificationRuntimeAutoConfiguration"
)
public class VerificationNotificationAutoConfiguration {

    @Bean
    @ConditionalOnBean(NotificationApplicationService.class)
    @ConditionalOnMissingBean(VerificationNotificationPort.class)
    public VerificationNotificationPort verificationNotificationPort(
            NotificationApplicationService notificationApplicationService
    ) {
        return new NotificationVerificationNotificationPort(notificationApplicationService);
    }
}

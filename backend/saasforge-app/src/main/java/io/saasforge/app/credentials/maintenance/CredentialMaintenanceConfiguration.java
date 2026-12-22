package io.saasforge.app.credentials.maintenance;

import io.saasforge.notification.application.NotificationSecretCleanupService;
import io.saasforge.verification.application.VerificationSecretCleanupService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/** App composition keeps credential lifecycle maintenance separate from resource deletion policies. */
@Configuration(proxyBeanMethods = false)
public class CredentialMaintenanceConfiguration {
    @Bean
    public CredentialMaintenanceScheduledTaskHandler credentialMaintenanceScheduledTaskHandler() {
        return new CredentialMaintenanceScheduledTaskHandler();
    }

    @Bean
    public CredentialMaintenanceAsyncJobHandler credentialMaintenanceAsyncJobHandler(
            VerificationSecretCleanupService verification, NotificationSecretCleanupService notification, Clock clock) {
        return new CredentialMaintenanceAsyncJobHandler(verification, notification, clock);
    }
}

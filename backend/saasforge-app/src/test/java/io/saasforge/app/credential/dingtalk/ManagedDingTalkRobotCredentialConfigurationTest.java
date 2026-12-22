package io.saasforge.app.credential.dingtalk;

import io.saasforge.app.credential.notification.NotificationCredentialExecutionAuthority;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.app.credential.web.CredentialBindingReferenceReader;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.ScopedCredentialConsumerPort;
import io.saasforge.notification.port.DingTalkRobotCredentialPort;
import io.saasforge.notification.port.NotificationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class ManagedDingTalkRobotCredentialConfigurationTest {
    private final CredentialAdoptionReadiness readiness = mock(CredentialAdoptionReadiness.class);
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(ManagedDingTalkRobotCredentialConfiguration.class)
            .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
            .withBean(CredentialAdoptionReadiness.class, () -> readiness)
            .withBean(NotificationRepository.class, () -> mock(NotificationRepository.class))
            .withBean(CurrentCredentialUser.class, () -> mock(CurrentCredentialUser.class))
            .withBean(NotificationCredentialExecutionAuthority.class, () -> mock(NotificationCredentialExecutionAuthority.class))
            .withBean(CredentialRepository.class, () -> mock(CredentialRepository.class))
            .withBean(CredentialBindingRepository.class, () -> mock(CredentialBindingRepository.class))
            .withBean(CredentialBindingService.class, () -> mock(CredentialBindingService.class))
            .withBean(CredentialAccessService.class, () -> mock(CredentialAccessService.class))
            .withBean(Clock.class, Clock::systemUTC);

    @Test
    void registersOneOwnedConsumerForBothBindingAndReciprocalReferenceReads() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(DingTalkRobotCredentialPort.class)
                    .hasSingleBean(ScopedCredentialConsumerPort.class).hasSingleBean(CredentialBindingReferenceReader.class);
            assertThat(context.getBean(ScopedCredentialConsumerPort.class)).isSameAs(context.getBean(CredentialBindingReferenceReader.class));
            verify(readiness).requireReady(DingTalkRobotCredentialCutover.BATCH, DingTalkRobotCredentialCutover.STAGE, false);
        });
    }

    @Test
    void missingCutoverStopsAssemblyBeforeTheOwnerPortIsAvailable() {
        doThrow(new IllegalStateException("CREDENTIAL_ADOPTION_MISSING")).when(readiness)
                .requireReady(DingTalkRobotCredentialCutover.BATCH, DingTalkRobotCredentialCutover.STAGE, false);
        runner.run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasRootCauseMessage("CREDENTIAL_ADOPTION_MISSING");
        });
    }
}

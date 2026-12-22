package io.saasforge.app.context;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobRetryGuard;
import io.saasforge.externalautomation.adapter.asynctask.ExternalAccountVerifyJobHandler;
import io.saasforge.externalautomation.adapter.asynctask.ExternalCollectionJobHandler;
import io.saasforge.externalautomation.application.ExternalAuthChallengeService;
import io.saasforge.externalautomation.autoconfigure.ExternalAutomationRuntimeAutoConfiguration;
import io.saasforge.externalautomation.autoconfigure.ExternalAutomationTaskContractAutoConfiguration;
import io.saasforge.externalautomation.port.ExternalAuthChallengeRepository;
import io.saasforge.externalautomation.port.ExternalAutomationInvocationPort;
import io.saasforge.externalautomation.port.ExternalAutomationManualReviewQueue;
import io.saasforge.externalautomation.port.ExternalSiteAccountRepository;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExternalAutomationAppScopeContextSmokeTest {
    @Test
    void assemblesHandlersChallengeAndRejectsRetainedLegacyRetryBeforePersistence() {
        var repository = mock(AsyncJobRepository.class);
        byte[] transport = new byte[32];
        java.util.Arrays.fill(transport, (byte) 7);
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AsyncTaskRuntimeAutoConfiguration.class,
                        ExternalAutomationTaskContractAutoConfiguration.class,
                        ExternalAutomationRuntimeAutoConfiguration.class, io.saasforge.externalautomation.autoconfigure.ExternalAutomationInvocationHandlersAutoConfiguration.class))
                .withBean(AsyncJobRepository.class, () -> repository)
                .withBean(ExternalSiteAccountRepository.class, () -> mock(ExternalSiteAccountRepository.class))
                .withBean(ExternalAuthChallengeRepository.class, () -> mock(ExternalAuthChallengeRepository.class))
                .withBean(ExternalAutomationInvocationPort.class, () -> mock(ExternalAutomationInvocationPort.class))
                .withBean(ExternalAutomationManualReviewQueue.class, () -> mock(ExternalAutomationManualReviewQueue.class))
                .withBean(RedissonClient.class, () -> mock(RedissonClient.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(Clock.class, Clock::systemUTC)
                .withPropertyValues("saasforge.external-automation.enabled=true",
                        "saasforge.external-automation.encryption-key=" + Base64.getEncoder().encodeToString(new byte[32]),
                        "saasforge.external-automation.function-transport-encryption-key=" + Base64.getEncoder().encodeToString(transport),
                        "saasforge.external-automation.login-fingerprint-secret=synthetic-test-fingerprint")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ExternalAuthChallengeService.class);
                    assertThat(context).hasSingleBean(ExternalAccountVerifyJobHandler.class);
                    assertThat(context).hasSingleBean(ExternalCollectionJobHandler.class);
                    assertThat(context).hasSingleBean(AsyncJobRetryGuard.class);
                    var oldJob = AsyncJob.create(21L, 11L, 401L, ExternalAccountVerifyJobHandler.JOB_TYPE,
                            "external-site-account", "301", Map.of("externalSiteAccountId", "301", "credentialVersion", 1),
                            3, Instant.now());
                    oldJob.markRunning(Instant.now());
                    new io.saasforge.asynctask.core.AsyncJobResultTransitionService(Clock.systemUTC(),
                            java.time.Duration.ofMinutes(1), new io.saasforge.asynctask.core.AsyncHookDispatcher(java.util.List.of()))
                            .apply(oldJob, io.saasforge.asynctask.core.AsyncJobResult.permanentFailure("historical-failure"));
                    when(repository.findById(21L, 11L, 401L)).thenReturn(Optional.of(oldJob));
                    assertThatThrownBy(() -> context.getBean(AsyncJobControlService.class).retry(21L, 11L, 401L))
                            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("acceptanceVersion");
                    verify(repository, never()).updateIfVersionMatches(any(), anyLong());
                });
    }
}

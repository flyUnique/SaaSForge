package io.saasforge.asynctask.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobExecutionResources;
import io.saasforge.asynctask.core.AsyncJobMetrics;
import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobWaitingCallbackPreparationRegistry;
import io.saasforge.asynctask.core.RepositoryAsyncJobCancellationProbe;
import io.saasforge.asynctask.core.AsyncJobScheduler;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.adapter.transaction.TransactionalAsyncJobCancellationService;
import io.saasforge.asynctask.adapter.transaction.TransactionalAsyncJobWaitingCallbackPreparationService;
import io.saasforge.asynctask.core.ResumableStepExecutor;
import io.saasforge.asynctask.port.AsyncJobCancellationProbe;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.asynctask.port.AsyncJobHook;
import io.saasforge.asynctask.port.AsyncJobExecutionLane;
import io.saasforge.asynctask.port.AsyncJobExecutionStartContributor;
import io.saasforge.asynctask.adapter.trigger.AsyncJobExecutionRouter;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.asynctask.port.AsyncJobWaitingCallbackPreparationCoordinator;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenService;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenClassifier;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AsyncTaskRuntimeAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    AsyncTaskRuntimeAutoConfiguration.class
            ))
            .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
            .withBean(PlatformTransactionManager.class, TestTransactionManager::new);

    @Test
    void writebackTokenPropertiesHaveSafeNonSecretDefaults() {
        AsyncTaskProperties.WritebackToken properties = new AsyncTaskProperties().writebackToken();

        assertThat(properties.activeKeyId()).isEmpty();
        assertThat(properties.keys()).isEmpty();
        assertThat(properties.ttl()).isEqualTo(Duration.ofHours(2));
        assertThat(properties.clockSkew()).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void writebackTokenDurationsRequireWholeSecondsAndAtLeastOneSecondTtl() {
        AsyncTaskProperties.WritebackToken properties = new AsyncTaskProperties.WritebackToken();

        assertThatThrownBy(() -> properties.setTtl(Duration.ofMillis(500)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> properties.setClockSkew(Duration.ofMillis(500)))
                .isInstanceOf(IllegalArgumentException.class);

        properties.setTtl(Duration.ofSeconds(1));
        properties.setClockSkew(Duration.ZERO);
        assertThat(properties.ttl()).isEqualTo(Duration.ofSeconds(1));
        assertThat(properties.clockSkew()).isZero();
    }

    @Test
    void registersAsyncTaskRuntimeBeansWhenRepositoryExists() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(AsyncJobService.class);
            assertThat(context).hasSingleBean(io.saasforge.asynctask.port.AsyncJobLocalExecutionUseCase.class);
            assertThat(context).hasSingleBean(AsyncJobWorker.class);
            assertThat(context).hasSingleBean(AsyncJobProgressService.class);
            assertThat(context).hasSingleBean(AsyncJobControlService.class);
            assertThat(context).hasSingleBean(AsyncJobScheduler.class);
            assertThat(context).hasSingleBean(ResumableStepExecutor.class);
            assertThat(context).hasSingleBean(AsyncJobWaitingCallbackPreparationRegistry.class);
            assertThat(context).hasSingleBean(AsyncJobWaitingCallbackPreparationCoordinator.class);
            assertThat(context).getBean(AsyncJobWaitingCallbackPreparationCoordinator.class)
                    .isInstanceOf(TransactionalAsyncJobWaitingCallbackPreparationService.class);
            assertThat(context).hasSingleBean(TransactionalAsyncJobCancellationService.class);
            assertThat(context).hasSingleBean(AsyncJobCancellationProbe.class);
            assertThat(context).getBean(AsyncJobCancellationProbe.class)
                    .isInstanceOf(RepositoryAsyncJobCancellationProbe.class);
            assertThat(context).hasBean("asyncJobTrigger");
            assertThat(context.getBean("asyncJobTrigger")).isInstanceOf(AsyncJobTrigger.class);
        });
    }

    @Test
    void wiresReconciliationContributorsIntoScheduler() {
        var called = new java.util.concurrent.atomic.AtomicInteger();
        contextRunner.withBean(io.saasforge.asynctask.port.AsyncJobReconciliationContributor.class, () -> called::addAndGet)
                .run(context -> {
                    context.getBean(AsyncJobScheduler.class).runDueJobsWithSummary(1);
                    assertThat(called).hasValue(1);
                });
    }

    @Test
    void wiresWorkerStartContributorInsideTheClaimedAttemptResourceScope() {
        var acquired = new AtomicBoolean();
        var released = new AtomicBoolean();
        var handler = mock(AsyncJobHandler.class);
        var job = AsyncJob.create(7L, 9L, 9001L, "test.start-contributor", "test", "1", Map.of(),
                3, Instant.parse("2026-09-20T00:00:00Z"));
        job.markRunning(job.createdAt());
        contextRunner.withBean(AsyncJobHandler.class, () -> handler)
                .withBean(AsyncJobExecutionStartContributor.class, () -> claimed -> {
                    acquired.set(AsyncJobExecutionResources.retainAppResource(7L, 9L, 9001L, 1,
                            "test.execution", () -> () -> released.set(true)));
                    return false;
                })
                .run(context -> {
                    when(context.getBean(AsyncJobRepository.class).claimById(anyLong(), any())).thenReturn(Optional.of(job));
                    assertThat(context.getBean(AsyncJobWorker.class).runById(job.jobId())).isFalse();
                    assertThat(acquired).isTrue();
                    assertThat(released).isTrue();
                    org.mockito.Mockito.verifyNoInteractions(handler);
                });
    }

    @Test
    void discoversExecutionLanesRegisteredAlongsideTheRuntime() {
        AsyncJobExecutionLane lane = new AsyncJobExecutionLane() {
            @Override
            public boolean supports(AsyncJob job) {
                return job.jobType().equals("file-parsing.pipeline");
            }

            @Override
            public boolean tryExecute(AsyncJob job, Runnable command) {
                return true;
            }
        };
        contextRunner.withBean(AsyncJobExecutionLane.class, () -> lane)
                .run(context -> {
                    AsyncJob job = AsyncJob.create(1L, 1L, 9001L, "file-parsing.pipeline", "file-parse", "1", Map.of(), 3, Instant.parse("2026-09-20T00:00:00Z"));

                    assertThat(context).hasSingleBean(AsyncJobExecutionRouter.class);
                    assertThat(context.getBean(AsyncJobExecutionRouter.class).supportsSpecializedExecution(job)).isTrue();
                });
    }

    @Test
    void registersAsyncJobMetricsWhenMeterRegistryExists() {
        contextRunner
                .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
                .run(context -> assertThat(context).hasSingleBean(AsyncJobMetrics.class));
    }

    @Test
    void asyncRuntimeStartsWithoutMeterRegistry() {
        contextRunner.run(context -> {
            assertThat(context).doesNotHaveBean(AsyncJobMetrics.class);
            assertThat(context).hasSingleBean(AsyncJobService.class);
            assertThat(context).hasSingleBean(AsyncJobWorker.class);
        });
    }

    @Test
    void runtimeStartsWhenHandlerDependsOnAsyncJobService() {
        contextRunner
                .withUserConfiguration(ServiceDependentHandlerConfiguration.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(AsyncJobService.class);
                    assertThat(context).hasSingleBean(AsyncJobWorker.class);
                    assertThat(context).hasSingleBean(AsyncJobHandler.class);
                });
    }

    @Test
    void runtimeStartsWhenHookDependsOnAsyncJobControlService() {
        contextRunner
                .withUserConfiguration(ControlDependentHookConfiguration.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(AsyncJobControlService.class);
                    assertThat(context.getBeansOfType(AsyncJobHook.class))
                            .containsKeys("controlDependentHook", "asyncJobThreadRescheduleHook").hasSize(2);
                });
    }

    @Test
    void runtimeUsesFallbacksWhenTransactionManagerIsUnavailable() {
        Long tenantId = 7L;
        Long jobId = 9001L;
        AsyncJob job = AsyncJob.create(tenantId, 1L, jobId, "test.fallback-cancellation", "test", "fallback-1", Map.of(), 2, Instant.parse("2026-08-24T00:00:00Z"));
        AsyncJobRepository repository = mock(AsyncJobRepository.class);
        when(repository.findById(tenantId, 1L, jobId)).thenReturn(Optional.of(job));
        when(repository.updateIfVersionMatches(any(AsyncJob.class), anyLong())).thenReturn(true);

        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AsyncTaskRuntimeAutoConfiguration.class))
                .withBean(AsyncJobRepository.class, () -> repository)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(AsyncJobWorker.class);
                    assertThat(context).doesNotHaveBean(AsyncJobWaitingCallbackPreparationCoordinator.class);
                    assertThat(context).doesNotHaveBean(TransactionalAsyncJobCancellationService.class);

                    AsyncJob cancelled = context.getBean(AsyncJobControlService.class).cancel(tenantId, 1L, jobId);

                    assertThat(cancelled.status()).isEqualTo(AsyncJobStatus.CANCELLED);
                });
    }

    @Test
    void doesNotRegisterWritebackTokenServiceWithoutAnActiveMatchingKey() {
        contextRunner
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .run(context -> {
                    assertThat(context).doesNotHaveBean(AsyncJobWritebackTokenService.class);
                    assertThat(context).hasSingleBean(AsyncJobWritebackTokenClassifier.class);
                });

        contextRunner
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withPropertyValues(
                        "saasforge.async-task.writeback-token.active-key-id=wb-v2",
                        "saasforge.async-task.writeback-token.keys[wb-v1]=" + key(
                                "abcdef0123456789abcdef0123456789"
                        )
                )
                .run(context -> assertThat(context).doesNotHaveBean(AsyncJobWritebackTokenService.class));
    }

    @Test
    void registersWritebackTokenServiceOnlyWithAnActiveMatchingKey() {
        contextRunner
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withPropertyValues(
                        "saasforge.async-task.writeback-token.active-key-id=wb-v2",
                        "saasforge.async-task.writeback-token.keys[wb-v1]=" + key(
                                "abcdef0123456789abcdef0123456789"
                        ),
                        "saasforge.async-task.writeback-token.keys[wb-v2]=" + key(
                                "0123456789abcdef0123456789abcdef"
                        ),
                        "saasforge.async-task.writeback-token.ttl=20m",
                        "saasforge.async-task.writeback-token.clock-skew=15s"
                )
                .run(context -> {
                    assertThat(context).hasSingleBean(AsyncJobWritebackTokenService.class);
                    AsyncTaskProperties.WritebackToken properties = context
                            .getBean(AsyncTaskProperties.class)
                            .writebackToken();
                    assertThat(properties.activeKeyId()).isEqualTo("wb-v2");
                    assertThat(properties.keys()).containsKeys("wb-v1", "wb-v2");
                    assertThat(properties.ttl()).isEqualTo(Duration.ofMinutes(20));
                    assertThat(properties.clockSkew()).isEqualTo(Duration.ofSeconds(15));
                });
    }

    @Test
    void matchingButInvalidEncodedKeyFailsContextStartupWithoutLeakingTheKey() {
        String invalidKey = "invalid-key-material!";

        contextRunner
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withPropertyValues(
                        "saasforge.async-task.writeback-token.active-key-id=wb-v2",
                        "saasforge.async-task.writeback-token.keys[wb-v2]=" + invalidKey
                )
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasRootCauseInstanceOf(IllegalArgumentException.class)
                            .hasMessageNotContaining(invalidKey);
                });
    }

    private static String key(String rawKey) {
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(rawKey.getBytes(StandardCharsets.US_ASCII));
    }

    @Configuration(proxyBeanMethods = false)
    static class ServiceDependentHandlerConfiguration {

        @Bean
        AsyncJobHandler serviceDependentHandler(AsyncJobService asyncJobService) {
            return new AsyncJobHandler() {
                @Override
                public String jobType() {
                    return "test.service-dependent";
                }

                @Override
                public AsyncJobResult handle(AsyncJob job) {
                    return AsyncJobResult.success(Map.of());
                }
            };
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class ControlDependentHookConfiguration {

        @Bean
        AsyncJobHook controlDependentHook(AsyncJobControlService controlService) {
            return new AsyncJobHook() {
            };
        }
    }

    private static final class TestTransactionManager
            extends org.springframework.transaction.support.AbstractPlatformTransactionManager {

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(
                Object transaction,
                org.springframework.transaction.TransactionDefinition definition
        ) {
        }

        @Override
        protected void doCommit(org.springframework.transaction.support.DefaultTransactionStatus status) {
        }

        @Override
        protected void doRollback(org.springframework.transaction.support.DefaultTransactionStatus status) {
        }
    }
}

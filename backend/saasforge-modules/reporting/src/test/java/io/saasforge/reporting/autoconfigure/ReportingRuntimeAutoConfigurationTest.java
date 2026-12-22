package io.saasforge.reporting.autoconfigure;

import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.autoconfigure.FileRuntimeAutoConfiguration;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.reporting.adapter.async.ReportExecutionAsyncJobHandler;
import io.saasforge.reporting.adapter.async.ReportExecutionAsyncJobHook;
import io.saasforge.reporting.adapter.file.FileModuleReportFileAdapter;
import io.saasforge.reporting.adapter.file.ReportInternalArtifactBindingPolicy;
import io.saasforge.reporting.adapter.metrics.MicrometerReportingMetrics;
import io.saasforge.reporting.adapter.persistence.FileBackedReportSnapshotStore;
import io.saasforge.reporting.adapter.retention.ReportRuntimeRetentionContributor;
import io.saasforge.reporting.adapter.scheduledtask.ReportScheduledTaskHandler;
import io.saasforge.reporting.adapter.scheduledtask.ScheduledTaskReportScheduleAdapter;
import io.saasforge.reporting.adapter.sharelink.ShareLinkReportShareLinkAdapter;
import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.compilation.ReportDigestService;
import io.saasforge.reporting.application.execution.ReportExecutionApplicationService;
import io.saasforge.reporting.application.execution.ReportExecutionWorkerService;
import io.saasforge.reporting.application.execution.ReportPlanExecutor;
import io.saasforge.reporting.application.share.ReportSnapshotShareApplicationService;
import io.saasforge.reporting.application.port.ReportBiReadPort;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportExecutionRepository;
import io.saasforge.reporting.application.port.ReportFilePort;
import io.saasforge.reporting.application.port.ReportParameterProtector;
import io.saasforge.reporting.application.port.ReportPlanCache;
import io.saasforge.reporting.application.port.ReportSchedulePort;
import io.saasforge.reporting.application.port.ReportScheduleRepository;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.application.port.ReportShareLinkPort;
import io.saasforge.reporting.application.port.ReportSnapshotStore;
import io.saasforge.reporting.application.port.ReportVersionDependencyRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.application.port.ReportingMetrics;
import io.saasforge.reporting.application.quota.ReportRuntimeQuotaPolicy;
import io.saasforge.reporting.application.schedule.ReportScheduleApplicationService;
import io.saasforge.reporting.application.schedule.ReportScheduledExecutionService;
import io.saasforge.reporting.domain.execution.ReportExecutionStatus;
import io.saasforge.reporting.domain.execution.ReportTriggerType;
import io.saasforge.reporting.domain.formula.ReportFunctionRegistry;
import io.saasforge.sharelink.application.ResourceShareLinkApplicationService;
import io.saasforge.scheduledtask.autoconfigure.ScheduledTaskRuntimeAutoConfiguration;
import io.saasforge.scheduledtask.core.service.ScheduledTaskDefinitionService;
import io.saasforge.scheduledtask.core.service.ScheduledTaskScheduleService;
import io.saasforge.scheduledtask.core.service.ScheduledTaskTriggerOrchestrator;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import io.saasforge.scheduledtask.port.ScheduledTaskDefinitionRepository;
import io.saasforge.scheduledtask.port.ScheduledTaskScheduleRepository;
import io.saasforge.scheduledtask.port.ScheduledTaskTriggerRecordRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class ReportingRuntimeAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
                .withBean(io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity.class,
                        () -> new io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity("report-test-node"))
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
            .withConfiguration(AutoConfigurations.of(

                   ReportingOperationsAutoConfiguration.class,
                    ReportingFileBindingAutoConfiguration.class,
                    ReportingRuntimeAutoConfiguration.class, io.saasforge.reporting.autoconfigure.ReportingSnapshotSharingAutoConfiguration.class,
                    ReportingFileAutoConfiguration.class))
            ;

    private final ApplicationContextRunner scheduleRunner = new ApplicationContextRunner()
                .withBean(io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity.class,
                        () -> new io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity("report-test-node"))
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
            .withConfiguration(AutoConfigurations.of(

                   ReportingOperationsAutoConfiguration.class,
                    ReportingRuntimeAutoConfiguration.class, io.saasforge.reporting.autoconfigure.ReportingSnapshotSharingAutoConfiguration.class,
                    ScheduledTaskRuntimeAutoConfiguration.class,
                    ReportingScheduleAutoConfiguration.class))
            ;

    @Test
    void missingAppResolverKeepsTheRuntimeAndReloadAdapterAbsent() {
        required(new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ReportingRuntimeAutoConfiguration.class, io.saasforge.reporting.autoconfigure.ReportingSnapshotSharingAutoConfiguration.class))
                .withBean(ReportSnapshotStore.class, () -> mock(ReportSnapshotStore.class))
                , true)
                .run(context -> assertThat(context).hasNotFailed()
                        .doesNotHaveBean(io.saasforge.reporting.adapter.iam.IamReportExecutionContextAdapter.class)
                        .doesNotHaveBean(ReportExecutionWorkerService.class)
                        .doesNotHaveBean(ReportExecutionAsyncJobHandler.class));
    }

    @Test
    void missingRendererCatalogKeepsWorkerAndHandlerAbsent() {
        requiredWithoutRenderer(runner, true).run(context -> assertThat(context).hasNotFailed()
                .doesNotHaveBean(ReportExecutionWorkerService.class)
                .doesNotHaveBean(ReportExecutionAsyncJobHandler.class));
    }

    @Test
    void missingIamKeepsTheRuntimeHandlerAndHookAbsent() {
        required(runner, false).run(context -> assertThat(context)
                .doesNotHaveBean(ReportExecutionAsyncJobHandler.class)
                .doesNotHaveBean(ReportExecutionAsyncJobHook.class));
    }

    @Test
    void missingAsyncTaskKeepsTheRuntimeHandlerAndHookAbsent() {
        runner
                .withBean(IamAuthenticationService.class, () -> mock(IamAuthenticationService.class))
                .run(context -> assertThat(context)
                        .doesNotHaveBean(ReportExecutionAsyncJobHandler.class)
                        .doesNotHaveBean(ReportExecutionAsyncJobHook.class));
    }

    @Test
    void completeRuntimeRegistersServicesHandlerAndHookWithoutAConditionalCycle() {
        required(runner, true).run(context -> {
            assertThat(context).hasSingleBean(ReportExecutionApplicationService.class)
                    .hasSingleBean(ReportExecutionAsyncJobHandler.class)
                    .hasSingleBean(ReportExecutionAsyncJobHook.class)
                    .hasSingleBean(ReportParameterProtector.class);
            assertThat(ReflectionTestUtils.getField(context.getBean(ReportExecutionWorkerService.class), "renderers"))
                    .isSameAs(context.getBean(io.saasforge.reporting.application.renderer.ReportRendererCatalog.class));
        });
    }

    @Test
    void fileModuleRegistersReportingOwnedFileBackedSnapshotStorage() {
        required(runner, true)
                .withBean(FileApplicationService.class, () -> mock(FileApplicationService.class))
                .run(context -> assertThat(context)
                        .hasSingleBean(FileModuleReportFileAdapter.class)
                        .hasSingleBean(ReportFilePort.class)
                        .hasSingleBean(ReportInternalArtifactBindingPolicy.class)
                        .hasSingleBean(FileBackedReportSnapshotStore.class));
    }

    @Test
    void combinedFileRuntimeRegistersTheFileBackedSnapshotStore() {
        required(runner, true)
                .withBean(FileRepository.class, () -> mock(FileRepository.class))
                .withBean(ObjectStoragePort.class, () -> mock(ObjectStoragePort.class))
                .withConfiguration(AutoConfigurations.of(FileRuntimeAutoConfiguration.class))
                .run(context -> assertThat(context)
                        .hasSingleBean(FileApplicationService.class)
                        .hasSingleBean(FileModuleReportFileAdapter.class)
                        .hasSingleBean(FileBackedReportSnapshotStore.class));
    }

    @Test
    void customParameterProtectorOverridesTheRejectingDefault() {
        ReportParameterProtector custom = mock(ReportParameterProtector.class);
        required(runner, true)
                .withBean(ReportParameterProtector.class, () -> custom)
                .run(context -> assertThat(context.getBean(ReportParameterProtector.class)).isSameAs(custom));
    }

    @Test
    void optionalOperationsInfrastructureRegistersConcreteAdapters() {
        EventPublisher publisher = mock(EventPublisher.class);
        SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
        requiredWithoutAudit(runner, true)

                .withBean(EventPublisher.class, () -> publisher)
                .withBean(MeterRegistry.class, () -> meterRegistry)
                .run(context -> {
                    assertThat(context)
                            .hasSingleBean(MicrometerReportingMetrics.class)
                            .hasSingleBean(ReportingMetrics.class)
                            .hasSingleBean(ReportRuntimeRetentionContributor.class);

                    ReportingMetrics workerMetrics = (ReportingMetrics) ReflectionTestUtils.getField(
                            context.getBean(ReportExecutionWorkerService.class), "metrics");
                    assertThat(workerMetrics).isNotNull();
                    workerMetrics.execution(ReportExecutionStatus.SUCCEEDED, ReportTriggerType.API);
                    workerMetrics.stageDuration(ReportingMetrics.Stage.SNAPSHOT_WRITE, java.time.Duration.ofMillis(5));
                    workerMetrics.resources(ReportingMetrics.Resource.SNAPSHOT_FILES, 2);
                    assertThat(meterRegistry.get("saasforge.reporting.execution")
                            .tags("status", "SUCCEEDED", "trigger_type", "API")
                            .counter().count()).isEqualTo(1);
                    assertThat(meterRegistry.get("saasforge.reporting.stage.duration")
                            .tag("stage", "SNAPSHOT_WRITE").timer().count()).isEqualTo(1);
                    assertThat(meterRegistry.get("saasforge.reporting.resources")
                            .tag("resource", "SNAPSHOT_FILES").summary().totalAmount()).isEqualTo(2);
                });
    }

    @Test
    void metricsAreAvailableByDefaultWhenRegistryExists() {
        SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();

        runner
                .withBean(MeterRegistry.class, () -> meterRegistry)
                .run(context -> assertThat(context)
                        .hasSingleBean(MicrometerReportingMetrics.class)
                        .hasSingleBean(ReportingMetrics.class)
                        .doesNotHaveBean(ReportExecutionWorkerService.class));
    }

    @Test
    void metricsOnlyContextRegistersMetricsAdapterWhenExplicitlyEnabled() {
        SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();

        runner

                .withBean(MeterRegistry.class, () -> meterRegistry)
                .run(context -> {
                    assertThat(context)
                            .hasSingleBean(MicrometerReportingMetrics.class)
                            .hasSingleBean(ReportingMetrics.class)
                            .doesNotHaveBean(ReportExecutionWorkerService.class);

                    context.getBean(ReportingMetrics.class)
                            .execution(ReportExecutionStatus.SUCCEEDED, ReportTriggerType.API);
                    assertThat(meterRegistry.get("saasforge.reporting.execution")
                            .tags("status", "SUCCEEDED", "trigger_type", "API")
                            .counter().count()).isEqualTo(1);
                });
    }

    @Test
    void retentionOnlyContextRegistersContributorWithRepositoryAndTransactionDirectDependencies() {
        runner
                .withBean(ReportExecutionRepository.class, () -> mock(ReportExecutionRepository.class))
                .withBean(ReportResultSnapshotRepository.class, () -> mock(ReportResultSnapshotRepository.class))
                .withBean(TransactionOperations.class, () -> mock(TransactionOperations.class))
                .run(context -> assertThat(context)
                        .hasSingleBean(ReportRuntimeRetentionContributor.class)
                        .doesNotHaveBean(ReportExecutionAsyncJobHook.class));
    }

    @Test
    void shareLinkDependenciesRegisterSnapshotShareServiceWithoutConditionalCycle() {
        required(runner, true)
                .withBean(ResourceShareLinkApplicationService.class,
                        () -> mock(ResourceShareLinkApplicationService.class))
                .withBean(ReportSnapshotStore.class, () -> mock(ReportSnapshotStore.class))
                .run(context -> assertThat(context)
                        .hasSingleBean(ShareLinkReportShareLinkAdapter.class)
                        .hasSingleBean(ReportShareLinkPort.class)
                        .hasSingleBean(ReportSnapshotShareApplicationService.class));
    }

    @Test
    void missingShareLinkServiceKeepsSnapshotSharingBeansAbsent() {
        required(runner, true)
                .withBean(ReportSnapshotStore.class, () -> mock(ReportSnapshotStore.class))
                .run(context -> assertThat(context)
                        .doesNotHaveBean(ShareLinkReportShareLinkAdapter.class)
                        .doesNotHaveBean(ReportShareLinkPort.class)
                        .doesNotHaveBean(ReportSnapshotShareApplicationService.class));
    }

    @Test
    void scheduledTaskDependenciesRegisterScheduleServicesWithoutConditionalCycle() {
        required(scheduleRunner, true)
                .withBean(ReportSnapshotStore.class, () -> mock(ReportSnapshotStore.class))
                .withBean(ReportScheduleRepository.class, () -> mock(ReportScheduleRepository.class))
                .withBean(ScheduledTaskDefinitionRepository.class,
                        () -> mock(ScheduledTaskDefinitionRepository.class))
                .withBean(ScheduledTaskScheduleRepository.class,
                        () -> mock(ScheduledTaskScheduleRepository.class))
                .withBean(ScheduledTaskTriggerRecordRepository.class,
                        () -> mock(ScheduledTaskTriggerRecordRepository.class))
                .withBean(HttpEndpointProfileRepository.class,
                        () -> mock(HttpEndpointProfileRepository.class))
                .run(context -> assertThat(context)
                        .hasSingleBean(ReportScheduledExecutionService.class)
                        .hasSingleBean(ReportScheduledTaskHandler.class)
                        .hasSingleBean(ScheduledTaskDefinitionService.class)
                        .hasSingleBean(ScheduledTaskScheduleService.class)
                        .hasSingleBean(ScheduledTaskTriggerOrchestrator.class)
                        .hasSingleBean(ScheduledTaskReportScheduleAdapter.class)
                        .hasSingleBean(ReportSchedulePort.class)
                        .hasSingleBean(ReportScheduleApplicationService.class));
    }

    @Test
    void customOperationsPortsPreventDefaultAdapterRegistration() {
        ReportingMetrics metrics = mock(ReportingMetrics.class);
        requiredWithoutAudit(runner, true)
                .withBean(EventPublisher.class, () -> mock(EventPublisher.class))
                .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
                .withBean(ReportingMetrics.class, () -> metrics)
                .run(context -> {
                    assertThat(context.getBean(ReportingMetrics.class)).isSameAs(metrics);
                    assertThat(context)
                            .doesNotHaveBean(MicrometerReportingMetrics.class);
                });
    }

    private static ApplicationContextRunner required(ApplicationContextRunner source, boolean withIam) {
        return requiredWithoutAudit(source, withIam);
    }

    private static ApplicationContextRunner requiredWithoutAudit(ApplicationContextRunner source, boolean withIam) {
        return requiredWithoutRenderer(source, withIam)
                .withBean(io.saasforge.reporting.application.renderer.ReportRendererCatalog.class,
                        () -> new io.saasforge.reporting.application.renderer.ReportRendererCatalog(
                                List.of(new io.saasforge.reporting.application.renderer.BuiltInReportRendererContributor())));
    }

    private static ApplicationContextRunner requiredWithoutRenderer(ApplicationContextRunner source, boolean withIam) {
        ApplicationContextRunner configured = source
                .withBean(AsyncJobService.class, () -> mock(AsyncJobService.class))
                .withBean(AsyncJobControlService.class, () -> mock(AsyncJobControlService.class))
                .withBean(ReportExecutionRepository.class, () -> mock(ReportExecutionRepository.class))
                .withBean(ReportResultSnapshotRepository.class, () -> mock(ReportResultSnapshotRepository.class))
                .withBean(ReportDefinitionRepository.class, () -> mock(ReportDefinitionRepository.class))
                .withBean(ReportVersionRepository.class, () -> mock(ReportVersionRepository.class))
                .withBean(ReportVersionDependencyRepository.class,
                        () -> mock(ReportVersionDependencyRepository.class))
                .withBean(io.saasforge.reporting.application.port.ReportNativePublicationRepository.class,
                        () -> mock(io.saasforge.reporting.application.port.ReportNativePublicationRepository.class))
                .withBean(ReportBiReadPort.class, () -> mock(ReportBiReadPort.class))
                .withBean(TransactionOperations.class, () -> mock(TransactionOperations.class))
                .withBean(ReportAccessPolicy.class, ReportAccessPolicy::new)
                .withBean(ReportCanonicalJson.class, ReportCanonicalJson::new)
                .withBean(ReportDigestService.class, ReportDigestService::new)
                .withBean(ReportPlanCache.class, () -> mock(ReportPlanCache.class))
                .withBean(ReportPlanExecutor.class, () -> mock(ReportPlanExecutor.class))
                .withBean(ReportFunctionRegistry.class, () -> new ReportFunctionRegistry(List.of()))
                .withBean(ReportRuntimeQuotaPolicy.class, () -> mock(ReportRuntimeQuotaPolicy.class))
                .withBean(Clock.class, Clock::systemUTC)
                .withBean("reportingIdSupplier", Supplier.class, () -> (Supplier<Long>) () -> 900L);
        return withIam
                ? configured.withBean(IamAuthenticationService.class,
                        () -> mock(IamAuthenticationService.class))
                : configured;
    }
}

package io.saasforge.app.context;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.contract.adapter.retention.ContractTemplatePreviewFileRetentionContributor;
import io.saasforge.file.adapter.retention.InternalFileUploadRetentionContributor;
import io.saasforge.retention.adapter.asynctask.DataRetentionAsyncJobHandler;
import io.saasforge.retention.adapter.asynctask.DataRetentionScheduledTaskHandler;
import io.saasforge.retention.application.RetentionCleanupCoordinator;
import io.saasforge.retention.port.RetentionCleanupContributor;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleStatus;
import io.saasforge.scheduledtask.port.ScheduledTaskScheduleRepository;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerStatus;
import io.saasforge.scheduledtask.core.service.ScheduledTaskRequester;
import io.saasforge.scheduledtask.core.service.ScheduledTaskScheduleService;
import io.saasforge.scheduledtask.core.service.ScheduledTaskTriggerOrchestrator;
import io.saasforge.scheduledtask.core.service.TriggerScheduledTaskCommand;
import io.saasforge.scheduledtask.core.service.UpdateScheduledTaskScheduleCommand;
import io.saasforge.scheduledtask.port.ScheduledTaskTriggerRecordRepository;
import io.saasforge.security.ExecutionScope;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Map;
import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        classes = SaaSForgeApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "saasforge.scheduled-task.bootstrap-enabled=true"
)
@Testcontainers(disabledWithoutDocker = true)
@org.springframework.test.annotation.DirtiesContext(
        classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS
)
class DataRetentionApplicationContextSmokeTest {

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private ApplicationContext context;

    @Autowired
    private List<RetentionCleanupContributor> contributors;

    @Autowired
    private ScheduledTaskScheduleRepository schedules;

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @org.junit.jupiter.api.AfterAll
    static void closeApplicationBeforeDatabase(
            @Autowired org.springframework.context.ConfigurableApplicationContext context
    ) {
        assertThat(POSTGRES.isRunning()).isTrue();
        var pool = context.getBean(com.zaxxer.hikari.HikariDataSource.class);
        new org.springframework.test.context.TestContextManager(DataRetentionApplicationContextSmokeTest.class)
                .getTestContext()
                .markApplicationContextDirty(org.springframework.test.annotation.DirtiesContext.HierarchyMode.EXHAUSTIVE);
        assertThat(context.isActive()).isFalse();
        assertThat(pool.isClosed()).isTrue();
    }

    @Test
    void registersCompleteRetentionRuntimeAndDefaultShanghaiSchedule() {
        assertThat(context.getBeansOfType(RetentionCleanupCoordinator.class)).hasSize(1);
        assertThat(context.getBeansOfType(ContractTemplatePreviewFileRetentionContributor.class)).hasSize(1);
        assertThat(context.getBeansOfType(InternalFileUploadRetentionContributor.class)).hasSize(1);
        assertThat(context.getBeansOfType(io.saasforge.fileparsing.adapter.toolflow.retention.FileParseFlowRetentionContributor.class)).hasSize(1);
        assertThat(context.getBeansOfType(io.saasforge.file.adapter.retention.FileObjectDeletionRetentionContributor.class)).hasSize(1);
        assertThat(context.getBean(io.saasforge.retention.port.RetentionPhysicalCleanupGuard.class))
                .isInstanceOf(io.saasforge.retention.application.TransactionalRetentionPhysicalCleanupGuard.class);
        assertThat(context.getBeansOfType(DataRetentionAsyncJobHandler.class)).hasSize(1);
        assertThat(context.getBeansOfType(DataRetentionScheduledTaskHandler.class)).hasSize(1);
        assertThat(context.getBean(io.saasforge.retention.application.RetentionTargetCatalog.class).listTargets())
                .extracting(io.saasforge.retention.core.RetentionTargetView::targetCode)
                .containsExactlyInAnyOrder(
                        "auth-refresh-token", "auth-refresh-session", "credential-secret-material",
                        "credential-app-secret-material", "credential-platform-secret-material",
                        "esignbao-provider-receipt",
                        "async-job", "async-job-platform", "scheduled-task-trigger",
                        "messaging-outbox", "messaging-outbox-platform", "messaging-consume", "messaging-consume-platform",
                        "audit-log", "audit-log-platform", "notification",
                        "file-internal-upload", "contract-template-preview-file", "bi-dashboard-export",
                        "report-runtime", "file-parse-request", "file-parse-flow", "data-exchange-job", "sandbox-instance",
                        "file-parse-debug-staging", "file-parse-debug-run", "file-parse-debug-expected",
                        "file-parse-tool-debug-run", "file-parse-tool-debug-staging");
        assertThat(context.getBean(io.saasforge.retention.application.RetentionTargetCatalog.class).listTargets())
                .filteredOn(target -> target.targetCode().startsWith("credential-"))
                .hasSize(3).allSatisfy(target -> {
                    assertThat(target.holdsSupported()).isFalse();
                    assertThat(target.resourceScope().name()).isEqualTo(target.targetCode().equals("credential-secret-material")
                            ? "APP" : "PLATFORM");
                });
        var policies = context.getBean(io.saasforge.retention.application.RetentionPolicyRegistry.class);
        assertThat(policies.targets()).hasSize(29);
        assertThat(policies.policies()).hasSize(43);
        System.out.println("retentionCatalogEvidence=" + policies.targets());
        assertThat(policies.selected(java.util.Set.of("file-internal-upload")))
                .extracting(RetentionCleanupContributor::targetCode)
                .containsExactly("file-internal-upload", "file-object-deletion");
        assertThat(contributors).allSatisfy(contributor -> assertThat(contributor.policy().action())
                .isEqualTo(io.saasforge.retention.core.RetentionAction.DELETE));
        assertThat(context.getBeansOfType(io.saasforge.contract.adapter.retention.ContractInstallationPreviewRetentionGuard.class))
                .hasSize(1);

        assertThat(schedules.findByCode(1L, DataRetentionScheduledTaskHandler.TASK_CODE))
                .hasValueSatisfying(schedule -> {
                    var definitions = context.getBean(io.saasforge.scheduledtask.port.ScheduledTaskDefinitionRepository.class);
                    assertThat(definitions.findGlobalById(schedule.definitionId())).isPresent();
                    assertThat(schedule.sourceAppId()).isNull();
                    assertThat(schedule.executionScope()).isEqualTo(io.saasforge.security.ExecutionScope.PLATFORM);
                    assertThat(schedule.cronExpression()).isEqualTo("0 40 3 * * *");
                    assertThat(schedule.timezone()).isEqualTo("Asia/Shanghai");
                    assertThat(schedule.executionMode()).isEqualTo(ScheduledTaskExecutionMode.ASYNC_JOB);
                    assertThat(schedule.status()).isEqualTo(ScheduledTaskScheduleStatus.ENABLED);
                });
    }

    @Test
    void platformPlanRunsThroughPersistentAsyncWorkerAndCompletesItsTriggerWithoutApp() {
        var jdbc = context.getBean(org.springframework.jdbc.core.JdbcTemplate.class);
        var auditBefore = jdbc.queryForObject("select count(*) from audit_log", Long.class);
        var plan = schedules.findByCode(1L, DataRetentionScheduledTaskHandler.TASK_CODE).orElseThrow();
        context.getBean(ScheduledTaskScheduleService.class).updateSchedule(new UpdateScheduledTaskScheduleCommand(
                plan.tenantId(), plan.id(), plan.scheduleName(), plan.schedulerType(), plan.executionMode(),
                plan.scheduleType(), plan.cronExpression(), plan.fixedDelay(), plan.timezone(), Map.of("dryRun", true),
                plan.clusterPolicy(), plan.concurrencyPolicy(), plan.misfirePolicy(), plan.maxAttempts(), plan.timeout()));
        var now = context.getBean(Clock.class).instant();
        var triggered = context.getBean(ScheduledTaskTriggerOrchestrator.class).trigger(new TriggerScheduledTaskCommand(
                plan.tenantId(), null, plan.id(), plan.schedulerType(), ScheduledTaskTriggerType.MANUAL,
                now, null, "retention-test-node", "manual:retention-test", ScheduledTaskRequester.system(), ExecutionScope.PLATFORM));
        Long jobId = triggered.asyncJobId().orElseThrow();
        AsyncJobRepository jobs = context.getBean(AsyncJobRepository.class);

        assertThat(jobs.findPlatformById(jobId)).hasValueSatisfying(job -> {
            assertThat(job.sourceAppId()).isNull();
            assertThat(job.executionScope()).isEqualTo(ExecutionScope.PLATFORM);
            assertThat(job.requestedBy().actorId()).isNull();
        });
        assertThat(context.getBean(AsyncJobWorker.class).runById(jobId)).isTrue();
        var completed = jobs.findPlatformById(jobId).orElseThrow();
        assertThat(completed.status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
        assertThat(completed.resultPayload()).containsEntry("dryRun", true)
                .containsKeys("tenantCount", "candidateCount", "failedTargetCount", "targets");
        assertThat(jdbc.queryForObject("select count(*) from audit_log", Long.class)).isEqualTo(auditBefore);
        assertThat(context.getBean(ScheduledTaskTriggerRecordRepository.class)
                .findById(1L, triggered.triggerRecordId())).hasValueSatisfying(record -> {
                    assertThat(record.sourceAppId()).isNull();
                    assertThat(record.executionScope()).isEqualTo(ExecutionScope.PLATFORM);
                    assertThat(record.status()).isEqualTo(ScheduledTaskTriggerStatus.SUCCEEDED);
                });
    }
}

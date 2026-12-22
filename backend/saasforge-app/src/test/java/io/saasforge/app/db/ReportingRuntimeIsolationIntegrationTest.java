package io.saasforge.app.db;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.reporting.web.ReportCatalogController;
import io.saasforge.app.reporting.web.ReportDefinitionController;
import io.saasforge.app.reporting.web.ReportExecutionController;
import io.saasforge.app.reporting.web.ReportSnapshotController;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.reporting.adapter.async.ReportExecutionAsyncJobHandler;
import io.saasforge.reporting.application.common.ReportSecurityDigests;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingPermissionCodes;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.catalog.ReportCatalogApplicationService;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.definition.ReportDefinitionApplicationService;
import io.saasforge.reporting.application.definition.ReportDefinitionPageQuery;
import io.saasforge.reporting.application.execution.ReportExecutionApplicationService;
import io.saasforge.reporting.application.execution.ReportSlotPage;
import io.saasforge.reporting.application.execution.ReportSnapshotApplicationService;
import io.saasforge.reporting.application.port.ReportBiReadPort;
import io.saasforge.reporting.application.port.ReportCatalogPage;
import io.saasforge.reporting.application.port.ReportDatasetContract;
import io.saasforge.reporting.application.port.ReportDatasetLoadRequest;
import io.saasforge.reporting.application.port.ReportDatasetLoadResult;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportDependencyResolutionMode;
import io.saasforge.reporting.application.port.ReportExecutionDispatchPort;
import io.saasforge.reporting.application.port.ReportExecutionRepository;
import io.saasforge.reporting.application.port.ReportMetricContract;
import io.saasforge.reporting.application.port.ReportPlanCache;
import io.saasforge.reporting.application.port.ReportPlanCacheKey;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.domain.definition.ReportDefinition;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.definition.ReportSlotType;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.definition.ReportWorkbook;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.reporting.domain.execution.ReportResultSnapshot;
import io.saasforge.reporting.domain.execution.ReportSnapshotManifest;
import io.saasforge.reporting.domain.execution.ReportSnapshotPayload;
import io.saasforge.reporting.domain.execution.ReportSlotResult;
import io.saasforge.reporting.domain.execution.ReportTriggerType;
import io.saasforge.reporting.domain.formula.ReportTable;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(
        classes = SaaSForgeApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "saasforge.redis.enabled=false",
                "saasforge.messaging.enabled=false"
        }
)
@Import({ReportingEndToEndAcceptanceTest.AcceptanceConfiguration.class,
        ReportingRuntimeIsolationIntegrationTest.IsolationConfiguration.class})
@Testcontainers(disabledWithoutDocker = true)
class ReportingRuntimeIsolationIntegrationTest {

    private static final Long APP_A = 1L;
    private static final Long APP_B = 2L;
    private static final Long TENANT_A = 1L;
    private static final Long TENANT_B = 2L;
    private static final Long PRINCIPAL_A = 101L;
    private static final Long PRINCIPAL_B = 202L;

    @Container
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ReportDefinitionApplicationService definitionService;

    @Autowired
    private ReportExecutionApplicationService executionService;

    @Autowired
    private ReportSnapshotApplicationService snapshotService;

    @Autowired
    private ReportDefinitionRepository definitions;

    @Autowired
    private ReportVersionRepository versions;

    @Autowired
    private ReportExecutionRepository executions;

    @Autowired
    private ReportResultSnapshotRepository snapshots;

    @Autowired
    private ReportPlanCache planCache;

    @Autowired
    private ReportCanonicalJson canonicalJson;

    @Autowired
    private ReportExecutionAsyncJobHandler executionHandler;

    @Autowired
    private ReportCatalogApplicationService catalogService;

    @Autowired
    private ReportCatalogController catalogController;

    @Autowired
    private ReportDefinitionController definitionController;

    @Autowired
    private ReportExecutionController executionController;

    @Autowired
    private ReportSnapshotController snapshotController;

    @Autowired
    private CountingReportBiReadPort biReadPort;

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void seedSecondApplicationAndTenant() {
        jdbcTemplate.update("delete from report_result_snapshot");
        jdbcTemplate.update("delete from report_execution");
        jdbcTemplate.update("delete from report_version_dependency");
        jdbcTemplate.update("update report_definition set current_draft_version_id = null, "
                + "current_published_version_id = null");
        jdbcTemplate.update("delete from report_version");
        jdbcTemplate.update("delete from report_definition");
        jdbcTemplate.update("delete from async_job where job_type = 'REPORT_EXECUTION'");
        jdbcTemplate.update("insert into sys_app (id, app_code, app_name, app_type, status, "
                + "config_payload, created_at, updated_at, version_no) values "
                + "(2, 'task16', 'Task 16', 'BUSINESS', 'ACTIVE', '{}'::jsonb, now(), now(), 0) "
                + "on conflict (id) do nothing");
        jdbcTemplate.update("insert into sys_tenant (id, tenant_code, tenant_name, tenant_type, "
                + "status, isolation_mode, created_at, updated_at) values "
                + "(2, 'task16', 'Task 16', 'ADMIN', 'ACTIVE', 'SHARED_SCHEMA', now(), now()) "
                + "on conflict (id) do nothing");
        jdbcTemplate.update("insert into sys_tenant_app (id, tenant_id, app_id, status, config_payload, "
                + "enabled_at, disabled_at, created_at, updated_at, version_no) values "
                + "(9161602, 2, 2, 'ACTIVE', '{}'::jsonb, now(), null, now(), now(), 0) "
                + "on conflict (tenant_id, app_id) do nothing");
        jdbcTemplate.update("insert into sys_user (id, user_type, username, password_hash, display_name, "
                + "status, mfa_enabled, created_at, updated_at,created_by_type,created_by_id,created_execution_reference,updated_by_type,updated_by_id,updated_execution_reference,version_no) values "
                + "(101, 'INTERNAL', 'task16-a', 'test-only', 'Task 16 A', 'ACTIVE', false, now(), now(),'SYSTEM',null,'test:ReportingRuntimeIsolationIntegrationTest','SYSTEM',null,'test:ReportingRuntimeIsolationIntegrationTest',0), "
                + "(202, 'INTERNAL', 'task16-b', 'test-only', 'Task 16 B', 'ACTIVE', false, now(), now(),'SYSTEM',null,'test:ReportingRuntimeIsolationIntegrationTest','SYSTEM',null,'test:ReportingRuntimeIsolationIntegrationTest',0) "
                + "on conflict (id) do nothing");
        jdbcTemplate.update("insert into sys_user_tenant "
                + "(id, user_id, tenant_id, status, created_at, updated_at) values "
                + "(91616101, 101, 1, 'ACTIVE', now(), now()), "
                + "(91616202, 202, 2, 'ACTIVE', now(), now()) "
                + "on conflict (user_id, tenant_id) do nothing");
        biReadPort.reset();
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clear();
    }

    @Test
    void runtimeLookupsRemainInsideAppTenantPrincipalAndDataScopeBoundaries() {
        SecurityContext contextA = context(APP_A, "platform", TENANT_A, PRINCIPAL_A,
                DataScopeType.ALL);
        SecurityContext contextB = context(APP_B, "task16", TENANT_B, PRINCIPAL_B,
                DataScopeType.ALL);
        PublishedReport reportA = publish(contextA);
        PublishedReport reportB = publish(contextB);

        assertThat(reportA.definition().code()).isEqualTo(reportB.definition().code());
        assertThat(definitions.findByCode(APP_A, "isolation_report"))
                .get().extracting(ReportDefinition::id)
                .isEqualTo(reportA.definition().id());
        assertThat(definitions.findByCode(APP_B, "isolation_report"))
                .get().extracting(ReportDefinition::id)
                .isEqualTo(reportB.definition().id());
        assertThat(definitions.findById(APP_A, reportB.definition().id())).isEmpty();
        assertThat(versions.findById(APP_A, reportB.version().id())).isEmpty();
        assertThat(definitions.page(new ReportDefinitionPageQuery(
                APP_A, null, null, 0, 100)).items())
                .extracting(ReportDefinition::id)
                .containsExactly(reportA.definition().id());
        assertThat(versions.findCurrentDraft(APP_A, reportA.definition().id()))
                .contains(reportA.draft());
        assertThat(versions.findCurrentDraft(APP_B, reportA.definition().id())).isEmpty();
        assertThat(versions.pageByDefinition(APP_B, reportA.definition().id(), 0, 100).items())
                .isEmpty();

        assertThat(definitionService.page(contextA,
                new ReportDefinitionApplicationService.PageReportsQuery(
                        null, null, 0, 100)).items())
                .extracting(ReportDefinition::id)
                .containsExactly(reportA.definition().id());
        assertThat(definitionService.get(contextA, reportA.definition().id()).id())
                .isEqualTo(reportA.definition().id());
        assertThat(definitionService.versions(contextA,
                new ReportDefinitionApplicationService.VersionsQuery(
                        reportA.definition().id(), 0, 100)).items())
                .extracting(ReportVersion::id)
                .containsExactly(reportA.draft().id(), reportA.version().id());
        assertThat(definitionService.currentDraft(contextA, reportA.definition().id()))
                .isEqualTo(reportA.draft());
        assertError(ReportingErrorCode.NOT_FOUND,
                () -> definitionService.get(contextB, reportA.definition().id()));
        assertError(ReportingErrorCode.NOT_FOUND,
                () -> definitionService.versions(contextB,
                        new ReportDefinitionApplicationService.VersionsQuery(
                                reportA.definition().id(), 0, 100)));
        assertError(ReportingErrorCode.NOT_FOUND,
                () -> definitionService.currentDraft(contextB, reportA.definition().id()));

        SecurityContextHolder.setContext(contextA);
        assertThat(definitionController.page(null, null, 1, 100).data().total()).isEqualTo(1);
        assertThat(definitionController.get(reportA.definition().id()).success()).isTrue();
        assertThat(definitionController.versions(
                reportA.definition().id(), 1, 100).data().total()).isEqualTo(2);
        assertThat(definitionController.draft(reportA.definition().id()).success()).isTrue();
        SecurityContextHolder.setContext(contextB);
        assertError(ReportingErrorCode.NOT_FOUND,
                () -> definitionController.get(reportA.definition().id()));
        assertError(ReportingErrorCode.NOT_FOUND,
                () -> definitionController.versions(reportA.definition().id(), 1, 100));
        assertError(ReportingErrorCode.NOT_FOUND,
                () -> definitionController.draft(reportA.definition().id()));

        catalogService.pageDatasets(contextA,
                new ReportCatalogApplicationService.DatasetCatalogQuery(null, 0, 100));
        catalogService.pageMetrics(contextB,
                new ReportCatalogApplicationService.MetricCatalogQuery(null, null, 0, 100));
        SecurityContextHolder.setContext(contextA);
        assertThat(catalogController.datasets(null, 1, 100).success()).isTrue();
        SecurityContextHolder.setContext(contextB);
        assertThat(catalogController.metrics(null, null, 1, 100).success()).isTrue();
        assertThat(catalogController.functions().success()).isTrue();
        assertThat(catalogController.limits().success()).isTrue();
        assertThat(biReadPort.catalogScopes()).containsExactly(
                "1:1", "2:2", "1:1", "2:2");

        ReportExecution executionA = submit(contextA, reportA.version());
        ReportExecution executionARepeat = submit(contextA, reportA.version());
        ReportExecution executionB = submit(contextB, reportB.version());
        ReportExecution cancelCandidate = submit(contextA, reportA.version(), "cancel-key");
        assertThat(executionARepeat.id()).isEqualTo(executionA.id());
        assertThat(executionB.id()).isNotEqualTo(executionA.id());
        assertThat(executions.findByIdempotency(APP_A, TENANT_A, reportA.version().id(), "same-key"))
                .contains(executionA);
        assertThat(executions.findById(APP_B, TENANT_B, executionA.id())).isEmpty();
        assertThat(executions.findByIdForUpdate(APP_B, TENANT_B, executionA.id())).isEmpty();
        assertError(ReportingErrorCode.NOT_FOUND,
                () -> executionService.get(contextB, executionA.id()));
        assertError(ReportingErrorCode.NOT_FOUND,
                () -> executionService.cancel(contextB, cancelCandidate.id()));
        SecurityContextHolder.setContext(contextB);
        assertError(ReportingErrorCode.NOT_FOUND,
                () -> executionController.cancel(cancelCandidate.id()));
        SecurityContextHolder.setContext(contextA);
        assertThat(executionController.cancel(cancelCandidate.id()).success()).isTrue();
        assertThat(executionService.get(contextA, cancelCandidate.id()).status().name())
                .isEqualTo("CANCELLED");

        ReportResultSnapshot snapshotA = completeWithSnapshot(executionA, reportA.version(), 91616001L);
        ReportResultSnapshot snapshotB = completeWithSnapshot(executionB, reportB.version(), 91616002L);
        assertThat(snapshots.findById(APP_A, TENANT_A, snapshotA.id()))
                .get().extracting(ReportResultSnapshot::id)
                .isEqualTo(snapshotA.id());
        assertThat(snapshots.findById(APP_B, TENANT_B, snapshotA.id())).isEmpty();
        assertThat(snapshots.findByExecution(APP_A, TENANT_A, executionA.id()))
                .get().extracting(ReportResultSnapshot::id)
                .isEqualTo(snapshotA.id());
        assertThat(snapshots.findByExecution(APP_B, TENANT_B, executionA.id())).isEmpty();
        assertThat(snapshotService.get(contextA, snapshotA.id()).id()).isEqualTo(snapshotA.id());
        assertThat(snapshotService.getManifest(contextA, snapshotA.id()).executionId())
                .isEqualTo(executionA.id());
        assertThat(snapshotService.getPayload(contextA, snapshotA.id()).slotResults())
                .containsKey("table");
        ReportSlotPage slotPage = snapshotService.pageTableSlot(
                contextA, snapshotA.id(), "table", 1, 100);
        assertThat(slotPage.total()).isZero();
        assertError(ReportingErrorCode.NOT_FOUND,
                () -> snapshotService.get(contextB, snapshotA.id()));
        assertError(ReportingErrorCode.NOT_FOUND,
                () -> snapshotService.getManifest(contextB, snapshotA.id()));
        assertError(ReportingErrorCode.NOT_FOUND,
                () -> snapshotService.getPayload(contextB, snapshotA.id()));
        assertError(ReportingErrorCode.NOT_FOUND,
                () -> snapshotService.pageTableSlot(contextB, snapshotA.id(), "table", 1, 100));

        SecurityContext otherPrincipal = context(APP_A, "platform", TENANT_A, PRINCIPAL_B,
                DataScopeType.ALL);
        assertError(ReportingErrorCode.FORBIDDEN,
                () -> snapshotService.get(otherPrincipal, snapshotA.id()));
        SecurityContext changedScope = context(APP_A, "platform", TENANT_A, PRINCIPAL_A,
                DataScopeType.SELF);
        assertError(ReportingErrorCode.SECURITY_CONTEXT_CHANGE,
                () -> snapshotService.get(changedScope, snapshotA.id()));

        SecurityContextHolder.setContext(contextA);
        assertThat(executionController.get(executionA.id()).success()).isTrue();
        assertThat(snapshotController.get(snapshotA.id()).success()).isTrue();
        assertThat(snapshotController.slot(snapshotA.id(), "table", 1, 100).success()).isTrue();
        SecurityContextHolder.setContext(contextB);
        assertError(ReportingErrorCode.NOT_FOUND,
                () -> executionController.get(executionA.id()));
        assertError(ReportingErrorCode.NOT_FOUND,
                () -> snapshotController.get(snapshotA.id()));
        assertError(ReportingErrorCode.NOT_FOUND,
                () -> snapshotController.slot(snapshotA.id(), "table", 1, 100));

        planCache.put(new ReportPlanCacheKey(APP_A, reportA.version().id(),
                reportA.version().compiledPlanDigest()), reportA.version().compiledPlan());
        planCache.put(new ReportPlanCacheKey(APP_B, reportB.version().id(),
                reportB.version().compiledPlanDigest()), reportB.version().compiledPlan());
        planCache.invalidate(APP_A, reportA.version().id());
        assertThat(planCache.get(new ReportPlanCacheKey(APP_A, reportA.version().id(),
                reportA.version().compiledPlanDigest())))
                .isEmpty();
        assertThat(planCache.get(new ReportPlanCacheKey(APP_B, reportB.version().id(),
                reportB.version().compiledPlanDigest())))
                .contains(reportB.version().compiledPlan());

        AsyncJob wrongAppJob = AsyncJob.create(
                TENANT_A, APP_B, executionA.asyncJobId(),
                ReportExecutionAsyncJobHandler.JOB_TYPE,
                ReportExecutionAsyncJobHandler.BIZ_TYPE,
                executionA.id().toString(),
                Map.of("executionId", executionA.id().toString(), "sourceAppCode", "task16"),
                3, "wrong-app", AsyncJobTriggerMode.SCHEDULED, 0,
                Duration.ofMinutes(5), "task16-isolation", executionA.submittedAt());
        AsyncJobResult result = executionHandler.handle(wrongAppJob);
        assertThat(result.errorMessage()).isEqualTo("REPORT_EXECUTION_NOT_READY");
        assertThat(biReadPort.calls()).isZero();
        assertThat(snapshotService.get(contextB, snapshotB.id()).id()).isEqualTo(snapshotB.id());
    }

    private PublishedReport publish(SecurityContext context) {
        ReportDefinition definition = definitionService.create(context,
                new ReportDefinitionApplicationService.CreateReportCommand(
                        "isolation_report", "Isolation report", null, payload()));
        ReportVersion draft = definitionService.currentDraft(context, definition.id());
        ReportVersion validated = definitionService.validate(context,
                new ReportDefinitionApplicationService.ValidateReportCommand(
                        definition.id(), draft.id(), draft.versionNo()));
        assertThat(validated.validation().successful()).isTrue();
        ReportVersion published = definitionService.publish(context,
                new ReportDefinitionApplicationService.PublishReportCommand(
                        definition.id(), validated.versionNo()));
        ReportDefinition publishedDefinition = definitionService.get(context, definition.id());
        ReportVersion nextDraft = definitionService.createDraft(context,
                new ReportDefinitionApplicationService.CreateDraftCommand(
                        definition.id(), published.id(), publishedDefinition.versionNo()));
        return new PublishedReport(
                definitionService.get(context, definition.id()), published, nextDraft);
    }

    private ReportExecution submit(SecurityContext context, ReportVersion version) {
        return submit(context, version, "same-key");
    }

    private ReportExecution submit(SecurityContext context, ReportVersion version, String idempotencyKey) {
        var submitted = executionService.submit(context,
                new ReportExecutionApplicationService.SubmitReportCommand(
                        "isolation_report", null, Map.of(), idempotencyKey,
                        ReportTriggerType.API));
        assertThat(submitted.reportVersionId()).isEqualTo(version.id());
        assertThat(submitted.routeBindingId()).isPositive();
        return submitted;
    }

    private ReportResultSnapshot completeWithSnapshot(
            ReportExecution queued,
            ReportVersion version,
            Long snapshotId
    ) {
        Instant startedAt = queued.submittedAt().plusMillis(1);
        ReportExecution running = queued.start(queued.asyncJobId(), startedAt);
        executions.transition(queued, running);
        ReportExecution succeeded = running.succeed(startedAt.plusMillis(1));
        executions.transition(running, succeeded);
        ReportSnapshotPayload payload = new ReportSnapshotPayload(
                Map.of(), Map.of(), Map.of("table",
                new ReportSlotResult("table", ReportSlotType.TABLE,
                        new ReportTable(List.of(), List.of()))));
        byte[] encoded = canonicalJson.write(payload).getBytes(StandardCharsets.UTF_8);
        ReportSnapshotManifest manifest = new ReportSnapshotManifest(
                1, succeeded.id(), succeeded.reportDefinitionId(), succeeded.reportVersionId(),
                succeeded.sourceAppId(), succeeded.tenantId(), version.definitionContentDigest(),
                succeeded.compiledPlanDigest(), succeeded.parameterDigest(), succeeded.dataScopeDigest(),
                succeeded.securityDigest(), version.compiledPlan().compilerVersion(),
                succeeded.finishedAt(), ZoneId.of("UTC"), Locale.ROOT,
                Map.of(), Map.of("table", List.of()), Map.of(), encoded.length);
        ReportResultSnapshot snapshot = ReportResultSnapshot.inline(
                snapshotId, succeeded, manifest, payload, encoded, succeeded.finishedAt(), 5_000_000);
        snapshots.insert(snapshot);
        executions.transition(succeeded, succeeded.attachSnapshot(snapshot.id()));
        return snapshot;
    }

    private static ReportDefinitionPayload payload() {
        return new ReportDefinitionPayload(
                1, "Isolation report", List.of(), List.of(), new ReportWorkbook(List.of()),
                List.of(), new ReportPresentation(ReportViewType.WORKBOOK, null),
                ZoneId.of("UTC"), Locale.ROOT);
    }

    private static SecurityContext context(
            Long appId,
            String appCode,
            Long tenantId,
            Long principalId,
            DataScopeType scopeType
    ) {
        String bindingId = scopeType == DataScopeType.SELF ? principalId.toString() : null;
        return new SecurityContext(
                new TenantContext(tenantId, "tenant-" + tenantId, "ADMIN", "Tenant " + tenantId, 1),
                new AppContext(appId, appCode, "App " + appId, 1),
                Set.of(tenantId),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, principalId, "User " + principalId, "INTERNAL"),
                Set.of("REPORT_ADMIN"), ReportingPermissionCodes.all(),
                List.of(new SecurityDataScope("orders", scopeType, bindingId)),
                null, Set.of(), Set.of(), "task16-isolation", AuthenticationMethod.BEARER,
                9161600L + principalId);
    }

    private static void assertError(ReportingErrorCode code, Runnable operation) {
        assertThatThrownBy(operation::run)
                .isInstanceOfSatisfying(ReportingRuntimeException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(code));
    }

    private record PublishedReport(
            ReportDefinition definition,
            ReportVersion version,
            ReportVersion draft
    ) {
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class IsolationConfiguration {

        @Bean
        @Primary
        CountingReportBiReadPort countingReportBiReadPort() {
            return new CountingReportBiReadPort();
        }

        @Bean
        @Primary
        ReportExecutionDispatchPort isolatedReportExecutionDispatchPort() {
            AtomicInteger asyncJobIds = new AtomicInteger();
            return new ReportExecutionDispatchPort() {
                @Override
                public Submission submit(SubmitRequest request) {
                    return new Submission(9161700000L + asyncJobIds.incrementAndGet(), request.executionId());
                }

                @Override
                public void cancel(Long tenantId, Long sourceAppId, Long asyncJobId) {
                    // This isolation test drives execution state directly and does not start background jobs.
                }
            };
        }
    }

    static final class CountingReportBiReadPort implements ReportBiReadPort {

        private final AtomicInteger calls = new AtomicInteger();
        private final List<String> catalogScopes = new CopyOnWriteArrayList<>();

        @Override
        public ReportCatalogPage<ReportDatasetContract> pagePublishedDatasets(
                SecurityContext context, String keyword, int offset, int limit
        ) {
            catalogScopes.add(context.appId() + ":" + context.tenantId());
            return new ReportCatalogPage<>(List.of(), 0, offset, limit);
        }

        @Override
        public ReportCatalogPage<ReportMetricContract> pagePublishedMetrics(
                SecurityContext context, Long datasetId, String keyword, int offset, int limit
        ) {
            catalogScopes.add(context.appId() + ":" + context.tenantId());
            return new ReportCatalogPage<>(List.of(), 0, offset, limit);
        }

        @Override
        public ReportDatasetContract resolveDatasetForCompilation(
                SecurityContext context,
                Long datasetVersionId,
                ReportDependencyResolutionMode mode
        ) {
            return unsupported();
        }

        @Override
        public ReportMetricContract resolveMetricForCompilation(
                SecurityContext context,
                Long metricId,
                Long metricVersionId,
                ReportDependencyResolutionMode mode
        ) {
            return unsupported();
        }

        @Override
        public ReportDatasetContract verifyDatasetVersionForExecution(
                SecurityContext context, Long datasetVersionId
        ) {
            return unsupported();
        }

        @Override
        public ReportMetricContract verifyMetricVersionForExecution(
                SecurityContext context, Long metricVersionId
        ) {
            return unsupported();
        }

        @Override
        public ReportDatasetLoadResult loadPinnedDataset(
                SecurityContext context,
                ReportDatasetLoadRequest request
        ) {
            return unsupported();
        }

        int calls() {
            return calls.get();
        }

        List<String> catalogScopes() {
            return List.copyOf(catalogScopes);
        }

        void reset() {
            calls.set(0);
            catalogScopes.clear();
        }

        private <T> T unsupported() {
            calls.incrementAndGet();
            throw new AssertionError("BI access must not occur in the isolation scenario");
        }
    }
}

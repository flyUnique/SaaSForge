package io.saasforge.app.db;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.dataset.BiDatasetApplicationService;
import io.saasforge.bi.application.port.BiDatasetExecutionStamp;
import io.saasforge.bi.application.port.BiDatasetQueryPort;
import io.saasforge.bi.application.port.BiDatasetQueryRequest;
import io.saasforge.bi.application.port.BiDatasetQueryResult;
import io.saasforge.bi.application.port.BiDatasetRow;
import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.domain.dataset.BiDataScopeEnforcement;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.version.BiContentDigest;
import io.saasforge.file.port.GetObjectResponse;
import io.saasforge.file.port.ObjectMetadata;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.PresignedAccessRequest;
import io.saasforge.file.port.PresignedAccessResponse;
import io.saasforge.file.port.PresignedUploadRequest;
import io.saasforge.file.port.PresignedUploadResponse;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.reporting.adapter.async.ReportExecutionAsyncJobHandler;
import io.saasforge.reporting.application.definition.ReportDefinitionApplicationService;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.execution.ReportExecutionApplicationService;
import io.saasforge.reporting.application.execution.ReportSlotPage;
import io.saasforge.reporting.application.execution.ReportSnapshotApplicationService;
import io.saasforge.reporting.application.port.ReportVersionDependencyRepository;
import io.saasforge.reporting.application.port.ReportReferenceAdmissionPort;
import io.saasforge.reporting.application.port.ReportBiReadPort;
import io.saasforge.reporting.application.port.ReportDatasetContract;
import io.saasforge.reporting.application.port.ReportDependencyResolutionMode;
import io.saasforge.reporting.application.preview.ReportPreviewApplicationService;
import io.saasforge.reporting.application.preview.ReportPreviewResult;
import io.saasforge.reporting.domain.definition.ReportCellDefinition;
import io.saasforge.reporting.domain.definition.ReportCellKind;
import io.saasforge.reporting.domain.definition.ReportCellPosition;
import io.saasforge.reporting.domain.definition.ReportCellStyle;
import io.saasforge.reporting.domain.definition.ReportDatasetBinding;
import io.saasforge.reporting.domain.definition.ReportDatasetOrder;
import io.saasforge.reporting.domain.definition.ReportDefinition;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportOverflowPolicy;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.definition.ReportRepeatBand;
import io.saasforge.reporting.domain.definition.ReportRepeatRegion;
import io.saasforge.reporting.domain.definition.ReportResultSlot;
import io.saasforge.reporting.domain.definition.ReportSheetDefinition;
import io.saasforge.reporting.domain.definition.ReportSlotType;
import io.saasforge.reporting.domain.definition.ReportSortDirection;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.definition.ReportWorkbook;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.reporting.domain.execution.ReportExecutionStatus;
import io.saasforge.reporting.domain.execution.ReportRepeatRowResult;
import io.saasforge.reporting.domain.execution.ReportResultSnapshot;
import io.saasforge.reporting.domain.execution.ReportTriggerType;
import io.saasforge.reporting.domain.formula.ReportAggregateOperation;
import io.saasforge.reporting.domain.formula.ReportAggregateScope;
import io.saasforge.reporting.domain.formula.ReportBinaryOperator;
import io.saasforge.reporting.domain.formula.ReportExpression;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportValueType;
import io.saasforge.reporting.domain.plan.ReportDependencyType;
import io.saasforge.reporting.domain.plan.ReportDependency;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.BeforeEach;
import io.saasforge.app.testsupport.OwnedMetadataFixtureReset;
import io.saasforge.app.testsupport.OwnedMetadataFixtureReset.Family;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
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

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(
        classes = SaaSForgeApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "saasforge.redis.enabled=false",
                "saasforge.messaging.enabled=false"
        }
)
@Import(ReportingEndToEndAcceptanceTest.AcceptanceConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
class ReportingEndToEndAcceptanceTest {

    // This fixture substitutes Query storage/execution with DeterministicBiQueryPort.
    // Real native dependency locking is exercised by MetadataFormalApplicationFlowTest.
    @MockitoBean
    private ReportReferenceAdmissionPort referenceAdmission;

    @MockitoBean
    private io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService nativeQueryRead;

    @MockitoBean
    private io.saasforge.dataexchange.application.port.ExchangeQueryRepository nativeQueries;

    private static final Long APP_ID = 1L;
    private static final Long TENANT_ID = 1L;
    private static final Long PRINCIPAL_ID = 916104L;
    private static final Long SALES_QUERY_VERSION_ID = 916001L;
    private static final Long PRODUCTS_QUERY_VERSION_ID = 916002L;
    private static final String ROUND_FUNCTION_DIGEST =
            "dfda66489fb758632b747b1b004735849960a607a5b69f69bf6255c3a07712a5";

    @Container
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private IamAuthenticationService authenticationService;
    @Autowired private io.saasforge.security.AppContextResolver registeredApplications;
    @Autowired private io.saasforge.authsession.application.RefreshSessionService sessions;
    private SecurityContext reportingCaller;

    @Autowired
    private BiDatasetApplicationService datasetService;

    @Autowired
    private ReportDefinitionApplicationService definitionService;

    @Autowired
    private ReportPreviewApplicationService previewService;

    @Autowired
    private ReportExecutionApplicationService executionService;

    @Autowired
    private ReportSnapshotApplicationService snapshotService;

    @Autowired
    private ReportExecutionAsyncJobHandler executionHandler;

    @Autowired
    private ReportVersionDependencyRepository dependencyRepository;

    @Autowired
    private ReportCanonicalJson canonicalJson;

    @Autowired
    private ReportBiReadPort reportBiReadPort;

    @Autowired
    private AsyncJobRepository asyncJobRepository;

    @Autowired
    private DeterministicBiQueryPort queryPort;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void cleanRuntimeAndMetadata() throws java.sql.SQLException {
        reportingCaller = null;
        OwnedMetadataFixtureReset.reset(jdbcTemplate, POSTGRES, Family.BI, Family.REPORTING);
        seedReportingAuthority();
        jdbcTemplate.update("delete from async_job where job_type = 'REPORT_EXECUTION'");
        queryPort.reset();
        org.mockito.Mockito.when(nativeQueryRead.resolveExecutionStamp(
                org.mockito.ArgumentMatchers.any(SecurityContext.class), org.mockito.ArgumentMatchers.anyLong()))
                .thenAnswer(call -> queryPort.nativeExecutionStamp(call.getArgument(0), call.getArgument(1)));
        org.mockito.Mockito.when(nativeQueries.findAppShared(
                org.mockito.ArgumentMatchers.eq(APP_ID), org.mockito.ArgumentMatchers.anyLong()))
                .thenAnswer(call -> java.util.Optional.of(queryPort.nativeHead(call.getArgument(1))));
        org.mockito.Mockito.when(nativeQueries.lockPlatform(
                org.mockito.ArgumentMatchers.eq(APP_ID), org.mockito.ArgumentMatchers.anyLong()))
                .thenAnswer(call -> java.util.Optional.of(queryPort.nativeHead(call.getArgument(1))));
    }

    private void seedReportingAuthority() throws java.sql.SQLException {
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(dataSource, APP_ID, TENANT_ID);
        jdbcTemplate.update("""
                insert into sys_tenant_app (id, tenant_id, app_id, status, config_payload, enabled_at,
                    created_at, updated_at, version_no)
                values (916100, ?, ?, 'ACTIVE', '{}'::jsonb, now(), now(), now(), 0)
                on conflict (tenant_id, app_id) do nothing
                """, TENANT_ID, APP_ID);
        jdbcTemplate.update("""
                insert into sys_user (id, user_type, username, password_hash, display_name,
                    status, mfa_enabled, created_at, updated_at,created_by_type,created_by_id,created_execution_reference,updated_by_type,updated_by_id,updated_execution_reference,version_no)
                values (?, 'INTERNAL', 'report-acceptance-user', 'fixture-only', 'Report Acceptance',
                    'ACTIVE', false, now(), now(),'SYSTEM',null,'test:ReportingEndToEndAcceptanceTest','SYSTEM',null,'test:ReportingEndToEndAcceptanceTest',0) on conflict (id) do nothing
                """, PRINCIPAL_ID);
        jdbcTemplate.update("""
                insert into sys_user_tenant (id, user_id, tenant_id, status, created_at, updated_at)
                values (916101, ?, ?, 'ACTIVE', now(), now())
                on conflict (user_id, tenant_id) do nothing
                """, PRINCIPAL_ID, TENANT_ID);
        jdbcTemplate.update("""
                insert into sys_role (id, tenant_id, role_code, role_name, user_type, status, created_at, updated_at)
                values (916102, ?, 'REPORT_ACCEPTANCE', 'Report Acceptance', 'INTERNAL', 'ACTIVE', now(), now())
                on conflict (id) do nothing
                """, TENANT_ID);
        jdbcTemplate.update("""
                insert into sys_user_role (id, tenant_id, user_id, role_id, created_at)
                values (916103, ?, ?, 916102, now()) on conflict (tenant_id, user_id, role_id) do nothing
                """, TENANT_ID, PRINCIPAL_ID);
        Set<String> permissions = new java.util.TreeSet<>(
                io.saasforge.reporting.application.common.ReportingPermissionCodes.all());
        permissions.add(io.saasforge.bi.application.common.BiPermissionCodes.DATASET_READ);
        permissions.add(io.saasforge.bi.application.common.BiPermissionCodes.DATASET_WRITE);
        permissions.add(io.saasforge.bi.application.common.BiPermissionCodes.DATASET_PUBLISH);
        int index = 0;
        for (String permission : permissions) {
            var identity = io.saasforge.security.PermissionCode.parse(permission);
            long permissionId = 916200L + index;
            jdbcTemplate.update("""
                    insert into sys_permission (id, tenant_id, app_id, metadata_scope, permission_code,
                        permission_name, permission_type, resource_code, action_code, status, created_at, updated_at,created_by_type,created_by_id,created_execution_reference,updated_by_type,updated_by_id,updated_execution_reference,version_no)
                    values (?, null, ?, 'APP', ?, ?, 'API', ?, ?, 'ACTIVE', now(), now(),'SYSTEM',null,'fixture:ReportingEndToEndAcceptanceTest','SYSTEM',null,'fixture:ReportingEndToEndAcceptanceTest',0)
                    on conflict do nothing
                    """, permissionId, APP_ID, permission, permission, identity.resourceCode(), identity.action());
            jdbcTemplate.update("""
                    insert into sys_role_permission (id, tenant_id, role_id, permission_id, created_at)
                    select ?, ?, 916102, id, now() from sys_permission
                    where metadata_scope = 'APP' and app_id = ? and permission_code = ?
                    on conflict (tenant_id, role_id, permission_id) do nothing
                    """, 916300L + index, TENANT_ID, APP_ID, permission);
            index++;
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"renderer-v1", "renderer-v2", "dataset-aliases"})
    void currentCustomRendererAndSharedDatasetAliasesPublishSubmitAndExecute(String scenario) {
        SecurityContext context = reportingAdmin();
        queryPort.register(SALES_QUERY_VERSION_ID, SALES_SCHEMA,
                List.of(row("id", "s1", "region", "HK", "product_id", "p1", "amount", "10.00")));
        PublishedDataset dataset = publishDataset(context, "CURRENT_CAPABILITY", SALES_QUERY_VERSION_ID, 10_000);
        ReportDefinitionPayload base = repeatPayload(dataset.version().versionId());
        List<ReportDatasetBinding> bindings = new ArrayList<>(base.datasets());
        ReportPresentation presentation = base.presentation();
        if (scenario.equals("dataset-aliases")) {
            bindings.add(new ReportDatasetBinding("other_rows", dataset.version().versionId(),
                    Map.of(), List.of("id", "amount"),
                    List.of(new ReportDatasetOrder("id", ReportSortDirection.ASC)), Set.of("id"), 10_000));
        } else {
            String version = scenario.equals("renderer-v1") ? "v1" : "v2";
            var renderer = new io.saasforge.reporting.application.renderer.BuiltInReportRendererContributor()
                    .definitions().stream().filter(value -> value.contractVersion().equals(version)).findFirst().orElseThrow();
            presentation = ReportPresentation.custom("operation_summary", version, renderer.defaultConfig());
        }
        ReportDefinitionPayload payload = new ReportDefinitionPayload(base.schemaVersion(), base.title(),
                base.parameters(), bindings, base.workbook(), base.resultSlots(), presentation, base.zoneId(), base.locale());
        ReportDefinition definition = definitionService.create(context,
                new ReportDefinitionApplicationService.CreateReportCommand("current_capability_" + scenario.replace("-", "_"), "Current capability", null, payload));
        ReportVersion draft = definitionService.currentDraft(context, definition.id());
        ReportVersion validated = definitionService.validate(context,
                new ReportDefinitionApplicationService.ValidateReportCommand(definition.id(), draft.id(), draft.versionNo()));
        assertThat(validated.validation().successful()).withFailMessage("%s", validated.validation().issues()).isTrue();
        ReportVersion published = definitionService.publish(context,
                new ReportDefinitionApplicationService.PublishReportCommand(definition.id(), validated.versionNo()));
        List<ReportDependency> persisted = dependencyRepository.findByVersion(APP_ID, published.id());
        if (scenario.equals("dataset-aliases")) {
            assertThat(published.compiledPlan().dependencies().stream()
                    .filter(value -> value.dependencyType() == ReportDependencyType.BI_DATASET_VERSION)).hasSize(2);
            assertThat(persisted.stream().filter(value -> value.dependencyType() == ReportDependencyType.BI_DATASET_VERSION)).hasSize(1);
        } else {
            assertThat(persisted).extracting(ReportDependency::dependencyType).contains(ReportDependencyType.REPORT_RENDERER);
        }
        java.util.concurrent.atomic.AtomicReference<ReportExecution> accepted = new java.util.concurrent.atomic.AtomicReference<>();
        org.assertj.core.api.Assertions.assertThatNoException().isThrownBy(() -> accepted.set(executionService.submit(context,
                new ReportExecutionApplicationService.SubmitReportCommand(definition.code(), null, Map.of(),
                        "current-capability-" + scenario, ReportTriggerType.API))));
        ReportExecution queued = accepted.get();
        assertThat(queued.reportVersionId()).isEqualTo(published.id());
        assertThat(queued.routeBindingId()).isPositive();
        AsyncJob job = asyncJobRepository.findById(TENANT_ID, APP_ID, queued.asyncJobId()).orElseThrow();
        AsyncJobResult result = executionHandler.handle(job);
        assertThat(result.succeeded()).withFailMessage("%s", result).isTrue();
        ReportExecution completed = executionService.get(context, queued.id());
        assertThat(completed.status()).isEqualTo(ReportExecutionStatus.SUCCEEDED);
        assertThat(snapshotService.get(context, completed.snapshotId()).manifest().compiledPlanDigest())
                .isEqualTo(published.compiledPlanDigest());
    }

    @Test
    void completeApplicationLoopPinsDependenciesPersistsOneJobAndIgnoresCellCoordinates() {
        SecurityContext context = reportingAdmin();
        assertThat(context.actor().actorId()).isEqualTo(PRINCIPAL_ID);
        assertThat(context.hasPermission("report:definition:write")).isTrue();
        assertThat(context.hasPermission("report:definition:publish")).isTrue();
        assertThat(context.hasPermission("report:execution:run")).isTrue();

        queryPort.register(SALES_QUERY_VERSION_ID, SALES_SCHEMA, List.of(
                row("id", "s2", "region", "SG", "product_id", "p2", "amount", "5.50"),
                row("id", "s1", "region", "HK", "product_id", "p1", "amount", "10.00")));
        queryPort.register(PRODUCTS_QUERY_VERSION_ID, PRODUCTS_SCHEMA, List.of(
                row("id", "r2", "product_id", "p2", "rate", "3.00"),
                row("id", "r1", "product_id", "p1", "rate", "2.00")));
        assertThat(queryPort.listCatalog(context)).hasSize(2);
        PublishedDataset sales = publishDataset(context, "T16_SALES", SALES_QUERY_VERSION_ID, 100);
        PublishedDataset products = publishDataset(context, "T16_PRODUCTS", PRODUCTS_QUERY_VERSION_ID, 100);
        ReportDefinitionPayload payload = semanticPayload(sales.version().versionId(), products.version().versionId(), 0);

        ReportDefinition definition = definitionService.create(context,
                new ReportDefinitionApplicationService.CreateReportCommand(
                        "task16_sales", "Task 16 Sales", "Task 16 acceptance report", payload));
        ReportVersion draft = definitionService.currentDraft(context, definition.id());
        long executionRowsBefore = count("report_execution");
        long snapshotRowsBefore = count("report_result_snapshot");
        ReportVersion validated = definitionService.validate(context,
                new ReportDefinitionApplicationService.ValidateReportCommand(
                        definition.id(), draft.id(), draft.versionNo()));
        assertThat(validated.validation().successful())
                .withFailMessage("validation issues: %s", validated.validation().issues())
                .isTrue();

        ReportPreviewResult preview = previewService.preview(context,
                new ReportPreviewApplicationService.PreviewReportCommand(
                        definition.id(), validated.versionNo(), Map.of()));
        assertThat(preview.diagnostics()).isEmpty();
        assertThat(preview.regionResults().get("sales_region").rows())
                .extracting(ReportRepeatRowResult::rowKey)
                .containsExactly(ReportScalar.text("s1"), ReportScalar.text("s2"));
        assertThat(preview.regionResults().get("sales_region").regionAggregates())
                .containsEntry("grand_total", ReportScalar.number("15.50"));
        assertThat(preview.regionResults().get("sales_region").rows())
                .extracting(row -> row.calculatedCells().get("converted_amount"))
                .containsExactly(ReportScalar.number("20.00"), ReportScalar.number("16.50"));
        assertThat(count("report_execution")).isEqualTo(executionRowsBefore);
        assertThat(count("report_result_snapshot")).isEqualTo(snapshotRowsBefore);

        ReportVersion published = definitionService.publish(context,
                new ReportDefinitionApplicationService.PublishReportCommand(
                        definition.id(), validated.versionNo()));
        assertPinnedDatasetDependency(context, published, sales.version());
        assertThat(published.compiledPlanDigest()).hasSize(64);
        assertThat(published.definitionContentDigest()).hasSize(64);
        assertThat(dependencyRepository.findByVersion(APP_ID, published.id()))
                .containsExactlyInAnyOrder(
                        datasetDependency(sales.version()),
                        datasetDependency(products.version()),
                        new ReportDependency(
                                ReportDependencyType.REPORT_FUNCTION,
                                "ROUND", null, "v1", ROUND_FUNCTION_DIGEST));

        ReportExecution first = executionService.submit(context,
                new ReportExecutionApplicationService.SubmitReportCommand(
                        definition.code(), null, Map.of(), "task16-idempotency", ReportTriggerType.API));
        ReportExecution second = executionService.submit(context,
                new ReportExecutionApplicationService.SubmitReportCommand(
                        definition.code(), null, Map.of(), "task16-idempotency", ReportTriggerType.API));
        assertThat(second.id()).isEqualTo(first.id());
        assertThat(second.asyncJobId()).isEqualTo(first.asyncJobId());
        assertThat(countWhere("report_execution", "id = " + first.id())).isEqualTo(1);
        assertThat(countWhere("async_job", "job_id = " + first.asyncJobId())).isEqualTo(1);

        AsyncJob job = asyncJobRepository.findById(TENANT_ID, APP_ID, first.asyncJobId()).orElseThrow();
        AsyncJobResult handled = executionHandler.handle(job);
        assertThat(handled.succeeded())
                .withFailMessage("worker result: %s", handled)
                .isTrue();
        ReportExecution succeeded = executionService.get(context, first.id());
        assertThat(succeeded.status()).isEqualTo(ReportExecutionStatus.SUCCEEDED);
        ReportResultSnapshot snapshot = snapshotService.get(context, succeeded.snapshotId());
        assertThat(snapshot.manifest().compiledPlanDigest()).isEqualTo(published.compiledPlanDigest());
        assertThat(snapshot.manifest().datasetExecutionStamps()).containsExactlyInAnyOrderEntriesOf(Map.of(
                "sales", queryPort.expectedStamp(context, SALES_QUERY_VERSION_ID).digest(),
                "products", queryPort.expectedStamp(context, PRODUCTS_QUERY_VERSION_ID).digest()));
        byte[] expectedPayload = canonicalJson.write(snapshot.payload()).getBytes(StandardCharsets.UTF_8);
        assertThat(snapshot.payloadDigest()).isEqualTo(sha256(expectedPayload));
        assertThat(snapshot.encodedPayloadBytes()).isEqualTo(expectedPayload.length);
        assertThat(snapshot.payload().regionResults().get("sales_region").regionAggregates())
                .containsEntry("grand_total", ReportScalar.number("15.50"));
        List<ReportRepeatRowResult> persistedRows = snapshot.payload().regionResults()
                .get("sales_region").rows();
        assertThat(number(persistedRows.get(0), "converted_amount"))
                .isEqualByComparingTo(new BigDecimal("20.00"));
        assertThat(number(persistedRows.get(1), "converted_amount"))
                .isEqualByComparingTo(new BigDecimal("16.50"));

        ReportSlotPage tablePage = snapshotService.pageTableSlot(
                context, snapshot.id(), "sales_table", 1, 100);
        assertThat(tablePage.total()).isEqualTo(2);
        assertThat(tablePage.items()).allSatisfy(item -> assertThat(item)
                .isInstanceOf(ReportRepeatRowResult.class));
        assertThat(tablePage.items().stream().map(ReportRepeatRowResult.class::cast)
                .map(ReportRepeatRowResult::rowKey).toList())
                .containsExactly(ReportScalar.text("s1"), ReportScalar.text("s2"));

        ReportDefinition publishedDefinition = definitionService.get(context, definition.id());
        ReportVersion movedDraft = definitionService.createDraft(context,
                new ReportDefinitionApplicationService.CreateDraftCommand(
                        definition.id(), published.id(), publishedDefinition.versionNo()));
        movedDraft = definitionService.saveDraft(context,
                new ReportDefinitionApplicationService.SaveDraftCommand(
                        definition.id(), movedDraft.id(), movedDraft.versionNo(),
                        semanticPayload(sales.version().versionId(), products.version().versionId(), 9)));
        ReportVersion movedValidated = definitionService.validate(context,
                new ReportDefinitionApplicationService.ValidateReportCommand(
                        definition.id(), movedDraft.id(), movedDraft.versionNo()));
        ReportPreviewResult movedPreview = previewService.preview(context,
                new ReportPreviewApplicationService.PreviewReportCommand(
                        definition.id(), movedValidated.versionNo(), Map.of()));
        assertThat(movedPreview.cellValues()).isEqualTo(snapshot.payload().cellValues());
        assertThat(movedPreview.regionResults()).isEqualTo(snapshot.payload().regionResults());
    }

    @Test
    void duplicateUniqueLookupKeyFailsWithoutCreatingSnapshot() {
        SecurityContext context = reportingAdmin();
        queryPort.register(SALES_QUERY_VERSION_ID, SALES_SCHEMA, List.of(
                row("id", "s1", "region", "HK", "product_id", "p1", "amount", "10.00")));
        queryPort.register(PRODUCTS_QUERY_VERSION_ID, PRODUCTS_SCHEMA, List.of(
                row("id", "r1", "product_id", "p1", "rate", "2.00")));
        PublishedDataset sales = publishDataset(context, "T16_FAIL_SALES", SALES_QUERY_VERSION_ID, 100);
        PublishedDataset products = publishDataset(
                context, "T16_FAIL_PRODUCTS", PRODUCTS_QUERY_VERSION_ID, 100);
        ReportDefinition definition = definitionService.create(context,
                new ReportDefinitionApplicationService.CreateReportCommand(
                        "task16_lookup_failure", "Task 16 lookup failure",
                        "Duplicate lookup keys must fail", semanticPayload(
                        sales.version().versionId(), products.version().versionId(), 0)));
        ReportVersion draft = definitionService.currentDraft(context, definition.id());
        ReportVersion validated = definitionService.validate(context,
                new ReportDefinitionApplicationService.ValidateReportCommand(
                        definition.id(), draft.id(), draft.versionNo()));
        ReportVersion published = definitionService.publish(context,
                new ReportDefinitionApplicationService.PublishReportCommand(
                        definition.id(), validated.versionNo()));

        queryPort.register(PRODUCTS_QUERY_VERSION_ID, PRODUCTS_SCHEMA, List.of(
                row("id", "r1", "product_id", "p1", "rate", "2.00"),
                row("id", "r2", "product_id", "p1", "rate", "3.00")));
        long snapshotsBefore = count("report_result_snapshot");
        ReportExecution submitted = executionService.submit(context,
                new ReportExecutionApplicationService.SubmitReportCommand(
                        definition.code(), null, Map.of(),
                        "duplicate-lookup", ReportTriggerType.API));
        assertThat(submitted.reportVersionId()).isEqualTo(published.id());
        assertThat(submitted.routeBindingId()).isPositive();
        AsyncJob job = asyncJobRepository.findById(
                TENANT_ID, APP_ID, submitted.asyncJobId()).orElseThrow();

        AsyncJobResult handled = executionHandler.handle(job);

        assertThat(handled.succeeded()).isFalse();
        assertThat(handled.errorMessage()).isEqualTo("REPORT_LOOKUP_DUPLICATE_KEY");
        assertThat(count("report_result_snapshot")).isEqualTo(snapshotsBefore);
    }

    @Test
    void reportPublicationPinsValidatedBiVersionBeforeWaitingRepublishAdvances() throws Exception {
        SecurityContext context = reportingAdmin();
        Long firstQueryVersionId = 916101L;
        Long secondQueryVersionId = 916102L;
        queryPort.register(firstQueryVersionId, REPEAT_SCHEMA, List.of(
                row("id", "row-1", "amount", "10.00")));
        PublishedDataset first = publishDataset(
                context, "T16_PUBLICATION_LOCK", firstQueryVersionId, 10_000);
        ReportDefinition definition = definitionService.create(context,
                new ReportDefinitionApplicationService.CreateReportCommand(
                        "task16_publication_lock", "Task 16 publication lock",
                        "Publication lock ordering", repeatPayload(first.version().versionId())));
        ReportVersion reportDraft = definitionService.currentDraft(context, definition.id());
        reportDraft = definitionService.validate(context,
                new ReportDefinitionApplicationService.ValidateReportCommand(
                        definition.id(), reportDraft.id(), reportDraft.versionNo()));

        queryPort.register(secondQueryVersionId, REPEAT_SCHEMA, List.of(
                row("id", "row-2", "amount", "20.00")));
        BiDatasetVersion nextDraft = datasetService.createDraft(context, first.dataset().id());
        nextDraft = datasetService.updateDraft(context,
                new BiDatasetApplicationService.UpdateDraftCommand(
                        nextDraft.versionId(), nextDraft.versionNo(), secondQueryVersionId,
                        List.of(), 10_000, 30, 180));
        datasetService.validate(context, nextDraft.versionId(), nextDraft.versionNo());
        nextDraft = datasetService.getVersion(context, nextDraft.versionId());

        jdbcTemplate.execute("""
                create or replace function task16_report_dependency_gate()
                returns trigger language plpgsql as $$
                begin
                    perform pg_advisory_lock(91616);
                    perform pg_advisory_unlock(91616);
                    return new;
                end
                $$
                """);
        jdbcTemplate.execute("""
                create trigger task16_report_dependency_gate
                before insert on report_version_dependency
                for each row execute function task16_report_dependency_gate()
                """);

        try (Connection gate = dataSource.getConnection();
             ExecutorService executor = Executors.newFixedThreadPool(2)) {
            execute(gate, "select pg_advisory_lock(91616)");
            ReportVersion validatedReport = reportDraft;
            BiDatasetVersion validatedDataset = nextDraft;
            Future<ReportVersion> reportPublish = executor.submit(() -> definitionService.publish(
                    context, new ReportDefinitionApplicationService.PublishReportCommand(
                            definition.id(), validatedReport.versionNo())));
            int reportPublisherPid = awaitAdvisoryWaiter();
            Future<BiDatasetVersion> datasetPublish = executor.submit(() -> datasetService.publish(
                    context, validatedDataset.versionId(), validatedDataset.versionNo(),
                    first.dataset().versionNo()));
            int datasetPublisherPid = awaitBlockedBy(reportPublisherPid);
            assertThat(datasetPublisherPid).isNotEqualTo(reportPublisherPid);

            execute(gate, "select pg_advisory_unlock(91616)");
            ReportVersion publishedReport = reportPublish.get(10, TimeUnit.SECONDS);
            BiDatasetVersion publishedDataset = datasetPublish.get(10, TimeUnit.SECONDS);

            assertThat(dependencyRepository.findByVersion(APP_ID, publishedReport.id()))
                    .filteredOn(value -> value.dependencyType()
                            == ReportDependencyType.BI_DATASET_VERSION)
                    .extracting(ReportDependency::resourceId)
                    .containsExactly(first.version().versionId());
            assertThat(publishedDataset.versionId()).isEqualTo(validatedDataset.versionId());
            assertThat(datasetService.get(context, first.dataset().id()).currentPublishedVersionId())
                    .isEqualTo(publishedDataset.versionId());
        } finally {
            jdbcTemplate.execute("drop trigger if exists task16_report_dependency_gate "
                    + "on report_version_dependency");
            jdbcTemplate.execute("drop function if exists task16_report_dependency_gate()");
        }
    }

    @ParameterizedTest(name = "RepeatRegion persists {0} rows")
    @ValueSource(ints = {0, 1, 10_000})
    void repeatRegionPersistsDeterministicBoundaryRowsAndDigest(int rowCount) {
        SecurityContext context = reportingAdmin();
        Long queryVersionId = 917000L + rowCount;
        List<BiDatasetRow> sourceRows = repeatRows(rowCount);
        queryPort.register(queryVersionId, REPEAT_SCHEMA, sourceRows);
        assertThat(queryPort.listCatalog(context)).hasSize(1);
        PublishedDataset dataset = publishDataset(
                context, "T16_REPEAT_" + rowCount, queryVersionId, 10_000);
        ReportDefinitionPayload payload = repeatPayload(dataset.version().versionId());
        ReportDefinition definition = definitionService.create(context,
                new ReportDefinitionApplicationService.CreateReportCommand(
                        "task16_repeat_" + rowCount,
                        "Task 16 Repeat " + rowCount,
                        "Task 16 RepeatRegion acceptance",
                        payload));
        ReportVersion draft = definitionService.currentDraft(context, definition.id());
        ReportVersion validated = definitionService.validate(context,
                new ReportDefinitionApplicationService.ValidateReportCommand(
                        definition.id(), draft.id(), draft.versionNo()));
        assertThat(validated.validation().successful())
                .withFailMessage("validation issues: %s", validated.validation().issues())
                .isTrue();
        ReportVersion published = definitionService.publish(context,
                new ReportDefinitionApplicationService.PublishReportCommand(
                        definition.id(), validated.versionNo()));
        assertPinnedDatasetDependency(context, published, dataset.version());

        long startedNanos = System.nanoTime();
        ReportExecution submitted = executionService.submit(context,
                new ReportExecutionApplicationService.SubmitReportCommand(
                        definition.code(), null, Map.of(),
                        "repeat-" + rowCount, ReportTriggerType.MANUAL));
        assertThat(submitted.reportVersionId()).isEqualTo(published.id());
        assertThat(submitted.routeBindingId()).isPositive();
        AsyncJob job = asyncJobRepository.findById(
                TENANT_ID, APP_ID, submitted.asyncJobId()).orElseThrow();
        AsyncJobResult handled = executionHandler.handle(job);
        long elapsedMillis = (System.nanoTime() - startedNanos) / 1_000_000L;

        assertThat(handled.succeeded())
                .withFailMessage("worker result: %s", handled)
                .isTrue();
        ReportExecution succeeded = executionService.get(context, submitted.id());
        ReportResultSnapshot snapshot = snapshotService.get(context, succeeded.snapshotId());
        assertThat(snapshot.manifest().repeatRegionRowCounts())
                .containsEntry("repeat_region", (long) rowCount);
        assertThat(snapshot.payloadDigest()).hasSize(64);
        ReportSlotPage firstPage = snapshotService.pageTableSlot(
                context, snapshot.id(), "repeat_table", 1, 100);
        assertThat(firstPage.total()).isEqualTo(rowCount);
        if (rowCount > 0) {
            ReportRepeatRowResult first = (ReportRepeatRowResult) firstPage.items().getFirst();
            assertThat(first.rowKey()).isEqualTo(ReportScalar.text("row-00000"));
            int lastPageNo = (rowCount + 99) / 100;
            ReportSlotPage lastPage = snapshotService.pageTableSlot(
                    context, snapshot.id(), "repeat_table", lastPageNo, 100);
            ReportRepeatRowResult last = (ReportRepeatRowResult) lastPage.items().getLast();
            assertThat(last.rowKey()).isEqualTo(
                    ReportScalar.text("row-%05d".formatted(rowCount - 1)));
        }
        if (rowCount == 10_000) {
            System.out.printf(
                    "TASK16_REPEAT_10000 elapsedMillis=%d encodedSnapshotBytes=%d payloadDigest=%s%n",
                    elapsedMillis,
                    snapshot.encodedPayloadBytes(),
                    snapshot.payloadDigest());
        }
    }

    private SecurityContext reportingAdmin() {
        if (reportingCaller == null) {
            var authenticated = authenticationService.createSecurityContext(PRINCIPAL_ID, TENANT_ID,
                    registeredApplications.requireAppContext(APP_ID));
            var issued = sessions.create(new io.saasforge.authsession.application.CreateRefreshSessionCommand(authenticated,
                    io.saasforge.authsession.domain.RefreshClientType.ADMIN_WEB, "platform-admin-web", io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()));
            reportingCaller = authenticated.withSessionId(issued.sessionId());
        }
        return reportingCaller;
    }

    private PublishedDataset publishDataset(
            SecurityContext context,
            String code,
            Long queryVersionId,
            int maximumRows
    ) {
        BiDatasetApplicationService.DatasetCreation creation = datasetService.create(
                context,
                new BiDatasetApplicationService.CreateDatasetCommand(
                        code, code, "Task 16 governed dataset", queryVersionId,
                        List.of(), maximumRows, 30, 180));
        datasetService.validate(
                context, creation.draft().versionId(), creation.draft().versionNo());
        BiDatasetVersion validated = datasetService.getVersion(
                context, creation.draft().versionId());
        BiPublishedQuery currentQuery = queryPort.query(queryVersionId);
        assertThat(validated.snapshotsMatch(currentQuery))
                .withFailMessage("dataset=%s%nquery=%s", validated, currentQuery)
                .isTrue();
        BiDatasetVersion published = datasetService.publish(
                context, validated.versionId(), validated.versionNo(),
                creation.dataset().versionNo());
        BiDataset stable = datasetService.get(context, creation.dataset().id());
        datasetService.enable(context, stable.id(), stable.versionNo());
        return new PublishedDataset(datasetService.get(context, stable.id()), published);
    }

    private void assertPinnedDatasetDependency(
            SecurityContext context,
            ReportVersion reportVersion,
            BiDatasetVersion datasetVersion
    ) {
        ReportDependency dependency = dependencyRepository.findByVersion(
                        context.appId(), reportVersion.id()).stream()
                .filter(value -> value.dependencyType() == ReportDependencyType.BI_DATASET_VERSION)
                .findFirst()
                .orElseThrow();
        ReportDatasetContract current = reportBiReadPort.resolveDatasetForCompilation(
                context, datasetVersion.versionId(), ReportDependencyResolutionMode.INSPECT);
        assertThat(dependency.resourceId()).isEqualTo(current.datasetVersionId());
        assertThat(dependency.contentDigest())
                .withFailMessage("dependency=%s%ncurrent=%s", dependency, current)
                .isEqualTo(current.contentDigest());
        assertThat(dependency.version()).isEqualTo(Integer.toString(current.revisionNo()));
    }

    private static ReportDefinitionPayload semanticPayload(
            Long salesDatasetId,
            Long productsDatasetId,
            int coordinateOffset
    ) {
        ReportCellDefinition grandTotal = formulaCell(
                "grand_total", coordinateOffset + 2, 1, ReportValueType.NUMBER,
                new ReportExpression.Aggregate(
                        ReportAggregateOperation.SUM,
                        ReportAggregateScope.CURRENT_REGION,
                        new ReportExpression.RowFieldRef("sales_region", "amount")));
        ReportCellDefinition convertedAmount = formulaCell(
                "converted_amount", coordinateOffset + 2, 0, ReportValueType.NUMBER,
                new ReportExpression.FunctionCall("ROUND", List.of(
                        new ReportExpression.Binary(
                                ReportBinaryOperator.MULTIPLY,
                                new ReportExpression.RowFieldRef("sales_region", "amount"),
                                new ReportExpression.Lookup(
                                        "products", "product_id", "rate",
                                        new ReportExpression.RowFieldRef("sales_region", "product_id"), null)),
                        new ReportExpression.Literal(ReportScalar.number("2")))));
        ReportRepeatRegion region = new ReportRepeatRegion(
                "sales_region", "sales", "sale", "id",
                null, new ReportRepeatBand(coordinateOffset + 2, coordinateOffset + 2),
                null, null, null, null, 100, ReportOverflowPolicy.SHIFT_DOWN);
        return payload(
                List.of(
                        new ReportDatasetBinding(
                                "sales", salesDatasetId, Map.of(),
                                List.of("id", "region", "product_id", "amount"),
                                List.of(new ReportDatasetOrder("id", ReportSortDirection.ASC)),
                                Set.of("id"), 100),
                        new ReportDatasetBinding(
                                "products", productsDatasetId, Map.of(),
                                List.of("id", "product_id", "rate"),
                                List.of(new ReportDatasetOrder("id", ReportSortDirection.ASC)),
                                new LinkedHashSet<>(List.of("id", "product_id")), 100)),
                List.of(grandTotal, convertedAmount),
                List.of(region),
                List.of(new ReportResultSlot(
                                "sales_table", ReportSlotType.TABLE,
                                null, "sales_region", null, null, null, null, null)));
    }

    private static ReportDefinitionPayload repeatPayload(Long datasetId) {
        ReportCellDefinition doubled = formulaCell(
                "doubled_amount", 2, 0, ReportValueType.NUMBER,
                new ReportExpression.Binary(
                        ReportBinaryOperator.MULTIPLY,
                        new ReportExpression.RowFieldRef("repeat_region", "amount"),
                        new ReportExpression.Literal(ReportScalar.number("2"))));
        ReportRepeatRegion region = new ReportRepeatRegion(
                "repeat_region", "rows", "row", "id",
                null, new ReportRepeatBand(2, 2), null,
                null, null, null, 10_000, ReportOverflowPolicy.SHIFT_DOWN);
        return payload(
                List.of(new ReportDatasetBinding(
                        "rows", datasetId, Map.of(),
                        List.of("id", "amount"),
                        List.of(new ReportDatasetOrder("id", ReportSortDirection.ASC)),
                        Set.of("id"), 10_000)),
                List.of(doubled),
                List.of(region),
                List.of(new ReportResultSlot(
                        "repeat_table", ReportSlotType.TABLE,
                        null, "repeat_region", null, null, null, null, null)));
    }

    private static ReportDefinitionPayload payload(
            List<ReportDatasetBinding> datasets,
            List<ReportCellDefinition> cells,
            List<ReportRepeatRegion> regions,
            List<ReportResultSlot> slots
    ) {
        return new ReportDefinitionPayload(
                1,
                "Task 16 Report",
                List.of(),
                datasets,
                new ReportWorkbook(List.of(new ReportSheetDefinition(
                        "sheet", "Sheet", cells, List.of(), regions))),
                slots,
                new ReportPresentation(ReportViewType.WORKBOOK, null),
                ZoneId.of("UTC"),
                Locale.ROOT);
    }

    private static ReportCellDefinition formulaCell(
            String key,
            int row,
            int column,
            ReportValueType type,
            ReportExpression expression
    ) {
        return new ReportCellDefinition(
                key,
                new ReportCellPosition("sheet", row, column),
                ReportCellKind.FORMULA,
                type,
                null,
                null,
                expression,
                new ReportCellStyle(null, null, false, false,
                        null, null, null, null, true));
    }

    private long count(String table) {
        return jdbcTemplate.queryForObject("select count(*) from " + table, Long.class);
    }

    private int awaitAdvisoryWaiter() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            List<Integer> waiters = jdbcTemplate.queryForList(
                    "select pid from pg_locks where locktype = 'advisory' and not granted",
                    Integer.class);
            if (!waiters.isEmpty()) {
                return waiters.getFirst();
            }
            Thread.sleep(20L);
        }
        throw new AssertionError("report publication did not reach the dependency gate");
    }

    private int awaitBlockedBy(int blockerPid) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            List<Integer> waiters = jdbcTemplate.queryForList("""
                    select pid
                    from pg_stat_activity
                    where datname = current_database()
                      and wait_event_type = 'Lock'
                      and ? = any(pg_blocking_pids(pid))
                    """, Integer.class, blockerPid);
            if (!waiters.isEmpty()) {
                return waiters.getFirst();
            }
            Thread.sleep(20L);
        }
        throw new AssertionError("BI publication did not wait on the report publication lock");
    }

    private static void execute(Connection connection, String sql) throws Exception {
        try (var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private long countWhere(String table, String predicate) {
        return jdbcTemplate.queryForObject(
                "select count(*) from " + table + " where " + predicate, Long.class);
    }

    private static List<BiDatasetRow> repeatRows(int rowCount) {
        List<BiDatasetRow> rows = new ArrayList<>(rowCount);
        for (int index = rowCount - 1; index >= 0; index--) {
            rows.add(row("id", "row-%05d".formatted(index),
                    "amount", Integer.toString(index + 1)));
        }
        return rows;
    }

    private static BiDatasetRow row(String... pairs) {
        LinkedHashMap<String, BiScalar> values = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            String key = pairs[index];
            String value = pairs[index + 1];
            BiScalar scalar = switch (key) {
                case "amount", "rate" -> new BiScalar(
                        BiScalarType.DECIMAL, new BigDecimal(value));
                default -> new BiScalar(BiScalarType.STRING, value);
            };
            values.put(key, scalar);
        }
        return new BiDatasetRow(values);
    }

    private static ReportDependency datasetDependency(BiDatasetVersion version) {
        return new ReportDependency(
                ReportDependencyType.BI_DATASET_VERSION,
                version.versionId().toString(), version.versionId(),
                Integer.toString(version.revisionNo()), version.contentDigest());
    }

    private static BigDecimal number(ReportRepeatRowResult row, String cellKey) {
        return ((ReportScalar.NumberValue) row.calculatedCells().get(cellKey)).value();
    }

    private static String sha256(byte[] value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private record PublishedDataset(BiDataset dataset, BiDatasetVersion version) {
    }

    private record QueryFixture(String outputSchema, List<BiDatasetRow> rows) {
        private QueryFixture {
            Objects.requireNonNull(outputSchema, "outputSchema");
            rows = List.copyOf(Objects.requireNonNull(rows, "rows"));
        }
    }

    static final class DeterministicBiQueryPort implements BiDatasetQueryPort {
        @Override
        public void lockPublishedQuery(SecurityContext context, BiPublishedQuery expected) {
            // This fixture has no mutable Query repository; verify its immutable catalog contract.
            if (!listCatalog(context).contains(expected)) throw new IllegalStateException("fixture Query changed");
        }

        @Override
        public void lockSelectedQuery(SecurityContext context, BiPublishedQuery expected,
                io.saasforge.bi.application.common.BiDependencySelection selection) {
            if (selection != io.saasforge.bi.application.common.BiDependencySelection.CURRENT) {
                throw new AssertionError("Native pinned publication is outside this runtime fixture");
            }
            lockPublishedQuery(context, expected);
        }

        @Override
        public BiPublishedQuery resolveSelectedQuery(SecurityContext context, Long versionId,
                io.saasforge.bi.application.common.BiDependencySelection selection) {
            if (selection != io.saasforge.bi.application.common.BiDependencySelection.CURRENT) {
                throw new AssertionError("Native pinned publication is outside this runtime fixture");
            }
            return resolvePublishedQuery(context, versionId);
        }

        @Override
        public BiPublishedQuery resolvePublishedQuery(SecurityContext context, Long versionId) {
            return listCatalog(context).stream()
                    .filter(query -> query.queryVersionId().equals(versionId))
                    .findFirst()
                    .orElseThrow(() -> new BiRuntimeException(
                            "BI_DEPENDENCY_UNAVAILABLE", "Query fixture is missing"));
        }

        @Override
        public BiDatasetExecutionStamp resolveReleaseExecutionStamp(
                SecurityContext context, Long bindingId, Long queryVersionId, boolean validationOnly
        ) {
            throw new AssertionError("Release bindings are outside this fixture");
        }

        @Override
        public BiPublishedQuery resolveInstalledQuery(
                SecurityContext context, io.saasforge.metadata.installation.NativeInstallationReference installation, Long queryVersionId, io.saasforge.metadata.installation.NativeExecutionFence fence
        ) {
            throw new AssertionError("Installed queries are outside this fixture");
        }

        private final Map<Long, QueryFixture> fixtures = new ConcurrentHashMap<>();
        private final Map<Long, AtomicInteger> executions = new ConcurrentHashMap<>();

        @Override
        public List<BiPublishedQuery> listCatalog(SecurityContext context) {
            return fixtures.keySet().stream().sorted().map(this::query).toList();
        }

        @Override
        public BiDatasetExecutionStamp resolveExecutionStamp(
                SecurityContext context,
                Long queryVersionId
        ) {
            requireFixture(queryVersionId);
            return new BiDatasetExecutionStamp(digest(
                    "task16-stamp", context.appId(), context.tenantId(),
                    queryVersionId));
        }

        @Override
        public BiDatasetQueryResult execute(
                SecurityContext context,
                BiDatasetQueryRequest request,
                BiDatasetExecutionStamp expectedStamp
        ) {
            QueryFixture fixture = requireFixture(request.queryVersionId());
            assertThat(expectedStamp).isEqualTo(expectedStamp(context, request.queryVersionId()));
            executions.computeIfAbsent(request.queryVersionId(), ignored -> new AtomicInteger())
                    .incrementAndGet();
            List<String> columns = fixture.rows().isEmpty()
                    ? schemaColumns(fixture.outputSchema())
                    : List.copyOf(fixture.rows().getFirst().values().keySet());
            return new BiDatasetQueryResult(
                    columns,
                    fixture.rows(),
                    Instant.parse("2026-08-22T00:00:00Z"));
        }

        void register(Long queryVersionId, String outputSchema, List<BiDatasetRow> rows) {
            fixtures.put(queryVersionId, new QueryFixture(outputSchema, rows));
        }

        void reset() {
            fixtures.clear();
            executions.clear();
        }

        BiDatasetExecutionStamp expectedStamp(SecurityContext context, Long queryVersionId) {
            return resolveExecutionStamp(context, queryVersionId);
        }

        io.saasforge.dataexchange.application.query.PublishedQueryExecutionStamp nativeExecutionStamp(
                SecurityContext context, Long queryVersionId) {
            assertThat(context.appId()).isEqualTo(APP_ID);
            assertThat(context.tenantId()).isEqualTo(TENANT_ID);
            var query = query(queryVersionId);
            var published = io.saasforge.dataexchange.domain.common.ExchangeVersionStatus.PUBLISHED;
            var shared = io.saasforge.metadata.MetadataScope.APP;
            return io.saasforge.dataexchange.application.query.PublishedQueryExecutionStamp.create(
                    context.appId(), context.tenantId(), query.queryId(), query.queryVersionId(), query.queryVersionDigest(),
                    0, published, null, true, query.dataSourceId(), query.dataSourceVersionId(), query.dataSourceVersionDigest(),
                    0, published, null, true, shared, null, shared, null,
                    921000L + queryVersionId, 0L, query.securityScopeContractDigest(),
                    digest("native-query-scope", context.appId(), context.tenantId(), queryVersionId));
        }

        io.saasforge.dataexchange.domain.query.ExchangeQuery nativeHead(Long queryId) {
            var query = query(queryId - 918000L);
            var at = Instant.parse("2026-08-22T00:00:00Z");
            return new io.saasforge.dataexchange.domain.query.ExchangeQuery(query.queryId(), APP_ID, query.queryCode(), io.saasforge.metadata.MetadataScope.APP, null, query.queryVersionId(), true, at, at, 0);
        }

        private QueryFixture requireFixture(Long queryVersionId) {
            QueryFixture fixture = fixtures.get(queryVersionId);
            if (fixture == null) {
                throw new BiRuntimeException(
                        "BI_DEPENDENCY_UNAVAILABLE", "Task 16 query fixture is missing");
            }
            return fixture;
        }

        private BiPublishedQuery query(Long queryVersionId) {
            QueryFixture fixture = requireFixture(queryVersionId);
            return new BiPublishedQuery(
                    918000L + queryVersionId,
                    "task16_query_" + queryVersionId,
                    queryVersionId,
                    1,
                    digest("query", queryVersionId),
                    919000L + queryVersionId,
                    920000L + queryVersionId,
                    digest("data-source", queryVersionId),
                    "{\"properties\":{},\"type\":\"object\"}",
                    fixture.outputSchema(),
                    10_000,
                    30,
                    "orders",
                    BiDataScopeEnforcement.DATABASE_POLICY,
                    digest("scope", queryVersionId));
        }

        private static List<String> schemaColumns(String schema) {
            if (SALES_SCHEMA.equals(schema)) {
                return List.of("id", "region", "product_id", "amount");
            }
            if (PRODUCTS_SCHEMA.equals(schema)) {
                return List.of("id", "product_id", "rate");
            }
            if (REPEAT_SCHEMA.equals(schema)) {
                return List.of("id", "amount");
            }
            throw new IllegalArgumentException("unknown Task 16 schema");
        }
    }

    private static String digest(Object... values) {
        return BiContentDigest.sha256(values);
    }

    private static final String SALES_SCHEMA = "[{\"name\":\"id\",\"type\":\"string\"},"
            + "{\"name\":\"region\",\"type\":\"string\"},"
            + "{\"name\":\"product_id\",\"type\":\"string\"},"
            + "{\"name\":\"amount\",\"type\":\"decimal\"}]";
    private static final String PRODUCTS_SCHEMA = "[{\"name\":\"id\",\"type\":\"string\"},"
            + "{\"name\":\"product_id\",\"type\":\"string\"},"
            + "{\"name\":\"rate\",\"type\":\"decimal\"}]";
    private static final String REPEAT_SCHEMA = "[{\"name\":\"id\",\"type\":\"string\"},"
            + "{\"name\":\"amount\",\"type\":\"decimal\"}]";

    @TestConfiguration(proxyBeanMethods = false)
    static class AcceptanceConfiguration {

        @Bean
        @Primary
        DeterministicBiQueryPort deterministicBiQueryPort() {
            return new DeterministicBiQueryPort();
        }

        @Bean
        ObjectStoragePort objectStoragePort() {
            return new ObjectStoragePort() {
                @Override
                public PresignedUploadResponse createPresignedUpload(
                        PresignedUploadRequest request
                ) {
                    return new PresignedUploadResponse(
                            URI.create("https://storage.task16/upload"),
                            "PUT",
                            Map.of(),
                            request.expiresAt());
                }

                @Override
                public void putObject(PutObjectRequest request) {
                    // Task 16 reporting acceptance stores snapshots inline.
                }

                @Override
                public GetObjectResponse getObject(String objectKey) {
                    return new GetObjectResponse(
                            objectKey, "application/octet-stream", 0L, null, new byte[0]);
                }

                @Override
                public ObjectMetadata getObjectMetadata(String objectKey) {
                    return new ObjectMetadata(
                            objectKey, "application/octet-stream", 0L, null);
                }

                @Override
                public PresignedAccessResponse createPresignedAccess(
                        PresignedAccessRequest request
                ) {
                    return new PresignedAccessResponse(
                            URI.create("https://storage.task16/download"),
                            "GET",
                            Map.of(),
                            Instant.parse("2026-08-22T00:00:00Z"));
                }

                @Override
                public void deleteObject(String objectKey) {
                    // No-op test storage.
                }
            };
        }
    }
}

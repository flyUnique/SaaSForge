package io.saasforge.app.metadatarelease;

import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import tools.jackson.databind.json.JsonMapper;
import io.saasforge.app.metadatarelease.adapter.ExchangeInstallationReviewAdapter;
import io.saasforge.metadatarelease.core.application.RuntimeImpact;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.security.ExecutionScope;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.bi.application.chart.BiChartApplicationService;
import io.saasforge.bi.application.dashboard.BiDashboardApplicationService;
import io.saasforge.bi.application.dashboard.BiDashboardQueryCommand;
import io.saasforge.bi.application.dashboard.BiWidgetStatus;
import io.saasforge.bi.application.dashboard.PublishedDashboardQueryService;
import io.saasforge.bi.application.dataset.BiDatasetApplicationService;
import io.saasforge.bi.application.dataset.PublishedBiReadService;
import io.saasforge.bi.application.semantic.BiSemanticApplicationService;
import io.saasforge.bi.domain.chart.BiChartDimensionRole;
import io.saasforge.bi.domain.chart.BiChartMetricRole;
import io.saasforge.bi.domain.chart.BiChartStyle;
import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.dashboard.BiDashboardWidget;
import io.saasforge.bi.domain.dashboard.DashboardLayout;
import io.saasforge.bi.domain.semantic.DimensionFilterOperator;
import io.saasforge.bi.domain.semantic.DimensionSemanticType;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.semantic.MetricAggregation;
import io.saasforge.bi.domain.semantic.MetricEmptyValuePolicy;
import io.saasforge.bi.domain.semantic.TemporalSemantics;
import io.saasforge.dataexchange.application.common.ExchangeApprovalService;
import io.saasforge.dataexchange.application.common.VersionView;
import io.saasforge.dataexchange.application.datasource.DataSourceApplicationService;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.query.ExchangeQueryApplicationService;
import io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService;
import io.saasforge.dataexchange.application.query.PublishedQueryExecutionRequest;
import io.saasforge.dataexchange.application.release.ExchangeCandidateReview;
import io.saasforge.dataexchange.application.release.ExchangeInstallationApprovalService;
import io.saasforge.dataexchange.application.template.ExchangeTemplateApplicationService;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.metadatarelease.adapter.async.MetadataReleaseInstallJobHandler;
import io.saasforge.error.ApplicationException;
import io.saasforge.metadatarelease.core.EnvironmentBindingService;
import io.saasforge.metadatarelease.core.ReleasePreflightService;
import io.saasforge.metadatarelease.core.ReleasePromotionService;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Receipt;
import io.saasforge.metadatarelease.core.application.MetadataApplicationService;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.reporting.application.definition.ReportDefinitionApplicationService;
import io.saasforge.reporting.application.execution.ReportExecutionApplicationService;
import io.saasforge.reporting.application.execution.ReportSnapshotApplicationService;
import io.saasforge.reporting.domain.definition.ReportCellDefinition;
import io.saasforge.reporting.domain.definition.ReportCellKind;
import io.saasforge.reporting.domain.definition.ReportCellPosition;
import io.saasforge.reporting.domain.definition.ReportCellStyle;
import io.saasforge.reporting.domain.definition.ReportDatasetBinding;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.definition.ReportSheetDefinition;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.definition.ReportWorkbook;
import io.saasforge.reporting.domain.execution.ReportTriggerType;
import io.saasforge.reporting.domain.formula.ReportExpression;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportValueType;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.awaitility.Awaitility.await;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Two independent PostgreSQL/Boot HTTP environments, ordinary author services, and native execution. */
@Testcontainers
class TwoEnvironmentReportingGraphNativeAcceptanceTest {
    @Container static final PostgreSQLContainer SOURCE = new PostgreSQLContainer("postgres:16-alpine");
    @Container static final PostgreSQLContainer TARGET = new PostgreSQLContainer("postgres:16-alpine");
    private static final Set<String> TYPES = Set.of("EXCHANGE_DATA_SOURCE", "EXCHANGE_QUERY_VERSION", "EXCHANGE_TEMPLATE",
            "BI_DATASET_VERSION", "BI_DIMENSION", "BI_METRIC_VERSION", "BI_CHART", "BI_DASHBOARD", "REPORT_VERSION");
    private static final String SOURCE_CODE = "graph_source";
    private static final String QUERY_CODE = "graph_query";
    private static final String TEMPLATE_CODE = "graph_export";
    private static final int EXPORT_JOB_TIMEOUT_SECONDS = 120;
    private static final String DATASET_CODE = "GRAPH_DATA";
    private static final String DIMENSION_CODE = "REGION";
    private static final String METRIC_CODE = "TOTAL";
    private static final String CHART_CODE = "GRAPH_CHART";
    private static final String DASHBOARD_CODE = "GRAPH_DASHBOARD";
    private static final String REPORT_CODE = "graph_report";

    @Test
    void ordinaryNineTypeGraphTransfersOverHttpPublishesExecutesAndRestoresAcrossTwoAppsAndTenants() {
        try (var fixture = new TwoEnvironmentMetadataReleaseFixture(SOURCE, TARGET,
                List.of(), Map.of("saasforge.ai.enabled", "false"))) {
            assertThat(fixture.source.bean(io.saasforge.dataexchange.application.port.ExportExecutionContextResolver.class))
                    .isInstanceOf(io.saasforge.app.dataexchange.security.IamExportExecutionContextResolver.class);
            assertThat(fixture.target.bean(io.saasforge.dataexchange.adapter.asynctask.DataExchangeExportAsyncJobHandler.class)).isNotNull();
            for (int appIndex : List.of(0, 1)) {
                long sourceApp = appIndex == 0 ? fixture.source.appId : fixture.source.otherAppId;
                long targetApp = appIndex == 0 ? fixture.target.appId : fixture.target.otherAppId;
                String table = "reporting.native_graph_sales_" + appIndex;
                BigDecimal sourceTotal = new BigDecimal(appIndex == 0 ? "100.00" : "200.00");
                BigDecimal targetTotal = new BigDecimal(appIndex == 0 ? "20.00" : "40.00");
                BigDecimal targetOtherTenantTotal = new BigDecimal(appIndex == 0 ? "99.00" : "199.00");
                seedBusinessRows(fixture.source, table, sourceTotal, new BigDecimal("900.00"));
                seedBusinessRows(fixture.target, table, targetTotal, targetOtherTenantTotal);
                var sourceConnection = ordinaryConnection(fixture.source, SOURCE, sourceApp, table, false);
                var deployedTarget = ordinaryConnection(fixture.target, TARGET, targetApp, table, true);
                var graph = ordinaryGraph(fixture.source, sourceApp, table, sourceConnection.versionId());
                assertRuntime(fixture.source, sourceApp, fixture.source.tenantA, graph.versions(), sourceTotal,
                        "source:" + appIndex);

                String operation = "reporting-native-graph:" + appIndex;
                var promoted = fixture.promote(graph.roots(), operation, sourceApp, targetApp);
                var bundle = fixture.source.bean(ReleasePromotionService.class)
                        .getBundle(fixture.source.access(sourceApp, 1L), promoted.sourceBundleId());
                assertThat(bundle.artifacts()).hasSize(9);
                assertThat(bundle.artifacts()).extracting(artifact -> artifact.ref().key().resourceType())
                        .containsExactlyInAnyOrderElementsOf(TYPES);
                assertThat(bundle.roots()).hasSize(3);
                assertThat(bundle.artifacts()).allSatisfy(artifact -> {
                    assertThat(artifact.ref().key().appCode()).isEqualTo(fixture.source.caller(sourceApp, 1L).appCode());
                    assertThat(artifact.ref().key().metadataScope()).isEqualTo("APP");
                    assertThat(artifact.payloadJson()).doesNotContain("\"credentialEnvelope\"", "\"connectionConfigJson\"",
                            "\"password\"", "\"ciphertext\"", "\"configRef\"");
                });
                Long installation = fixture.bindAll(promoted, sourceApp, targetApp);
                assertThat(fixture.target.bean(EnvironmentBindingService.class).bindings(fixture.target.access(targetApp, 1L), installation))
                        .singleElement().satisfies(binding -> {
                            assertThat(binding.value())
                                    .isEqualTo(new BindingValue.DataSource(deployedTarget.versionId(), deployedTarget.configurationId()));
                        });
                assertThat(fixture.target.prepare(installation, targetApp)).isEqualTo(InstallationState.APPROVAL_REQUIRED);
                assertOwnedReviews(fixture.target, targetApp, installation);
                assertThat(resumePreparation(fixture.target, targetApp, installation, operation + ":reviewed"))
                        .isEqualTo(InstallationState.READY);
                var preview = fixture.target.bean(io.saasforge.metadatarelease.core.application.MetadataApplicationService.class)
                        .previewApply(fixture.target.access(targetApp, 1L), installation);
                assertImpact(preview, "BI_CHART", RuntimeImpact.Field.ENABLED, false, true);
                assertImpact(preview, "BI_DASHBOARD", RuntimeImpact.Field.ENABLED, false, true);
                assertImpact(preview, "BI_DASHBOARD", RuntimeImpact.Field.DEFAULT_NAVIGATION, false, true);
                assertImpact(preview, "REPORT_VERSION", RuntimeImpact.Field.ENABLED, false, true);
                var applied = fixture.target.apply(installation, operation + ":apply", targetApp);
                var nativeVersions = nativeVersions(applied);
                assertThat(nativeVersions.keySet()).containsExactlyInAnyOrderElementsOf(TYPES);
                assertThat(applied.items()).allSatisfy(item -> {
                    assertThat(item.nativeVersion().key().owner().appId()).isEqualTo(targetApp);
                    assertThat(item.nativeVersion().key().owner().scope()).isEqualTo(io.saasforge.metadata.MetadataScope.APP);
                    assertThat(item.nativeVersion().versionId()).isPositive()
                            .isNotEqualTo(graph.versions().get(item.plan().key().resourceType()).versionId());
                });
                assertThat(nativeVersions.get("EXCHANGE_DATA_SOURCE").resourceId()).isEqualTo(deployedTarget.resourceId());
                assertRuntime(fixture.target, targetApp, fixture.target.tenantA, nativeVersions, targetTotal, operation + ":tenant-a");
                assertRuntime(fixture.target, targetApp, fixture.target.tenantB, nativeVersions, targetOtherTenantTotal, operation + ":tenant-b");
                long otherTargetApp = appIndex == 0 ? fixture.target.otherAppId : fixture.target.appId;
                assertThatThrownBy(() -> fixture.target.bean(PublishedExchangeQueryReadService.class).resolveExecutionStamp(
                        fixture.target.caller(otherTargetApp, fixture.target.tenantA), nativeVersions.get("EXCHANGE_QUERY_VERSION").versionId()));
                assertThatThrownBy(() -> fixture.target.bean(PublishedBiReadService.class).loadPinnedDataset(
                        fixture.target.caller(otherTargetApp, fixture.target.tenantA), nativeVersions.get("BI_DATASET_VERSION").versionId(), Map.of(), true));

                var revertPreview = fixture.target.bean(io.saasforge.metadatarelease.core.application.MetadataApplicationService.class)
                        .previewRevert(fixture.target.access(targetApp, 1L), applied.id());
                assertImpact(revertPreview, "BI_CHART", RuntimeImpact.Field.ENABLED, true, false);
                assertImpact(revertPreview, "BI_DASHBOARD", RuntimeImpact.Field.ENABLED, true, false);
                assertImpact(revertPreview, "BI_DASHBOARD", RuntimeImpact.Field.DEFAULT_NAVIGATION, true, false);
                assertImpact(revertPreview, "REPORT_VERSION", RuntimeImpact.Field.ENABLED, true, false);
                var reverted = fixture.target.restore(applied, operation + ":restore", targetApp);
                assertThat(reverted.revertsApplicationId()).isEqualTo(applied.id());
                assertRestored(fixture.target, targetApp, deployedTarget, nativeVersions);
                assertThatThrownBy(() -> fixture.target.bean(PublishedExchangeQueryReadService.class).resolveExecutionStamp(
                        fixture.target.caller(targetApp, fixture.target.tenantA), nativeVersions.get("EXCHANGE_QUERY_VERSION").versionId()));
                assertThatThrownBy(() -> fixture.target.bean(PublishedDashboardQueryService.class).query(
                        fixture.target.caller(targetApp, fixture.target.tenantA), dashboardQuery()));
                assertRuntime(fixture.source, sourceApp, fixture.source.tenantA, graph.versions(), sourceTotal,
                        operation + ":source-after-target-restore");
                if (appIndex == 1) assertDisabledInstalledIntent(fixture, sourceApp, targetApp, graph, operation);

            }
        }
    }

    @Test
    void threeTenantExchangeTypesPublishExecuteAndRestoreInTwoAppsAndTwoOwners() {
        try (var sourceDb = new PostgreSQLContainer("postgres:16-alpine");
             var targetDb = new PostgreSQLContainer("postgres:16-alpine")) {
            sourceDb.start(); targetDb.start();
            try (var fixture = new TwoEnvironmentMetadataReleaseFixture(sourceDb, targetDb,
                    List.of(), Map.of("saasforge.ai.enabled", "false"))) {
            for (int appIndex : List.of(0, 1)) {
                long sourceApp = appIndex == 0 ? fixture.source.appId : fixture.source.otherAppId;
                long targetApp = appIndex == 0 ? fixture.target.appId : fixture.target.otherAppId;
                String table = "reporting.tenant_exchange_" + appIndex;
                seedBusinessRows(fixture.source, table, new BigDecimal("100.00"), new BigDecimal("200.00"));
                seedBusinessRows(fixture.target, table, new BigDecimal("20.00"), new BigDecimal("40.00"));
                for (int ownerIndex : List.of(0, 1)) {
                    long sourceTenant = ownerIndex == 0 ? fixture.source.tenantA : fixture.source.tenantB;
                    long targetTenant = ownerIndex == 0 ? fixture.target.tenantA : fixture.target.tenantB;
                    var source = ordinaryScopedConnection(fixture.source, sourceDb, sourceApp, sourceTenant,
                            MetadataScope.TENANT, table, false);
                    var baseline = ordinaryScopedConnection(fixture.target, targetDb, targetApp, targetTenant,
                            MetadataScope.TENANT, table, true);
                    var caller = fixture.source.caller(sourceApp, sourceTenant);
                    var sourceGraph = ordinaryExchange(fixture.source, caller, MetadataScope.TENANT, table, source.versionId());
                    var root = new ExportRequest(new ArtifactKey("EXCHANGE_TEMPLATE", "TENANT", caller.appCode(),
                            caller.tenantContext().tenantCode(), TEMPLATE_CODE), sourceGraph.templateVersion().versionId(), "tenant-template");
                    String operation = "tenant-exchange:" + appIndex + ":" + ownerIndex;
                    var promoted = fixture.promote(List.of(root), operation, sourceApp, targetApp);
                    var bundle = fixture.source.bean(ReleasePromotionService.class).getBundle(fixture.source.access(sourceApp, sourceTenant), promoted.sourceBundleId());
                    assertThat(bundle.artifacts()).hasSize(3).allSatisfy(artifact -> {
                        assertThat(artifact.ref().key().metadataScope()).isEqualTo("TENANT");
                        assertThat(artifact.ref().key().tenantCode()).isEqualTo(caller.tenantContext().tenantCode());
                    });
                    Long installation = fixture.bindAll(promoted, sourceApp, targetApp);
                    assertThat(fixture.target.prepare(installation, targetApp)).isEqualTo(InstallationState.APPROVAL_REQUIRED);
                    assertOwnedReviews(fixture.target, targetApp, installation);
                    assertThat(resumePreparation(fixture.target, targetApp, installation, operation + ":reviewed")).isEqualTo(InstallationState.READY);
                    var applied = fixture.target.apply(installation, operation + ":apply", targetApp);
                    var versions = nativeVersions(applied);
                    assertThat(applied.items()).hasSize(3).allSatisfy(item -> {
                        assertThat(item.nativeVersion().key().owner().scope()).isEqualTo(io.saasforge.metadata.MetadataScope.TENANT);
                        assertThat(item.nativeVersion().key().owner().tenantId()).isEqualTo(targetTenant).isNotEqualTo(sourceTenant);
                    });
                    assertTemplateExport(fixture.target, targetApp, targetTenant, versions.get("EXCHANGE_TEMPLATE").versionId(),
                            new BigDecimal(ownerIndex == 0 ? "20.00" : "40.00"), operation);
                    long otherTenant = ownerIndex == 0 ? fixture.target.tenantB : fixture.target.tenantA;
                    assertThatThrownBy(() -> fixture.target.bean(PublishedExchangeQueryReadService.class).resolveExecutionStamp(
                            fixture.target.caller(targetApp, otherTenant), versions.get("EXCHANGE_QUERY_VERSION").versionId()))
                            .isInstanceOf(RuntimeException.class);
                    fixture.target.restore(applied, operation + ":restore", targetApp);
                    assertThat(fixture.target.bean(DataSourceApplicationService.class).get(fixture.target.caller(targetApp, targetTenant), baseline.resourceId())
                            .currentPublishedVersionId()).isEqualTo(baseline.versionId());
                    assertTemplateExport(fixture.source, sourceApp, sourceTenant, sourceGraph.templateVersion().versionId(),
                            new BigDecimal(ownerIndex == 0 ? "100.00" : "200.00"), operation + ":source");
                }
            }
        }
    }
    }

    @Test
    void sameBatchExclusionStillRejectsOutsidePublishedDimensionChartAndDashboardReferences() {
        // This negative case owns fresh independent stores; it never clears external references to obtain a green restore.
        try (var sourceDb = new PostgreSQLContainer("postgres:16-alpine");
             var targetDb = new PostgreSQLContainer("postgres:16-alpine")) {
            sourceDb.start();
            targetDb.start();
            try (var fixture = new TwoEnvironmentMetadataReleaseFixture(sourceDb, targetDb,
                    List.of(), Map.of("saasforge.ai.enabled", "false"))) {
                String table = "reporting.native_reference_guard";
                seedBusinessRows(fixture.source, table, new BigDecimal("100.00"), new BigDecimal("200.00"));
                seedBusinessRows(fixture.target, table, new BigDecimal("20.00"), new BigDecimal("40.00"));
                var sourceConnection = ordinaryConnection(fixture.source, sourceDb, fixture.source.appId, table, false);
                ordinaryConnection(fixture.target, targetDb, fixture.target.appId, table, true);
                var graph = ordinaryGraph(fixture.source, fixture.source.appId, table, sourceConnection.versionId());
                var promoted = fixture.promote(graph.roots(), "reporting-external-reference-guard");
                Long installation = fixture.bindAll(promoted, fixture.source.appId, fixture.target.appId);
                assertThat(fixture.target.prepare(installation)).isEqualTo(InstallationState.APPROVAL_REQUIRED);
                assertOwnedReviews(fixture.target, fixture.target.appId, installation);
                assertThat(resumePreparation(fixture.target, fixture.target.appId, installation, "guard:reviewed")).isEqualTo(InstallationState.READY);
                var applied = fixture.target.apply(installation, "guard:apply");
                var versions = nativeVersions(applied);
                var external = ordinaryExternalReferences(fixture.target, versions);
                assertThatThrownBy(() -> fixture.target.bean(MetadataApplicationService.class)
                        .previewRevert(fixture.target.access(fixture.target.appId, 1L), applied.id()))
                        .isInstanceOf(ApplicationException.class).satisfies(failure -> {
                            var conflict = (ApplicationException) failure;
                            assertThat(conflict.errorCode()).isEqualTo("METADATA_APPLICATION_REFERENCED");
                            @SuppressWarnings("unchecked")
                            var references = (List<Map<String, Object>>) conflict.details().get("references");
                            assertThat(references).extracting(reference -> reference.get("type") + ":" + reference.get("id"))
                                    .containsExactlyInAnyOrder("DIMENSION:" + external.get("DIMENSION"),
                                            "CHART:" + external.get("CHART"), "DASHBOARD:" + external.get("DASHBOARD"));
                        });
                versions.forEach((type, selected) -> assertThat(selected.versionId()).isPositive());
            }
        }
    }

    private static Map<String, Long> ordinaryExternalReferences(TwoEnvironmentMetadataReleaseFixture.Environment environment,
            Map<String, VersionIds> versions) {
        var context = environment.caller(environment.appId, 1L);
        var semantics = environment.bean(BiSemanticApplicationService.class);
        var dimension = semantics.createDimension(context, new BiSemanticApplicationService.CreateDimensionCommand(
                "OUTSIDE_DIMENSION", "Outside dimension", null, versions.get("BI_DATASET_VERSION").resourceId(), "region",
                DimensionValueType.STRING, DimensionSemanticType.CATEGORY, List.of(), null, TemporalSemantics.ISO_V1,
                List.of(DimensionFilterOperator.EQ, DimensionFilterOperator.IN, DimensionFilterOperator.IS_NULL), null, null, "ASC"));
        assertThat(semantics.validateDimension(context, dimension.draft().versionId(), dimension.draft().versionNo()).valid()).isTrue();
        var validatedDimension = semantics.getDimensionVersion(context, dimension.draft().versionId());
        semantics.publishDimension(context, validatedDimension.versionId(), validatedDimension.versionNo(), dimension.dimension().versionNo());
        semantics.enableDimension(context, dimension.dimension().id(), semantics.getDimension(context, dimension.dimension().id()).versionNo());
        var charts = environment.bean(BiChartApplicationService.class);
        var chart = charts.create(context, new BiChartApplicationService.CreateCommand("OUTSIDE_CHART", "Outside chart", null,
                versions.get("BI_DATASET_VERSION").versionId(), BiChartType.BAR,
                List.of(new BiChartApplicationService.DimensionBindingCommand(versions.get("BI_DIMENSION").versionId(), BiChartDimensionRole.CATEGORY, null)),
                List.of(new BiChartApplicationService.MetricBindingCommand(versions.get("BI_METRIC_VERSION").versionId(), BiChartMetricRole.VALUE)),
                null, 10, new BiChartStyle(true, true, false, List.of("#112233"), 2)));
        assertThat(charts.validate(context, new BiChartApplicationService.ValidateCommand(chart.draft().versionId(), chart.draft().versionNo())).valid()).isTrue();
        var validatedChart = charts.getVersion(context, chart.draft().versionId());
        charts.publish(context, new BiChartApplicationService.PublishCommand(validatedChart.versionId(), validatedChart.versionNo(), chart.chart().versionNo()));
        charts.enable(context, chart.chart().id(), charts.get(context, chart.chart().id()).versionNo());
        var dashboards = environment.bean(BiDashboardApplicationService.class);
        var dashboard = dashboards.create(context, new BiDashboardApplicationService.CreateCommand("OUTSIDE_DASHBOARD", "Outside dashboard", null,
                "Outside dashboard", null, null, null, DashboardLayout.standard(),
                List.of(new BiDashboardWidget("outside-sales", versions.get("BI_CHART").versionId(), 0, 0, 12, 6, 1, 1, null, true, null)), List.of(), List.of()));
        assertThat(dashboards.validate(context, new BiDashboardApplicationService.ValidateCommand(dashboard.draft().versionId(), dashboard.draft().versionNo())).valid()).isTrue();
        var validatedDashboard = dashboards.getVersion(context, dashboard.draft().versionId());
        dashboards.publish(context, new BiDashboardApplicationService.PublishCommand(validatedDashboard.versionId(), validatedDashboard.versionNo(), dashboard.dashboard().versionNo()));
        dashboards.enable(context, dashboard.dashboard().id(), dashboards.get(context, dashboard.dashboard().id()).versionNo());
        return Map.of("DIMENSION", dimension.dimension().id(), "CHART", chart.chart().id(), "DASHBOARD", dashboard.dashboard().id());
    }

    private static Connection ordinaryConnection(TwoEnvironmentMetadataReleaseFixture.Environment environment,
            PostgreSQLContainer database, long appId, String table, boolean deploymentBaseline) {
        return ordinaryScopedConnection(environment, database, appId, 1L, MetadataScope.APP, table, deploymentBaseline);
    }

    private static Connection ordinaryScopedConnection(TwoEnvironmentMetadataReleaseFixture.Environment environment,
            PostgreSQLContainer database, long appId, long tenantId, MetadataScope scope,
            String table, boolean deploymentBaseline) {
        var context = environment.caller(appId, tenantId);
        var author = environment.bean(DataSourceApplicationService.class);
        var source = author.create(context, new DataSourceApplicationService.CreateDataSourceCommand(
                SOURCE_CODE, scope));
        // The installed policy deliberately narrows this real deployment baseline, exercising REPLACE and restoration.
        String policy = "{\"schemas\":[\"reporting\"],\"tables\":[\"" + table + "\""
                + (deploymentBaseline ? ",\"reporting.deployment_probe\"" : "") + "]}";
        var owner = new CredentialScope(scope, appId, scope == MetadataScope.APP ? null : tenantId);
        var credential = environment.bean(CredentialManagementService.class).create(context,
                new CreateCredentialCommand(owner, "graph-jdbc-" + source.dataSourceId(), "Native graph JDBC",
                        new CredentialMaterial.UsernamePassword(database.getUsername(), database.getPassword()), null));
        String connection = new JsonMapper().writeValueAsString(Map.of("host", database.getHost(),
                "port", database.getMappedPort(5432), "database", database.getDatabaseName(), "sslMode", "DISABLE"));
        var version = author.createDraft(context, source.dataSourceId(), new DataSourceApplicationService.CreateDataSourceDraft(
                "POSTGRESQL", CredentialMode.MANAGED, null, null, connection, policy, TenantIsolationMode.SQL_GUARD), credential.id());
        publishExchange(environment, context, version);
        author.setEnabled(context, source.dataSourceId(), true);
        if (scope == MetadataScope.APP) {
            for (long grantedTenant : List.of(1L, environment.tenantA, environment.tenantB))
                author.grantPlatformDataSource(context, source.dataSourceId(), grantedTenant);
        }
        Long configuration = environment.bean(DataSourceConfigurationRevisionService.class).capture(context, version.versionId());
        return new Connection(source.dataSourceId(), version.versionId(), configuration);
    }

    private static ExchangeSources ordinaryExchange(TwoEnvironmentMetadataReleaseFixture.Environment environment,
            SecurityContext context, MetadataScope scope, String table, Long dataSourceVersionId) {
        var queryAuthor = environment.bean(ExchangeQueryApplicationService.class);
        var query = queryAuthor.create(context, new ExchangeQueryApplicationService.CreateQueryCommand(QUERY_CODE, scope));
        var queryVersion = queryAuthor.createDraft(context, query.queryId(), new ExchangeQueryApplicationService.CreateQueryDraft(
                "select s.region as region, s.amount as amount from " + table
                        + " s where s.tenant_id = :__tenantId and :__allScope = true order by s.amount",
                QueryDataScope.TENANT, dataSourceVersionId, "{\"type\":\"object\",\"properties\":{}}",
                "[{\"name\":\"region\",\"type\":\"string\",\"sensitive\":false},{\"name\":\"amount\",\"type\":\"number\",\"sensitive\":false}]",
                100, 10, new ExchangeQueryApplicationService.SecurityScopeContractDefinition("bi:dataset", 1,
                        QueryScopeEnforcementMode.SQL_GUARD, Set.of(DataScopeType.ALL), List.of(table), Set.of(), "first-phase-v1", null), null));
        publishExchange(environment, context, queryVersion);
        queryAuthor.setEnabled(context, query.queryId(), true);
        var templateAuthor = environment.bean(ExchangeTemplateApplicationService.class);
        var template = templateAuthor.create(context, new ExchangeTemplateApplicationService.CreateTemplateCommand(
                TEMPLATE_CODE, ExchangeDirection.EXPORT, scope));
        var templateVersion = templateAuthor.createDraft(context, template.templateId(),
                new ExchangeTemplateApplicationService.CreateTemplateDraft(ExchangeProcessingMode.DIRECT_WRITE, null,
                        queryVersion.versionId(), null, null, null, "{\"headers\":[\"region\",\"amount\"],\"sheetName\":\"Sales\",\"filenamePrefix\":\"native-graph\"}",
                        100, EXPORT_JOB_TIMEOUT_SECONDS));
        publishExchange(environment, context, templateVersion);
        templateAuthor.setEnabled(context, template.templateId(), true);

        return new ExchangeSources(query.queryId(), queryVersion, template.templateId(), templateVersion);
    }

    private static Graph ordinaryGraph(TwoEnvironmentMetadataReleaseFixture.Environment environment, long appId,
            String table, Long dataSourceVersionId) {
        var context = environment.caller(appId, 1L);
        var exchange = ordinaryExchange(environment, context, MetadataScope.APP, table, dataSourceVersionId);
        var queryVersion = exchange.queryVersion();
        var templateVersion = exchange.templateVersion();
        var datasetAuthor = environment.bean(BiDatasetApplicationService.class);
        var dataset = datasetAuthor.create(context, new BiDatasetApplicationService.CreateDatasetCommand(
                DATASET_CODE, "Graph dataset", null, queryVersion.versionId(), List.of(), 100, 10, 60));
        assertThat(datasetAuthor.validate(context, dataset.draft().versionId(), dataset.draft().versionNo()).valid()).isTrue();
        var validatedDataset = datasetAuthor.getVersion(context, dataset.draft().versionId());
        var datasetVersion = datasetAuthor.publish(context, validatedDataset.versionId(), validatedDataset.versionNo(), dataset.dataset().versionNo());
        datasetAuthor.enable(context, dataset.dataset().id(), datasetAuthor.get(context, dataset.dataset().id()).versionNo());
        var semantics = environment.bean(BiSemanticApplicationService.class);
        var dimension = semantics.createDimension(context, new BiSemanticApplicationService.CreateDimensionCommand(
                DIMENSION_CODE, "Region", null, dataset.dataset().id(), "region", DimensionValueType.STRING,
                DimensionSemanticType.CATEGORY, List.of(), null, TemporalSemantics.ISO_V1,
                List.of(DimensionFilterOperator.EQ, DimensionFilterOperator.IN, DimensionFilterOperator.IS_NULL), null, null, "ASC"));
        assertThat(semantics.validateDimension(context, dimension.draft().versionId(), dimension.draft().versionNo()).valid()).isTrue();
        var validatedDimension = semantics.getDimensionVersion(context, dimension.draft().versionId());
        var dimensionVersion = semantics.publishDimension(context, validatedDimension.versionId(), validatedDimension.versionNo(), dimension.dimension().versionNo());
        semantics.enableDimension(context, dimension.dimension().id(), semantics.getDimension(context, dimension.dimension().id()).versionNo());
        var metric = semantics.createMetric(context, new BiSemanticApplicationService.CreateMetricCommand(METRIC_CODE,
                "Total", null, dataset.dataset().id(), "amount", MetricAggregation.SUM, DimensionValueType.DECIMAL,
                null, null, MetricEmptyValuePolicy.ZERO));
        assertThat(semantics.validateMetric(context, metric.draft().versionId(), metric.draft().versionNo()).valid()).isTrue();
        var validatedMetric = semantics.getMetricVersion(context, metric.draft().versionId());
        var metricVersion = semantics.publishMetric(context, validatedMetric.versionId(), validatedMetric.versionNo(), metric.metric().versionNo());
        semantics.enableMetric(context, metric.metric().id(), semantics.getMetric(context, metric.metric().id()).versionNo());
        var chartAuthor = environment.bean(BiChartApplicationService.class);
        var chart = chartAuthor.create(context, new BiChartApplicationService.CreateCommand(CHART_CODE, "Graph chart", null,
                datasetVersion.versionId(), BiChartType.BAR,
                List.of(new BiChartApplicationService.DimensionBindingCommand(dimensionVersion.versionId(), BiChartDimensionRole.CATEGORY, null)),
                List.of(new BiChartApplicationService.MetricBindingCommand(metricVersion.versionId(), BiChartMetricRole.VALUE)),
                null, 10, new BiChartStyle(true, true, false, List.of("#112233"), 2)));
        assertThat(chartAuthor.validate(context, new BiChartApplicationService.ValidateCommand(chart.draft().versionId(), chart.draft().versionNo())).valid()).isTrue();
        var validatedChart = chartAuthor.getVersion(context, chart.draft().versionId());
        var chartVersion = chartAuthor.publish(context, new BiChartApplicationService.PublishCommand(
                validatedChart.versionId(), validatedChart.versionNo(), chart.chart().versionNo()));
        chartAuthor.enable(context, chart.chart().id(), chartAuthor.get(context, chart.chart().id()).versionNo());
        var dashboardAuthor = environment.bean(BiDashboardApplicationService.class);
        var dashboard = dashboardAuthor.create(context, new BiDashboardApplicationService.CreateCommand(DASHBOARD_CODE,
                "Graph dashboard", null, "Graph dashboard", null, null, null, DashboardLayout.standard(),
                List.of(new BiDashboardWidget("sales", chartVersion.versionId(), 0, 0, 12, 6, 1, 1, null, true, null)), List.of(), List.of()));
        assertThat(dashboardAuthor.validate(context, new BiDashboardApplicationService.ValidateCommand(
                dashboard.draft().versionId(), dashboard.draft().versionNo())).valid()).isTrue();
        var validatedDashboard = dashboardAuthor.getVersion(context, dashboard.draft().versionId());
        var dashboardVersion = dashboardAuthor.publish(context, new BiDashboardApplicationService.PublishCommand(
                validatedDashboard.versionId(), validatedDashboard.versionNo(), dashboard.dashboard().versionNo()));
        dashboardAuthor.enable(context, dashboard.dashboard().id(), dashboardAuthor.get(context, dashboard.dashboard().id()).versionNo());
        dashboardAuthor.updateNavigation(context, new BiDashboardApplicationService.NavigationCommand(dashboard.dashboard().id(), true, 7,
                dashboardAuthor.get(context, dashboard.dashboard().id()).versionNo()));
        var reportAuthor = environment.bean(ReportDefinitionApplicationService.class);
        var report = reportAuthor.create(context, new ReportDefinitionApplicationService.CreateReportCommand(REPORT_CODE,
                "Graph report", null, reportPayload(datasetVersion.versionId(), metricVersion.versionId())));
        var draft = reportAuthor.currentDraft(context, report.id());
        var validatedReport = reportAuthor.validate(context, new ReportDefinitionApplicationService.ValidateReportCommand(
                report.id(), draft.id(), draft.versionNo()));
        assertThat(validatedReport.validation().successful()).isTrue();
        var reportVersion = reportAuthor.publishExact(context, report.id(), draft.id(), validatedReport.versionNo());
        var ids = new LinkedHashMap<String, VersionIds>();
        addSource(ids, "EXCHANGE_DATA_SOURCE", dataSourceVersionId, environment.bean(DataSourceApplicationService.class).getVersion(context, dataSourceVersionId).dataSourceId());
        addSource(ids, "EXCHANGE_QUERY_VERSION", queryVersion.versionId(), exchange.queryId());
        addSource(ids, "EXCHANGE_TEMPLATE", templateVersion.versionId(), exchange.templateId());
        addSource(ids, "BI_DATASET_VERSION", datasetVersion.versionId(), dataset.dataset().id());
        addSource(ids, "BI_DIMENSION", dimensionVersion.versionId(), dimension.dimension().id());
        addSource(ids, "BI_METRIC_VERSION", metricVersion.versionId(), metric.metric().id());
        addSource(ids, "BI_CHART", chartVersion.versionId(), chart.chart().id());
        addSource(ids, "BI_DASHBOARD", dashboardVersion.versionId(), dashboard.dashboard().id());
        addSource(ids, "REPORT_VERSION", reportVersion.id(), report.id());
        return new Graph(List.of(root(context, "REPORT_VERSION", REPORT_CODE, reportVersion.id()),
                root(context, "BI_DASHBOARD", DASHBOARD_CODE, dashboardVersion.versionId()),
                root(context, "EXCHANGE_TEMPLATE", TEMPLATE_CODE, templateVersion.versionId())), Map.copyOf(ids));
    }

    private static void assertImpact(MetadataApplicationModels.Preview preview, String type, RuntimeImpact.Field field,
            boolean before, boolean proposed) {
        var item = preview.runtimeImpacts().stream().filter(value -> value.source().key().resourceType().equals(type)).findFirst().orElseThrow();
        assertThat(item.impact().status()).isEqualTo(RuntimeImpact.Status.KNOWN);
        assertThat(item.impact().effects()).filteredOn(effect -> effect.field() == field).singleElement().satisfies(effect -> {
            assertThat(effect.before()).isEqualTo(new RuntimeImpact.BooleanValue(before));
            assertThat(effect.proposed()).isEqualTo(new RuntimeImpact.BooleanValue(proposed));
        });
    }

    private static void assertDisabledInstalledIntent(TwoEnvironmentMetadataReleaseFixture fixture, long sourceApp, long targetApp,
            Graph graph, String operation) {
        var context = fixture.source.caller(sourceApp, 1L);
        var dashboards = fixture.source.bean(BiDashboardApplicationService.class);
        long dashboardId = graph.versions().get("BI_DASHBOARD").resourceId();
        dashboards.updateNavigation(context, new BiDashboardApplicationService.NavigationCommand(dashboardId, false, 7, dashboards.get(context, dashboardId).versionNo()));
        dashboards.disable(context, dashboardId, dashboards.get(context, dashboardId).versionNo());
        var charts = fixture.source.bean(BiChartApplicationService.class);
        long chartId = graph.versions().get("BI_CHART").resourceId();
        charts.disable(context, chartId, charts.get(context, chartId).versionNo());
        var reports = fixture.source.bean(ReportDefinitionApplicationService.class);
        long reportId = graph.versions().get("REPORT_VERSION").resourceId();
        reports.archive(context, new ReportDefinitionApplicationService.ArchiveReportCommand(reportId, reports.get(context, reportId).versionNo()));
        var transfer = fixture.promote(graph.roots(), operation + ":disabled", sourceApp, targetApp);
        Long installation = fixture.bindAll(transfer, sourceApp, targetApp);
        assertThat(fixture.target.prepare(installation, targetApp)).isEqualTo(InstallationState.APPROVAL_REQUIRED);
        assertOwnedReviews(fixture.target, targetApp, installation);
        assertThat(resumePreparation(fixture.target, targetApp, installation, operation + ":disabled:reviewed")).isEqualTo(InstallationState.READY);
        var applications = fixture.target.bean(io.saasforge.metadatarelease.core.application.MetadataApplicationService.class);
        var preview = applications.previewApply(fixture.target.access(targetApp, 1L), installation);
        for (String type : List.of("BI_CHART", "BI_DASHBOARD", "REPORT_VERSION"))
            assertImpact(preview, type, RuntimeImpact.Field.ENABLED, false, false);
        assertImpact(preview, "BI_DASHBOARD", RuntimeImpact.Field.DEFAULT_NAVIGATION, false, false);
        var applied = fixture.target.apply(installation, operation + ":disabled:apply", targetApp);
        var nativeVersions = nativeVersions(applied);
        for (String table : List.of("bi_chart", "bi_dashboard", "report_definition"))
            assertThat(fixture.target.jdbc.queryForObject("select enabled from " + table + " where app_id=?", Boolean.class, targetApp)).isFalse();
        assertThat(fixture.target.jdbc.queryForObject("select is_default from bi_dashboard where app_id=?", Boolean.class, targetApp)).isFalse();
        assertTemplateExport(fixture.target, targetApp, fixture.target.tenantA, nativeVersions.get("EXCHANGE_TEMPLATE").versionId(), new BigDecimal("40.00"), operation + ":disabled:export");
        assertThatThrownBy(() -> fixture.target.bean(PublishedDashboardQueryService.class).query(fixture.target.caller(targetApp, fixture.target.tenantA), dashboardQuery()));
        assertThatThrownBy(() -> fixture.target.bean(ReportExecutionApplicationService.class).submit(fixture.target.caller(targetApp, fixture.target.tenantA),
                new ReportExecutionApplicationService.SubmitReportCommand(REPORT_CODE, null, Map.of(), operation + ":disabled:run", ReportTriggerType.API)));
        var revert = applications.previewRevert(fixture.target.access(targetApp, 1L), applied.id());
        for (String type : List.of("BI_CHART", "BI_DASHBOARD", "REPORT_VERSION")) assertImpact(revert, type, RuntimeImpact.Field.ENABLED, false, false);
        assertImpact(revert, "BI_DASHBOARD", RuntimeImpact.Field.DEFAULT_NAVIGATION, false, false);
        fixture.target.restore(applied, operation + ":disabled:restore", targetApp);
        assertThat(fixture.target.jdbc.queryForObject("select is_default from bi_dashboard where app_id=?", Boolean.class, targetApp)).isFalse();
    }

    private static void publishExchange(TwoEnvironmentMetadataReleaseFixture.Environment environment, SecurityContext context, VersionView selected) {
        var approvals = environment.bean(ExchangeApprovalService.class);
        approvals.submitExact(context, selected.resourceType(), selected.versionId(), selected.contentDigest());
        approvals.approveExact(context, selected.resourceType(), selected.versionId(), selected.contentDigest());
    }

    private static void assertOwnedReviews(TwoEnvironmentMetadataReleaseFixture.Environment environment, long appId, Long installation) {
        var adapter = environment.bean(ExchangeInstallationReviewAdapter.class);
        var access = environment.access(appId, 1L);
        var page = adapter.list(access, installation, 1, 100);
        assertThat(page.items()).hasSize(3);
        assertThat(page.items()).extracting(ExchangeInstallationReviewAdapter.CandidateView::resourceType)
                .containsExactlyInAnyOrder("EXCHANGE_DATA_SOURCE", "EXCHANGE_QUERY_VERSION", "EXCHANGE_TEMPLATE");
        for (var candidate : page.items()) {
            assertThat(candidate.validationState()).isEqualTo("VALID");
            assertThat(candidate.canSubmit()).isTrue();
            var submitted = adapter.submit(access, installation, candidate.versionId(), candidate.subjectDigest());
            assertThat(submitted.canReview()).isFalse();
            assertThat(submitted.canOverride()).isTrue();
            var approved = adapter.decide(access, installation, candidate.versionId(), candidate.subjectDigest(),
                    new ExchangeInstallationApprovalService.DecisionRequest(ExchangeCandidateReview.Outcome.APPROVED, true,
                            "Actual target administrator reviews owned exact graph candidate"));
            assertThat(approved.review().state()).isEqualTo("APPROVED");
            assertThat(approved.review().reviewedBy()).isEqualTo(access.actor().id());
        }
    }

    private static InstallationState resumePreparation(TwoEnvironmentMetadataReleaseFixture.Environment environment, long appId,
            Long installation, String requestKey) {
        var access = environment.access(appId, 1L);
        var state = environment.bean(ReleasePreflightService.class).installation(access, installation);
        var job = environment.bean(AsyncJobService.class).submitOrGet(new SubmitAsyncJobCommand(1L, appId,
                MetadataReleaseInstallJobHandler.JOB_TYPE, MetadataReleaseInstallJobHandler.BIZ_TYPE, installation.toString(),
                Map.of("planRevision", Long.toString(state.planRevision()), "requesterSessionId", access.securityContext().sessionId().toString()),
                3, requestKey, AsyncJobTriggerMode.SCHEDULED, 0, Duration.ofMinutes(10), null, true, ExecutionScope.APP),
                new AsyncJobRequester(PrincipalType.SYS_USER, access.actor().id()));
        return environment.completePreparationJob(installation, appId, job.jobId());
    }

    private static void assertTemplateExport(TwoEnvironmentMetadataReleaseFixture.Environment environment,
            long appId, long tenantId, Long templateVersionId, BigDecimal expectedTotal, String key) {
        var context = environment.caller(appId, tenantId);
        var submitted = environment.bean(io.saasforge.dataexchange.application.export.DataExchangeExportApplicationService.class)
                .submit(new io.saasforge.dataexchange.application.export.SubmitExportCommand(context,
                        templateVersionId, "CSV", Map.of(), key));
        environment.bean(AsyncJobWorker.class).runById(submitted.jobId());
        var jobs = environment.bean(io.saasforge.asynctask.port.AsyncJobRepository.class);
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(50)).untilAsserted(() ->
                assertThat(jobs.findById(tenantId, appId, submitted.jobId()).orElseThrow().status().name())
                        .withFailMessage("Actual template export failed: %s", environment.jdbc.queryForMap(
                                "select status,last_error from async_job where job_id=?", submitted.jobId())).isEqualTo("SUCCEEDED"));
        var result = jobs.findById(tenantId, appId, submitted.jobId()).orElseThrow().resultPayload();
        assertThat(result).containsEntry("businessOutcome", "EXPORTED");
        assertThat(result.get("templateVersionId")).isEqualTo(templateVersionId.toString());
        long expectedRows = tenantId == environment.tenantA ? 2L : 1L;
        assertThat(((Number) result.get("rowCount")).longValue()).isEqualTo(expectedRows);
        var content = environment.bean(io.saasforge.file.application.FileApplicationService.class)
                .readContentForAccessBounded(new io.saasforge.file.application.ReadFileContentForAccessCommand(
                        context, (String) result.get("resultFileCode"), io.saasforge.file.application.FileAccessAction.DOWNLOAD,
                        "async_job", submitted.jobId().toString(), Set.of("text/csv")), 1_048_576);
        var csv = new String(content.bytes(), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(csv).contains("region", "amount");
        var rows = csv.lines().skip(1).filter(line -> !line.isBlank()).toList();
        assertThat(rows).hasSize((int) expectedRows);
        var exportedTotal = rows.stream()
                .map(row -> new BigDecimal(row.split(",", -1)[1].replace("\"", "")))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(exportedTotal).isEqualByComparingTo(expectedTotal);
    }

    private static void assertRuntime(TwoEnvironmentMetadataReleaseFixture.Environment environment, long appId, long tenantId,
            Map<String, VersionIds> nativeVersions, BigDecimal expectedTotal, String key) {
        assertTemplateExport(environment, appId, tenantId, nativeVersions.get("EXCHANGE_TEMPLATE").versionId(),
                expectedTotal, key + ":template-export");
        var context = environment.caller(appId, tenantId);
        var reads = environment.bean(PublishedExchangeQueryReadService.class);
        Long queryId = nativeVersions.get("EXCHANGE_QUERY_VERSION").versionId();
        var stamp = reads.resolveExecutionStamp(context, queryId);
        var queryResult = reads.execute(context, new PublishedQueryExecutionRequest(queryId, Map.of(), 100, 10), stamp);
        BigDecimal actual = queryResult.rows().stream().map(row -> (BigDecimal) row.get("amount")).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(actual).isEqualByComparingTo(expectedTotal);
        var dataset = environment.bean(PublishedBiReadService.class).loadPinnedDataset(context,
                nativeVersions.get("BI_DATASET_VERSION").versionId(), Map.of(), true);
        BigDecimal datasetTotal = dataset.result().rows().stream().map(row -> (BigDecimal) row.values().get("amount").value())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(datasetTotal).isEqualByComparingTo(expectedTotal);
        var dashboard = environment.bean(PublishedDashboardQueryService.class).query(context, dashboardQuery());
        assertThat(dashboard.dashboardVersionId()).isEqualTo(nativeVersions.get("BI_DASHBOARD").versionId());
        assertThat(dashboard.widget("sales").status()).isEqualTo(BiWidgetStatus.SUCCESS);
        assertThat(dashboard.widget("sales").data().series()).singleElement()
                .satisfies(series -> assertThat(series.values()).singleElement().satisfies(value -> assertThat(value).isEqualByComparingTo(expectedTotal)));
        var execution = environment.bean(ReportExecutionApplicationService.class).submit(context,
                new ReportExecutionApplicationService.SubmitReportCommand(REPORT_CODE, null, Map.of(), key, ReportTriggerType.API));
        environment.bean(AsyncJobWorker.class).runById(execution.asyncJobId());
        var reports = environment.bean(ReportExecutionApplicationService.class);
        // Report submission owns a real THREAD trigger; runById may observe its concurrent claim.
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(50)).untilAsserted(() ->
                assertThat(reports.get(context, execution.id()).status().name()).withFailMessage(
                        "Report native execution did not succeed: %s", environment.jdbc.queryForMap(
                                "select status,last_error from async_job where job_id=?", execution.asyncJobId()))
                        .isEqualTo("SUCCEEDED"));
        var completed = reports.get(context, execution.id());
        var snapshot = environment.bean(ReportSnapshotApplicationService.class).getWithPayload(context, completed.snapshotId());
        assertThat(snapshot.snapshot().reportVersionId()).isEqualTo(nativeVersions.get("REPORT_VERSION").versionId());
        assertThat(snapshot.payload().cellValues().get("total")).isEqualTo(new ReportScalar.NumberValue(expectedTotal));
    }

    private static void assertRestored(TwoEnvironmentMetadataReleaseFixture.Environment environment, long appId,
            Connection baseline, Map<String, VersionIds> versions) {
        var source = environment.bean(DataSourceApplicationService.class).get(environment.caller(appId, 1L), baseline.resourceId());
        assertThat(source.currentPublishedVersionId()).isEqualTo(baseline.versionId());
        assertThat(source.enabled()).isTrue();
        assertThat(environment.bean(DataSourceApplicationService.class).getVersion(environment.caller(appId, 1L), baseline.versionId()).resourcePolicyJson())
                .contains("reporting.deployment_probe");
        var tables = Map.of("EXCHANGE_QUERY_VERSION", "exchange_query", "EXCHANGE_TEMPLATE", "exchange_template",
                "BI_DATASET_VERSION", "bi_dataset", "BI_DIMENSION", "bi_dimension", "BI_METRIC_VERSION", "bi_metric",
                "BI_CHART", "bi_chart", "BI_DASHBOARD", "bi_dashboard", "REPORT_VERSION", "report_definition");
        tables.forEach((type, table) -> {
            assertThat(environment.jdbc.queryForObject("select current_published_version_id from " + table + " where app_id=? and id=?",
                    Long.class, appId, versions.get(type).resourceId())).as("restored head %s", type).isNull();
        });
        for (String table : List.of("bi_dataset_version", "bi_dimension_version", "bi_metric_version", "bi_chart_version", "bi_dashboard_version")) {
            assertThat(environment.jdbc.queryForObject("select count(*) from " + table + " where app_id=? and status='WITHDRAWN'",
                    Long.class, appId)).as("native withdrawal %s", table).isEqualTo(1L);
        }
    }

    private static void seedBusinessRows(TwoEnvironmentMetadataReleaseFixture.Environment environment, String table,
            BigDecimal totalA, BigDecimal totalB) {
        environment.jdbc.execute("create schema if not exists reporting");
        environment.jdbc.execute("create table if not exists reporting.deployment_probe(id bigint not null)");
        environment.jdbc.execute("create table " + table + "(tenant_id bigint not null, region varchar(30) not null, amount numeric(18,2) not null)");
        environment.jdbc.update("insert into " + table + " values(1,'ADMIN',7.00),(?,'NORTH',?),(?,'NORTH',?),(?,'SOUTH',?)",
                environment.tenantA, totalA.multiply(new BigDecimal("0.625")), environment.tenantA,
                totalA.multiply(new BigDecimal("0.375")), environment.tenantB, totalB);
    }

    private static ReportDefinitionPayload reportPayload(Long datasetVersion, Long metricVersion) {
        var cell = new ReportCellDefinition("total", new ReportCellPosition("sheet", 0, 0), ReportCellKind.FORMULA,
                ReportValueType.NUMBER, null, null, new ReportExpression.MetricRef(null, metricVersion),
                new ReportCellStyle(null, null, false, false, null, null, null, null, true));
        return new ReportDefinitionPayload(1, "Graph report", List.of(),
                List.of(new ReportDatasetBinding("sales", datasetVersion, Map.of(), List.of("region", "amount"), List.of(), Set.of(), 100)),
                new ReportWorkbook(List.of(new ReportSheetDefinition("sheet", "Sheet", List.of(cell), List.of(), List.of()))),
                List.of(), new ReportPresentation(ReportViewType.WORKBOOK, null), ZoneId.of("UTC"), Locale.ROOT);
    }

    private static BiDashboardQueryCommand dashboardQuery() {
        return new BiDashboardQueryCommand(DASHBOARD_CODE, null, Map.of(), Set.of(), true);
    }
    private static ExportRequest root(SecurityContext context, String type, String code, Long versionId) {
        return new ExportRequest(new ArtifactKey(type, "APP", context.appCode(), null, code), versionId, "reporting-graph");
    }
    private static Map<String, VersionIds> nativeVersions(Receipt receipt) {
        return receipt.items().stream().collect(Collectors.toMap(item -> item.plan().key().resourceType(), item -> new VersionIds(item.nativeVersion().resourceId(), item.nativeVersion().versionId())));
    }
    private static void addSource(Map<String, VersionIds> values, String type,
            Long versionId, Long resourceId) {
        // Source runtime assertions need only real repository IDs, never an invented portable/native receipt.
        values.put(type, new VersionIds(resourceId, versionId));
    }
    private record ExchangeSources(Long queryId, VersionView queryVersion, Long templateId, VersionView templateVersion) { }
    private record VersionIds(Long resourceId, Long versionId) { }
    private record Connection(Long resourceId, Long versionId, Long configurationId) { }
    private record Graph(List<ExportRequest> roots, Map<String, VersionIds> versions) { }
}

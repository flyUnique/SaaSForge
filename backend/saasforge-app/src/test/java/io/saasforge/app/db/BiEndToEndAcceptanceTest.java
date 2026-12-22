package io.saasforge.app.db;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.bi.application.chart.BiChartApplicationService;
import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.dashboard.BiDashboardApplicationService;
import io.saasforge.bi.application.dashboard.BiDashboardQueryCommand;
import io.saasforge.bi.application.dashboard.BiDashboardQueryResult;
import io.saasforge.bi.application.dashboard.BiWidgetStatus;
import io.saasforge.bi.application.dashboard.PublishedDashboardQueryService;
import io.saasforge.bi.application.dataset.BiDatasetApplicationService;
import io.saasforge.bi.application.port.BiDatasetExecutionStamp;
import io.saasforge.bi.application.port.BiDatasetQueryPort;
import io.saasforge.bi.application.port.BiDatasetQueryRequest;
import io.saasforge.bi.application.port.BiDatasetQueryResult;
import io.saasforge.bi.application.port.BiDatasetRow;
import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.application.semantic.BiSemanticApplicationService;
import io.saasforge.bi.domain.chart.BiChart;
import io.saasforge.bi.domain.chart.BiChartDimensionRole;
import io.saasforge.bi.domain.chart.BiChartMetricRole;
import io.saasforge.bi.domain.chart.BiChartStyle;
import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.dashboard.BiDashboard;
import io.saasforge.bi.domain.dashboard.BiDashboardWidget;
import io.saasforge.bi.domain.dashboard.DashboardLayout;
import io.saasforge.bi.domain.dataset.BiDataScopeEnforcement;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.semantic.BiDimension;
import io.saasforge.bi.domain.semantic.BiDimensionVersion;
import io.saasforge.bi.domain.semantic.BiMetric;
import io.saasforge.bi.domain.semantic.BiMetricVersion;
import io.saasforge.bi.domain.semantic.DimensionFilterOperator;
import io.saasforge.bi.domain.semantic.DimensionSemanticType;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.semantic.MetricAggregation;
import io.saasforge.bi.domain.semantic.MetricEmptyValuePolicy;
import io.saasforge.bi.domain.semantic.TemporalSemantics;
import io.saasforge.bi.domain.version.BiContentDigest;
import io.saasforge.file.port.GetObjectResponse;
import io.saasforge.file.port.ObjectMetadata;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.PresignedAccessRequest;
import io.saasforge.file.port.PresignedAccessResponse;
import io.saasforge.file.port.PresignedUploadRequest;
import io.saasforge.file.port.PresignedUploadResponse;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import io.saasforge.app.testsupport.OwnedMetadataFixtureReset;
import io.saasforge.app.testsupport.OwnedMetadataFixtureReset.Family;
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

import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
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
@Import(BiEndToEndAcceptanceTest.AcceptanceConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
class BiEndToEndAcceptanceTest {

    private static final Long APP_ID = 1L;
    private static final Long TENANT_ID = 24L;
    private static final Long ACTOR_ID = 2401L;

    @Container
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private BiDatasetApplicationService datasetService;

    @Autowired
    private BiSemanticApplicationService semanticService;

    @Autowired
    private BiChartApplicationService chartService;

    @Autowired
    private BiDashboardApplicationService dashboardService;

    @Autowired
    private PublishedDashboardQueryService queryService;

    @Autowired
    private NeutralDatasetQueryPort queryPort;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void cleanBiMetadata() throws java.sql.SQLException {
        OwnedMetadataFixtureReset.reset(jdbcTemplate, POSTGRES, Family.BI, Family.REPORTING);
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(jdbcTemplate.getDataSource(), APP_ID, TENANT_ID);
        queryPort.reset();
    }

    @Test
    void neutralConfigurationCompletesTheFullSaaSForgeFlowWithoutProductionSeeds() {
        assertThat(totalBiResourceRows()).isZero();
        queryPort.register(88001L, "HK", "7");
        PublishedBundle bundle = publishBundle("FULL", 88001L);
        PublishedDashboard dashboard = publishDashboard(
                "T24_DASH_FULL",
                List.of(widget("sales", bundle.chartVersion().versionId(), 0)));

        BiDashboardQueryResult result = queryService.query(
                viewer(),
                new BiDashboardQueryCommand(
                        "T24_DASH_FULL", dashboard.version().revisionNo(),
                        Map.of(), Set.of(), false));

        assertThat(result.widget("sales").status()).isEqualTo(BiWidgetStatus.SUCCESS);
        assertThat(result.widget("sales").data().categories()).containsExactly("HK");
        assertThat(result.widget("sales").data().series().getFirst().values())
                .containsExactly(new BigDecimal("7"));
        assertThat(nonTask24BiCodes()).isZero();
    }

    @Test
    void oneWidgetFailurePreservesAnotherWidgetInTheSamePublishedDashboard() {
        queryPort.register(88011L, "HK", "3");
        queryPort.register(88012L, "SG", "9");
        queryPort.failExecution(88012L, "BI_QUERY_TIMEOUT");
        PublishedBundle healthy = publishBundle("HEALTHY", 88011L);
        PublishedBundle failing = publishBundle("FAILING", 88012L);
        PublishedDashboard dashboard = publishDashboard(
                "T24_DASH_PARTIAL",
                List.of(
                        widget("healthy", healthy.chartVersion().versionId(), 0),
                        widget("failing", failing.chartVersion().versionId(), 4)));

        BiDashboardQueryResult result = queryService.query(
                viewer(),
                new BiDashboardQueryCommand(
                        "T24_DASH_PARTIAL", dashboard.version().revisionNo(),
                        Map.of(), Set.of(), true));

        assertThat(result.widget("healthy").status()).isEqualTo(BiWidgetStatus.SUCCESS);
        assertThat(result.widget("healthy").data().categories()).containsExactly("HK");
        assertThat(result.widget("failing").status()).isEqualTo(BiWidgetStatus.ERROR);
        assertThat(result.widget("failing").errorCode()).isEqualTo("BI_QUERY_TIMEOUT");
    }

    @Test
    void currentDashboardReplaysArchivedPinnedDependenciesAndRejectsNewDraftsUsingThem() {
        queryPort.register(88021L, "OLD", "5");
        queryPort.register(88022L, "NEW", "11");
        PublishedBundle first = publishBundle("HISTORY", 88021L);
        PublishedDashboard dashboard = publishDashboard(
                "T24_DASH_HISTORY",
                List.of(widget("history", first.chartVersion().versionId(), 0)));

        PublishedBundle second = publishNextBundleRevision(first, 88022L);

        BiDashboardQueryResult replay = queryService.query(
                viewer(),
                new BiDashboardQueryCommand(
                        "T24_DASH_HISTORY", dashboard.version().revisionNo(),
                        Map.of(), Set.of("history"), true));

        assertThat(replay.widget("history").status()).isEqualTo(BiWidgetStatus.SUCCESS);
        assertThat(replay.widget("history").data().categories()).containsExactly("OLD");
        assertThat(queryPort.executions(88021L)).isPositive();
        assertThat(second.chart().currentPublishedVersionId())
                .isNotEqualTo(first.chartVersion().versionId());

        assertThatThrownBy(() -> dashboardService.create(
                admin(),
                dashboardCommand(
                        "T24_DASH_STALE",
                        List.of(widget("stale", first.chartVersion().versionId(), 0)))))
                .isExactlyInstanceOf(BiRuntimeException.class)
                .extracting("code")
                .isEqualTo("BI_DASHBOARD_DEPENDENCY_CHANGED");
    }

    private PublishedBundle publishBundle(String suffix, Long queryVersionId) {
        BiDatasetApplicationService.DatasetCreation dataset = datasetService.create(
                admin(),
                new BiDatasetApplicationService.CreateDatasetCommand(
                        "T24_DATASET_" + suffix,
                        "Task24 Dataset " + suffix,
                        "Neutral Task24 Dataset",
                        queryVersionId,
                        List.of(),
                        100,
                        30,
                        180));
        datasetService.validate(admin(), dataset.draft().versionId(), dataset.draft().versionNo());
        BiDatasetVersion validatedDataset = datasetService.getVersion(
                admin(), dataset.draft().versionId());
        BiDatasetVersion publishedDataset = datasetService.publish(
                admin(), validatedDataset.versionId(), validatedDataset.versionNo(),
                dataset.dataset().versionNo());
        BiDataset stableDataset = datasetService.get(admin(), dataset.dataset().id());
        datasetService.enable(admin(), stableDataset.id(), stableDataset.versionNo());
        stableDataset = datasetService.get(admin(), dataset.dataset().id());

        BiSemanticApplicationService.DimensionCreation dimension =
                semanticService.createDimension(
                        admin(),
                        dimensionCommand("T24_REGION_" + suffix, stableDataset.id()));
        semanticService.validateDimension(
                admin(), dimension.draft().versionId(), dimension.draft().versionNo());
        BiDimensionVersion dimensionDraft = semanticService.getDimensionVersion(
                admin(), dimension.draft().versionId());
        BiDimensionVersion publishedDimension = semanticService.publishDimension(
                admin(), dimensionDraft.versionId(), dimensionDraft.versionNo());
        BiDimension stableDimension = semanticService.getDimension(
                admin(), dimension.dimension().id());
        semanticService.enableDimension(admin(), stableDimension.id(), stableDimension.versionNo());
        stableDimension = semanticService.getDimension(admin(), stableDimension.id());

        BiSemanticApplicationService.MetricCreation metric = semanticService.createMetric(
                admin(),
                metricCommand("T24_AMOUNT_" + suffix, stableDataset.id()));
        semanticService.validateMetric(
                admin(), metric.draft().versionId(), metric.draft().versionNo());
        BiMetricVersion metricDraft = semanticService.getMetricVersion(
                admin(), metric.draft().versionId());
        BiMetricVersion publishedMetric = semanticService.publishMetric(
                admin(), metricDraft.versionId(), metricDraft.versionNo());
        BiMetric stableMetric = semanticService.getMetric(admin(), metric.metric().id());
        semanticService.enableMetric(admin(), stableMetric.id(), stableMetric.versionNo());
        stableMetric = semanticService.getMetric(admin(), stableMetric.id());

        BiChartApplicationService.ChartCreation chart = chartService.create(
                admin(),
                chartCommand(
                        "T24_CHART_" + suffix,
                        stableDataset.currentPublishedVersionId(),
                        stableDimension.currentPublishedVersionId(),
                        stableMetric.currentPublishedVersionId()));
        chartService.validate(
                admin(),
                new BiChartApplicationService.ValidateCommand(
                        chart.draft().versionId(), chart.draft().versionNo()));
        io.saasforge.bi.domain.chart.BiChartVersion chartDraft = chartService.getVersion(
                admin(), chart.draft().versionId());
        io.saasforge.bi.domain.chart.BiChartVersion publishedChart = chartService.publish(
                admin(),
                new BiChartApplicationService.PublishCommand(
                        chartDraft.versionId(), chartDraft.versionNo(),
                        chart.chart().versionNo()));
        BiChart stableChart = chartService.get(admin(), chart.chart().id());
        chartService.enable(admin(), stableChart.id(), stableChart.versionNo());
        stableChart = chartService.get(admin(), stableChart.id());

        return new PublishedBundle(
                stableDataset, publishedDataset, stableDimension, publishedDimension,
                stableMetric, publishedMetric, stableChart, publishedChart);
    }

    private PublishedBundle publishNextBundleRevision(
            PublishedBundle current,
            Long nextQueryVersionId
    ) {
        BiDatasetVersion datasetDraft = datasetService.createDraft(
                admin(), current.dataset().id());
        datasetDraft = datasetService.updateDraft(
                admin(),
                new BiDatasetApplicationService.UpdateDraftCommand(
                        datasetDraft.versionId(), datasetDraft.versionNo(),
                        nextQueryVersionId, List.of(), 100, 30, 180));
        datasetService.validate(admin(), datasetDraft.versionId(), datasetDraft.versionNo());
        datasetDraft = datasetService.getVersion(admin(), datasetDraft.versionId());
        BiDatasetVersion datasetV2 = datasetService.publish(
                admin(), datasetDraft.versionId(), datasetDraft.versionNo(),
                current.dataset().versionNo());
        BiDataset stableDataset = datasetService.get(admin(), current.dataset().id());

        BiDimensionVersion dimensionDraft = semanticService.createDimensionDraft(
                admin(), current.dimension().id());
        dimensionDraft = semanticService.updateDimensionDraft(
                admin(),
                new BiSemanticApplicationService.UpdateDimensionDraftCommand(
                        dimensionDraft.versionId(), dimensionDraft.versionNo(),
                        "region", DimensionValueType.STRING, DimensionSemanticType.CATEGORY,
                        List.of(), null, TemporalSemantics.ISO_V1,
                        List.of(DimensionFilterOperator.EQ, DimensionFilterOperator.IN),
                        null, null, null));
        semanticService.validateDimension(
                admin(), dimensionDraft.versionId(), dimensionDraft.versionNo());
        dimensionDraft = semanticService.getDimensionVersion(admin(), dimensionDraft.versionId());
        BiDimensionVersion dimensionV2 = semanticService.publishDimension(
                admin(), dimensionDraft.versionId(), dimensionDraft.versionNo());
        BiDimension stableDimension = semanticService.getDimension(admin(), current.dimension().id());

        BiMetricVersion metricDraft = semanticService.createMetricDraft(
                admin(), current.metric().id());
        metricDraft = semanticService.updateMetricDraft(
                admin(),
                new BiSemanticApplicationService.UpdateMetricDraftCommand(
                        metricDraft.versionId(), metricDraft.versionNo(),
                        "amount", MetricAggregation.SUM, DimensionValueType.DECIMAL,
                        null, null, MetricEmptyValuePolicy.ZERO));
        semanticService.validateMetric(admin(), metricDraft.versionId(), metricDraft.versionNo());
        metricDraft = semanticService.getMetricVersion(admin(), metricDraft.versionId());
        BiMetricVersion metricV2 = semanticService.publishMetric(
                admin(), metricDraft.versionId(), metricDraft.versionNo());
        BiMetric stableMetric = semanticService.getMetric(admin(), current.metric().id());

        io.saasforge.bi.domain.chart.BiChartVersion chartDraft = chartService.createDraft(
                admin(), current.chart().id());
        chartDraft = chartService.updateDraft(
                admin(),
                new BiChartApplicationService.UpdateDraftCommand(
                        chartDraft.versionId(), chartDraft.versionNo(),
                        stableDataset.currentPublishedVersionId(), BiChartType.BAR,
                        List.of(new BiChartApplicationService.DimensionBindingCommand(
                                stableDimension.currentPublishedVersionId(), BiChartDimensionRole.CATEGORY, null)),
                        List.of(new BiChartApplicationService.MetricBindingCommand(
                                stableMetric.currentPublishedVersionId(), BiChartMetricRole.VALUE)),
                        null, null, BiChartStyle.defaults()));
        chartService.validate(
                admin(),
                new BiChartApplicationService.ValidateCommand(
                        chartDraft.versionId(), chartDraft.versionNo()));
        chartDraft = chartService.getVersion(admin(), chartDraft.versionId());
        io.saasforge.bi.domain.chart.BiChartVersion chartV2 = chartService.publish(
                admin(),
                new BiChartApplicationService.PublishCommand(
                        chartDraft.versionId(), chartDraft.versionNo(),
                        current.chart().versionNo()));
        BiChart stableChart = chartService.get(admin(), current.chart().id());

        return new PublishedBundle(
                stableDataset, datasetV2, stableDimension, dimensionV2,
                stableMetric, metricV2, stableChart, chartV2);
    }

    private PublishedDashboard publishDashboard(
            String code,
            List<BiDashboardWidget> widgets
    ) {
        BiDashboardApplicationService.DashboardCreation created = dashboardService.create(
                admin(),
                dashboardCommand(code, widgets));
        dashboardService.validate(
                admin(),
                new BiDashboardApplicationService.ValidateCommand(
                        created.draft().versionId(), created.draft().versionNo()));
        io.saasforge.bi.domain.dashboard.BiDashboardVersion draft =
                dashboardService.getVersion(admin(), created.draft().versionId());
        io.saasforge.bi.domain.dashboard.BiDashboardVersion published =
                dashboardService.publish(
                        admin(),
                        new BiDashboardApplicationService.PublishCommand(
                                draft.versionId(), draft.versionNo(),
                                created.dashboard().versionNo()));
        BiDashboard stable = dashboardService.get(admin(), created.dashboard().id());
        dashboardService.enable(admin(), stable.id(), stable.versionNo());
        stable = dashboardService.get(admin(), stable.id());
        return new PublishedDashboard(stable, published);
    }

    private static BiDatasetApplicationService.CreateDatasetCommand datasetCommand(
            String code,
            Long queryVersionId
    ) {
        return new BiDatasetApplicationService.CreateDatasetCommand(
                code, code, "Task24 Dataset", queryVersionId, List.of(), 100, 30, 180);
    }

    private static BiSemanticApplicationService.CreateDimensionCommand dimensionCommand(
            String code,
            Long datasetId
    ) {
        return new BiSemanticApplicationService.CreateDimensionCommand(
                code, code, "Task24 Dimension", datasetId, "region",
                DimensionValueType.STRING, DimensionSemanticType.CATEGORY, List.of(),
                null, TemporalSemantics.ISO_V1,
                List.of(DimensionFilterOperator.EQ, DimensionFilterOperator.IN),
                null, null, null);
    }

    private static BiSemanticApplicationService.CreateMetricCommand metricCommand(
            String code,
            Long datasetId
    ) {
        return new BiSemanticApplicationService.CreateMetricCommand(
                code, code, "Task24 Metric", datasetId, "amount",
                MetricAggregation.SUM, DimensionValueType.DECIMAL,
                null, null, MetricEmptyValuePolicy.ZERO);
    }

    private static BiChartApplicationService.CreateCommand chartCommand(
            String code,
            Long datasetVersionId,
            Long dimensionVersionId,
            Long metricVersionId
    ) {
        return new BiChartApplicationService.CreateCommand(
                code,
                code,
                "Task24 Chart",
                datasetVersionId,
                BiChartType.BAR,
                List.of(new BiChartApplicationService.DimensionBindingCommand(
                        dimensionVersionId, BiChartDimensionRole.CATEGORY, null)),
                List.of(new BiChartApplicationService.MetricBindingCommand(
                        metricVersionId, BiChartMetricRole.VALUE)),
                null,
                null,
                BiChartStyle.defaults());
    }

    private static BiDashboardApplicationService.CreateCommand dashboardCommand(
            String code,
            List<BiDashboardWidget> widgets
    ) {
        return new BiDashboardApplicationService.CreateCommand(
                code,
                code,
                "Task24 Dashboard",
                "Task24 Dashboard",
                null,
                "Task24 acceptance dashboard",
                null,
                DashboardLayout.standard(),
                widgets,
                List.of(),
                List.of());
    }

    private static BiDashboardWidget widget(String key, long chartVersionId, int y) {
        return new BiDashboardWidget(
                key, chartVersionId, 0, y, 6, 4, 2, 2,
                null, true, null);
    }

    private long totalBiResourceRows() {
        return jdbcTemplate.queryForObject("""
                select
                    (select count(*) from bi_dataset)
                  + (select count(*) from bi_dimension)
                  + (select count(*) from bi_metric)
                  + (select count(*) from bi_chart)
                  + (select count(*) from bi_dashboard)
                """, Long.class);
    }

    private long nonTask24BiCodes() {
        return jdbcTemplate.queryForObject("""
                select
                    (select count(*) from bi_dataset where dataset_code not like 'T24_%')
                  + (select count(*) from bi_dimension where dimension_code not like 'T24_%')
                  + (select count(*) from bi_metric where metric_code not like 'T24_%')
                  + (select count(*) from bi_chart where chart_code not like 'T24_%')
                  + (select count(*) from bi_dashboard where dashboard_code not like 'T24_%')
                """, Long.class);
    }

    private static SecurityContext admin() {
        return context(Set.of(
                "bi:dashboard:read",
                "bi:dashboard:write",
                "bi:dashboard:publish",
                "bi:dashboard:view",
                "bi:dashboard:export"));
    }

    private static SecurityContext viewer() {
        return context(Set.of("bi:dashboard:view", "bi:dashboard:export"));
    }

    private static SecurityContext context(Set<String> permissions) {
        return new SecurityContext(
                new TenantContext(TENANT_ID, "admin", "ADMIN", "Admin", 0L),
                new AppContext(APP_ID, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, ACTOR_ID, "Task24", "INTERNAL"),
                Set.of("BI_ADMIN"),
                permissions,
                List.of(),
                "trace-task24-e2e");
    }

    private record PublishedBundle(
            BiDataset dataset,
            BiDatasetVersion datasetVersion,
            BiDimension dimension,
            BiDimensionVersion dimensionVersion,
            BiMetric metric,
            BiMetricVersion metricVersion,
            BiChart chart,
            io.saasforge.bi.domain.chart.BiChartVersion chartVersion
    ) {
    }

    private record PublishedDashboard(
            BiDashboard dashboard,
            io.saasforge.bi.domain.dashboard.BiDashboardVersion version
    ) {
    }

    static final class NeutralDatasetQueryPort implements BiDatasetQueryPort {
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
        private final Set<Long> failing = ConcurrentHashMap.newKeySet();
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
                    "task24-stamp", context.appId(), context.tenantId(), queryVersionId));
        }

        @Override
        public BiDatasetQueryResult execute(
                SecurityContext context,
                BiDatasetQueryRequest request,
                BiDatasetExecutionStamp expectedStamp
        ) {
            QueryFixture fixture = requireFixture(request.queryVersionId());
            if (failing.contains(request.queryVersionId())) {
                throw new BiRuntimeException(fixture.failureCode(), "Task24 neutral query failure");
            }
            executions.computeIfAbsent(request.queryVersionId(), ignored -> new AtomicInteger())
                    .incrementAndGet();
            LinkedHashMap<String, BiScalar> values = new LinkedHashMap<>();
            values.put("region", new BiScalar(BiScalarType.STRING, fixture.region()));
            values.put("amount", new BiScalar(
                    BiScalarType.DECIMAL, new BigDecimal(fixture.amount())));
            return new BiDatasetQueryResult(
                    List.of("region", "amount"),
                    List.of(new BiDatasetRow(values)),
                    Instant.parse("2026-08-18T09:00:00Z"));
        }

        private void register(Long queryVersionId, String region, String amount) {
            fixtures.put(queryVersionId, new QueryFixture(region, amount, "BI_QUERY_TIMEOUT"));
        }

        private void failExecution(Long queryVersionId, String code) {
            QueryFixture fixture = requireFixture(queryVersionId);
            fixtures.put(queryVersionId, new QueryFixture(
                    fixture.region(), fixture.amount(), code));
            failing.add(queryVersionId);
        }

        private int executions(Long queryVersionId) {
            AtomicInteger count = executions.get(queryVersionId);
            return count == null ? 0 : count.get();
        }

        private void reset() {
            fixtures.clear();
            failing.clear();
            executions.clear();
        }

        private QueryFixture requireFixture(Long queryVersionId) {
            QueryFixture fixture = fixtures.get(queryVersionId);
            if (fixture == null) {
                throw new BiRuntimeException(
                        "BI_DEPENDENCY_UNAVAILABLE", "Task24 query fixture is missing");
            }
            return fixture;
        }

        private BiPublishedQuery query(Long queryVersionId) {
            return new BiPublishedQuery(
                    881000L + queryVersionId,
                    "task24_query_" + queryVersionId,
                    queryVersionId,
                    1,
                    digest("query", queryVersionId),
                    882000L + queryVersionId,
                    883000L + queryVersionId,
                    digest("data-source", queryVersionId),
                    "{\"properties\":{},\"type\":\"object\"}",
                    "[{\"name\":\"region\",\"type\":\"string\"},{\"name\":\"amount\",\"type\":\"decimal\"}]",
                    100,
                    30,
                    "orders",
                    BiDataScopeEnforcement.DATABASE_POLICY,
                    digest("scope", queryVersionId));
        }

        private record QueryFixture(String region, String amount, String failureCode) {
            private QueryFixture {
                Objects.requireNonNull(region, "region");
                Objects.requireNonNull(amount, "amount");
                Objects.requireNonNull(failureCode, "failureCode");
            }
        }
    }

    private static String digest(Object... values) {
        return BiContentDigest.sha256(values);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class AcceptanceConfiguration {

        @Bean
        @Primary
        NeutralDatasetQueryPort neutralDatasetQueryPort() {
            return new NeutralDatasetQueryPort();
        }

        @Bean
        ObjectStoragePort objectStoragePort() {
            return new ObjectStoragePort() {
                @Override
                public PresignedUploadResponse createPresignedUpload(
                        PresignedUploadRequest request
                ) {
                    return new PresignedUploadResponse(
                            URI.create("https://storage.task24/upload"),
                            "PUT",
                            Map.of(),
                            request.expiresAt()
                    );
                }

                @Override
                public void putObject(PutObjectRequest request) {
                    // Task24 BI acceptance does not persist binary objects.
                }

                @Override
                public GetObjectResponse getObject(String objectKey) {
                    return new GetObjectResponse(
                            objectKey, "application/octet-stream", 0L, null, new byte[0]);
                }

                @Override
                public ObjectMetadata getObjectMetadata(String objectKey) {
                    return new ObjectMetadata(objectKey, "application/octet-stream", 0L, null);
                }

                @Override
                public PresignedAccessResponse createPresignedAccess(
                        PresignedAccessRequest request
                ) {
                    return new PresignedAccessResponse(
                            URI.create("https://storage.task24/download"),
                            "GET",
                            Map.of(),
                            Instant.now()
                    );
                }

                @Override
                public void deleteObject(String objectKey) {
                    // No-op test storage.
                }
            };
        }
    }
}

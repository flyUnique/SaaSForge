package io.saasforge.app.db;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.application.chart.BiChartApplicationService;
import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.dashboard.BiDashboardApplicationService;
import io.saasforge.bi.application.semantic.BiSemanticApplicationService;
import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.domain.dashboard.DashboardLayout;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartEntityConverter;
import io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartVersionEntity;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardEntityConverter;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardFilterBindingEntity;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardFilterEntity;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardWidgetEntity;
import io.saasforge.bi.adapter.persistence.mybatis.dataset.BiDatasetEntityConverter;
import io.saasforge.bi.adapter.persistence.mybatis.semantic.BiSemanticEntityConverter;
import io.saasforge.bi.application.common.BiRepositoryConflictException;
import io.saasforge.bi.application.common.BiRepositoryTransactionRequiredException;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDashboardRepository;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.domain.chart.BiChart;
import io.saasforge.bi.domain.chart.BiChartDimensionBinding;
import io.saasforge.bi.domain.chart.BiChartDimensionRole;
import io.saasforge.bi.domain.chart.BiChartMetricBinding;
import io.saasforge.bi.domain.chart.BiChartMetricRole;
import io.saasforge.bi.domain.chart.BiChartStyle;
import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.chart.BiChartVersion;
import io.saasforge.bi.domain.dashboard.BiDashboard;
import io.saasforge.bi.domain.dashboard.BiDashboardFilter;
import io.saasforge.bi.domain.dashboard.BiDashboardFilterBinding;
import io.saasforge.bi.domain.dashboard.BiDashboardRendererSpec;
import io.saasforge.bi.domain.dashboard.BiDashboardVersion;
import io.saasforge.bi.domain.dashboard.BiDashboardWidget;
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
import io.saasforge.bi.domain.semantic.TimeGranularity;
import io.saasforge.bi.domain.version.BiValidationIssue;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionAudit;
import io.saasforge.bi.domain.version.BiVersionStatus;
import io.saasforge.cache.adapter.caffeine.CaffeineCacheLayer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers(disabledWithoutDocker = true)
class BiRepositoryIntegrationTest {

    private static final Long APP_ID = 1L;
    private static final Long OTHER_APP_ID = 92002L;
    private static final Instant CREATED_AT = Instant.parse("2026-08-11T00:00:00Z");
    private static final Instant VALIDATED_AT = CREATED_AT.plusSeconds(30);
    private static final Instant PUBLISHED_AT = CREATED_AT.plusSeconds(60);
    private static final String DIGEST = "a".repeat(64);
    private static final String OUTPUT_SCHEMA =
            "[{\"name\":\"value\",\"type\":\"integer\"}]";
    private static final long P_DATASET_ID = 1001L;
    private static final long P_DATASET_V1 = 1011L;
    private static final long P_DATASET_V2 = 1012L;
    private static final long P_DIMENSION_ID = 1401L;
    private static final long P_DIMENSION_V1 = 1411L;
    private static final long P_DIMENSION_V2 = 1412L;
    private static final long P_METRIC_ID = 1501L;
    private static final long P_METRIC_V1 = 1511L;
    private static final long P_METRIC_V2 = 1512L;
    private static final long P_CHART_ID = 1601L;
    private static final long P_CHART_V1 = 1611L;
    private static final long P_CHART_V2 = 1612L;
    private static final long P_DASHBOARD_ID = 1701L;
    private static final long P_DASHBOARD_V1 = 1711L;
    private static final long P_DASHBOARD_V2 = 1712L;

    @Container
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private BiDatasetRepository datasetRepository;

    @Autowired
    private BiSemanticRepository semanticRepository;

    @Autowired
    private BiChartRepository chartRepository;

    @Autowired
    private BiDashboardRepository dashboardRepository;

    @Autowired
    private BiSemanticApplicationService semanticService;

    @Autowired
    private BiChartApplicationService chartService;

    @Autowired
    private BiDashboardApplicationService dashboardService;

    @Autowired
    private CaffeineCacheLayer cacheLocalLayer;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private ObjectMapper objectMapper;

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void cleanBiTables() {
        // Reset only this isolated Testcontainers database; production history guards remain enabled.
        jdbcTemplate.execute("""
                truncate bi_native_publication_withdrawal, bi_native_publication,
                    bi_dashboard_filter_binding, bi_dashboard_filter, bi_dashboard_widget,
                    bi_dashboard_version, bi_dashboard, bi_chart_dimension_binding, bi_chart_metric_binding,
                    bi_chart_version_seal, bi_chart_version, bi_chart, bi_dimension_version_seal,
                    bi_dimension_version, bi_metric_version_seal, bi_metric_version,
                    bi_dimension, bi_metric, bi_dataset_version_seal, bi_dataset_version, bi_dataset cascade
                """);
        // Fixture IDs and version counters are reused, so reset their cached bodies with the database.
        cacheLocalLayer.clear();
        jdbcTemplate.update("""
                insert into sys_app (
                    id, app_code, app_name, app_type, status, config_payload,
                    created_at, updated_at, version_no
                ) values (?, 'bi-repository-test', 'BI repository test', 'BUSINESS', 'ACTIVE',
                    '{}'::jsonb, now(), now(), 0)
                on conflict (id) do nothing
                """, OTHER_APP_ID);
    }

    @Test
    void nativePublicationPreservesDraftAndRestoresPreviousHeadWithMonotonicVersions() {
        datasetRepository.insert(dataset());
        datasetRepository.insertDraftAggregate(datasetDraft());
        semanticRepository.insertMetric(metric());
        semanticRepository.insertMetricDraft(metricDraft());
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.executeWithoutResult(status -> {
            assertThat(datasetRepository.publishNative(publishedDataset(112L, 2), dataset().withInstalledState("已发布数据集", "新说明", 112L, true, 8L, PUBLISHED_AT), null, 0L)).isTrue();
            var nativeMetricDraft = BiMetricVersion.draft(512L, APP_ID, 501L, 2, 101L, 112L,
                    "amount", MetricAggregation.SUM, DimensionValueType.DECIMAL, "0", "HKD",
                    MetricEmptyValuePolicy.ZERO, 7L, CREATED_AT);
            var nativeMetric = nativeMetricDraft.withValidation(new BiValidationResult(true,
                    nativeMetricDraft.contentDigest(), List.of(), VALIDATED_AT), 7L, VALIDATED_AT).publish(7L, PUBLISHED_AT);
            assertThat(semanticRepository.publishNativeMetric(nativeMetric, metric().withInstalledState("已发布指标", "指标说明", nativeMetric.versionId(), true, 7L, PUBLISHED_AT), null, 0L)).isTrue();
            assertThat(datasetRepository.publishNative(publishedDataset(113L, 3), datasetRepository.find(APP_ID, 101L).orElseThrow()
                    .withInstalledState("再次发布", "第二版说明", 113L, true, 8L, PUBLISHED_AT), 112L, 1L)).isTrue();
            var head = datasetRepository.lock(APP_ID, 101L).orElseThrow();
            var current = datasetRepository.findPinnedAggregate(APP_ID, 113L).orElseThrow();
            var prior = datasetRepository.findPinnedAggregate(APP_ID, 112L).orElseThrow();
            assertThat(datasetRepository.restoreNative(head.withPublishedVersion(112L, true, 7L, PUBLISHED_AT),
                    current.archive(7L, PUBLISHED_AT), prior.restorePublished(7L, PUBLISHED_AT), 2L)).isTrue();
        });
        assertThat(datasetRepository.findDraftAggregate(APP_ID, 101L)).contains(datasetDraft());
        assertThat(semanticRepository.findMetricDraftAggregate(APP_ID, 501L)).contains(metricDraft());
        assertThat(datasetRepository.find(APP_ID, 101L).orElseThrow().versionNo()).isEqualTo(3L);
        assertThat(datasetRepository.findCurrentPublishedAggregate(APP_ID, 101L).orElseThrow().versionId()).isEqualTo(112L);
        assertThat(datasetRepository.findPinnedAggregate(APP_ID, 113L).orElseThrow().status()).isEqualTo(BiVersionStatus.ARCHIVED);
        assertThat(semanticRepository.findMetric(APP_ID, 501L).orElseThrow().enabled()).isTrue();
        assertThat(datasetRepository.find(APP_ID, 101L).orElseThrow().name()).isEqualTo("再次发布");
        assertThat(semanticRepository.findMetric(APP_ID, 501L).orElseThrow().description()).isEqualTo("指标说明");
        assertThat(datasetRepository.findCurrentPublishedAggregate(OTHER_APP_ID, 101L)).isEmpty();
    }

    @Test
    void nativePublicationStaleCasLeavesNoOrphanPublishedVersion() {
        datasetRepository.insert(dataset());
        semanticRepository.insertMetric(metric());
        var nativeMetricDraft = BiMetricVersion.draft(512L, APP_ID, 501L, 2, 101L, 112L,
                "amount", MetricAggregation.SUM, DimensionValueType.DECIMAL, "0", "HKD",
                MetricEmptyValuePolicy.ZERO, 7L, CREATED_AT);
        var nativeMetric = nativeMetricDraft.withValidation(new BiValidationResult(true,
                nativeMetricDraft.contentDigest(), List.of(), VALIDATED_AT), 7L, VALIDATED_AT).publish(7L, PUBLISHED_AT);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            assertThat(datasetRepository.publishNative(publishedDataset(112L, 2), dataset().withInstalledState("已发布数据集", "新说明", 112L, true, 8L, PUBLISHED_AT), null, 99L)).isFalse();
            assertThat(semanticRepository.publishNativeMetric(nativeMetric, metric().withInstalledState("已发布指标", "指标说明", nativeMetric.versionId(), true, 7L, PUBLISHED_AT), null, 99L)).isFalse();
        });
        assertThat(datasetRepository.findPinnedAggregate(APP_ID, 112L)).isEmpty();
        assertThat(semanticRepository.findPinnedMetric(APP_ID, 512L)).isEmpty();
    }

    @Test
    void allFourAggregateFamiliesRoundTripWithExactOrderedChildrenAndAppIsolation() {
        insertDependencyChain();

        assertThat(datasetRepository.find(APP_ID, 101L)).contains(dataset());
        assertThat(datasetRepository.findByCode(APP_ID, "SALES")).contains(dataset());
        assertThat(datasetRepository.find(OTHER_APP_ID, 101L)).isEmpty();
        assertThat(datasetRepository.lockDraftAggregate(APP_ID, 111L)).contains(datasetDraft());
        assertThat(datasetRepository.lockDraftAggregate(OTHER_APP_ID, 111L)).isEmpty();

        assertThat(semanticRepository.findDimension(APP_ID, 401L)).contains(dimension());
        assertThat(semanticRepository.findMetric(APP_ID, 501L)).contains(metric());
        assertThat(semanticRepository.findPinnedDimension(APP_ID, 411L))
                .contains(dimensionDraft());
        assertThat(semanticRepository.findPinnedMetric(APP_ID, 511L))
                .contains(metricDraft());

        assertThat(chartRepository.findPinnedAggregate(APP_ID, 611L)).contains(chartDraft());
        assertThat(chartRepository.findPinnedAggregate(APP_ID, 611L).orElseThrow()
                .dimensionBindings())
                .extracting(BiChartDimensionBinding::dimensionVersionId)
                .containsExactly(411L, 415L);
        assertThat(chartRepository.findPinnedAggregate(APP_ID, 611L).orElseThrow().metricBindings())
                .extracting(BiChartMetricBinding::metricVersionId)
                .containsExactly(511L, 512L);
        assertThat(dashboardRepository.lockDraftAggregate(APP_ID, 711L)).contains(dashboardDraft());
        assertThat(dashboardRepository.lockDraftAggregate(APP_ID, 711L).orElseThrow().widgets())
                .extracting(BiDashboardWidget::widgetKey)
                .containsExactly("sales", "trend");
        assertThat(dashboardRepository.lockDraftAggregate(APP_ID, 711L).orElseThrow().filterBindings())
                .containsExactlyElementsOf(dashboardDraft().filterBindings());
    }

    @Test
    void semanticPersistenceAcceptsFrozenBaselineZoneAndRejectsNewerDirtyValue() {
        insertDependencyChain();

        assertThat(semanticRepository.findPinnedDimension(APP_ID, 411L).orElseThrow()
                .analysisTimeZone()).isEqualTo("Asia/Hong_Kong");

        jdbcTemplate.update("""
                update bi_dimension_version
                set analysis_time_zone = 'America/Coyhaique'
                where app_id = ? and id = 411
                """, APP_ID);
        assertThatThrownBy(() -> semanticRepository.findPinnedDimension(APP_ID, 411L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("IANA Zone ID");
    }

    @Test
    void datasetStableLockRequiresARealTransactionAndRemainsAppScoped() {
        insertDependencyChain();

        assertThatThrownBy(() -> semanticRepository.lockDimensions(APP_ID, List.of(401L)))
                .isExactlyInstanceOf(BiRepositoryTransactionRequiredException.class);
        assertThatThrownBy(() -> semanticRepository.lockMetrics(APP_ID, List.of(501L)))
                .isExactlyInstanceOf(BiRepositoryTransactionRequiredException.class);
        assertThatThrownBy(() -> datasetRepository.lock(APP_ID, 101L))
                .isExactlyInstanceOf(BiRepositoryTransactionRequiredException.class)
                .hasMessage("BI repository lock requires an active transaction");

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            assertThat(datasetRepository.lock(APP_ID, 101L)).contains(dataset());
            assertThat(datasetRepository.lock(OTHER_APP_ID, 101L)).isEmpty();
            assertThat(datasetRepository.lock(APP_ID, 999L)).isEmpty();
            assertThat(semanticRepository.lockDimensions(APP_ID, List.of(401L, 401L))).containsExactly(dimension());
            assertThat(semanticRepository.lockMetrics(APP_ID, List.of(501L, 501L))).containsExactly(metric());
            assertThat(semanticRepository.lockDimensions(OTHER_APP_ID, List.of(401L))).isEmpty();
            assertThat(semanticRepository.lockMetrics(OTHER_APP_ID, List.of(501L))).isEmpty();
            assertThat(semanticRepository.lockDimensions(APP_ID, List.of())).isEmpty();
            assertThat(semanticRepository.lockMetrics(APP_ID, List.of())).isEmpty();
        });
    }

    @Test
    void chartLifecycleSeamsRequireTransactionsAndPersistValidationWithoutChangingContent() {
        insertDependencyChain();
        BiChartVersion original = chartRepository.findDraftAggregate(APP_ID, 601L).orElseThrow();
        BiValidationResult validation = new BiValidationResult(
                true, original.contentDigest(), List.of(), VALIDATED_AT);

        assertThatThrownBy(() -> chartRepository.lock(APP_ID, 601L))
                .isExactlyInstanceOf(BiRepositoryTransactionRequiredException.class)
                .hasMessage("BI repository lock requires an active transaction");
        assertThatThrownBy(() -> chartRepository.lockDraftAggregate(APP_ID, 611L))
                .isExactlyInstanceOf(BiRepositoryTransactionRequiredException.class);
        assertThatThrownBy(() -> chartRepository.discardDraft(APP_ID, 611L, 0L))
                .isExactlyInstanceOf(BiRepositoryTransactionRequiredException.class);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            assertThat(chartRepository.lock(APP_ID, 601L)).contains(chart());
            assertThat(chartRepository.lock(OTHER_APP_ID, 601L)).isEmpty();
            assertThat(chartRepository.lock(APP_ID, 999L)).isEmpty();
            assertThat(chartRepository.lockDraftAggregate(APP_ID, 611L)).contains(original);
        });

        assertThat(chartRepository.saveValidation(APP_ID, 611L, validation, 7L, VALIDATED_AT, 99L)).isFalse();
        assertThat(chartRepository.saveValidation(APP_ID, 999999L, validation, 7L, VALIDATED_AT, 0L)).isFalse();
        assertThat(chartRepository.saveValidation(OTHER_APP_ID, 611L, validation, 7L, VALIDATED_AT, original.versionNo())).isFalse();
        assertThat(chartRepository.saveValidation(APP_ID, 611L, validation, 7L, VALIDATED_AT, original.versionNo())).isTrue();
        BiChartVersion validated = chartRepository.findDraftAggregate(APP_ID, 601L).orElseThrow();
        assertThat(validated.validation()).isEqualTo(validation);
        assertThat(validated.datasetVersionId()).isEqualTo(original.datasetVersionId());
        assertThat(validated.dimensionBindings()).isEqualTo(original.dimensionBindings());
        assertThat(validated.metricBindings()).isEqualTo(original.metricBindings());
        assertThat(validated.sort()).isEqualTo(original.sort());
        assertThat(validated.style()).isEqualTo(original.style());
        BiValidationResult earlierValidation = new BiValidationResult(
                true, original.contentDigest(), List.of(), CREATED_AT);
        assertThat(chartRepository.saveValidation(APP_ID, 611L, earlierValidation, 7L, CREATED_AT, validated.versionNo()))
                .isFalse();
        assertThat(jdbcTemplate.queryForObject("""
                select count(*) from bi_chart_dimension_binding
                where chart_version_id = 611 and time_granularity is null
                """, Long.class)).isEqualTo(2L);

        BiChartVersion published = validated.publish(7L, PUBLISHED_AT);
        assertThat(Boolean.TRUE.equals(new TransactionTemplate(transactionManager).execute(
                status -> chartRepository.publish(
                        APP_ID, 601L, published, null, 0L)))).isTrue();
        BiChartVersion reloadedPublished = chartRepository.findPinnedAggregate(
                APP_ID, 611L).orElseThrow();
        assertThat(reloadedPublished.status()).isEqualTo(BiVersionStatus.PUBLISHED);
        assertThat(chartRepository.saveValidation(APP_ID, 611L, validation, 7L, PUBLISHED_AT.plusSeconds(1), reloadedPublished.versionNo())).isFalse();
    }

    @Test
    void dashboardLifecycleSeamsRequireTransactionsAndPersistValidationWithoutChangingContent() {
        insertDependencyChain();

        assertThatThrownBy(() -> dashboardRepository.lock(APP_ID, 701L))
                .isExactlyInstanceOf(BiRepositoryTransactionRequiredException.class)
                .hasMessage("BI repository lock requires an active transaction");
        assertThatThrownBy(() -> dashboardRepository.findDraftAggregate(APP_ID, 701L))
                .isExactlyInstanceOf(BiRepositoryTransactionRequiredException.class);
        assertThatThrownBy(() -> dashboardRepository.discardDraft(
                APP_ID, 711L, 0L))
                .isExactlyInstanceOf(BiRepositoryTransactionRequiredException.class);
        BiDashboardVersion original = new TransactionTemplate(transactionManager).execute(
                status -> dashboardRepository.findDraftAggregate(
                        APP_ID, 701L).orElseThrow());
        BiValidationResult validation = new BiValidationResult(
                true, original.contentDigest(), List.of(), VALIDATED_AT);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            assertThat(dashboardRepository.lock(APP_ID, 701L))
                    .contains(dashboard());
            assertThat(dashboardRepository.lock(OTHER_APP_ID, 701L)).isEmpty();
            assertThat(dashboardRepository.lock(APP_ID, 999L)).isEmpty();
            assertThat(dashboardRepository.lockDraftAggregate(APP_ID, 711L))
                    .contains(original);
            assertThat(dashboardRepository.saveValidation(APP_ID, 711L, validation, 7L, VALIDATED_AT, 0L)).isTrue();
        });

        BiDashboardVersion after = new TransactionTemplate(transactionManager).execute(
                status -> dashboardRepository.findDraftAggregate(
                        APP_ID, 701L).orElseThrow());
        assertThat(after.validation()).isEqualTo(validation);
        assertThat(after.widgets()).isEqualTo(original.widgets());
        assertThat(after.filters()).isEqualTo(original.filters());
        assertThat(after.filterBindings()).isEqualTo(original.filterBindings());
    }

    @Test
    void chartDraftReplacementRollsBackParentAndChildrenAfterConstraintInsertFailure() {
        insertDependencyChain();
        BiChartVersion original = chartRepository.findPinnedAggregate(APP_ID, 611L).orElseThrow();
        BiChartVersion invalidReplacement = new BiChartVersion(
                original.versionId(), original.appId(), original.chartId(), original.revisionNo(),
                original.status(), original.datasetVersionId(), BiChartType.BAR,
                List.of(new BiChartDimensionBinding(
                        415L, BiChartDimensionRole.CATEGORY, 0, null)),
                List.of(new BiChartMetricBinding(
                        999999L, BiChartMetricRole.VALUE, 0)),
                null, 5, original.style(), "b".repeat(64), null,
                new BiVersionAudit(original.audit().createdBy(), null, original.audit().createdAt(), original.audit().updatedAt().plusSeconds(1), null, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, original.audit().createdBy()),
                original.versionNo());

        // Inject a database write failure after the parent update and old-child deletion.
        // The rollback contract must work independently of referential constraints.
        jdbcTemplate.execute("alter table bi_chart_metric_binding add constraint test_reject_metric_write check (metric_version_id <> 999999)");
        try {
            assertThatThrownBy(() -> new TransactionTemplate(transactionManager).execute(status ->
                    chartRepository.replaceDraftAggregate(invalidReplacement, original.versionNo())))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("test_reject_metric_write");
        } finally {
            jdbcTemplate.execute("alter table bi_chart_metric_binding drop constraint test_reject_metric_write");
        }

        BiChartVersion reloaded = chartRepository.findPinnedAggregate(
                APP_ID, original.versionId()).orElseThrow();
        assertThat(reloaded).isEqualTo(original);
        assertThat(jdbcTemplate.queryForObject("""
                select count(*) from bi_chart_dimension_binding
                where app_id = ? and chart_version_id = ?
                """, Long.class, APP_ID, original.versionId()))
                .isEqualTo(original.dimensionBindings().size());
        assertThat(jdbcTemplate.queryForObject("""
                select count(*) from bi_chart_metric_binding
                where app_id = ? and chart_version_id = ?
                """, Long.class, APP_ID, original.versionId()))
                .isEqualTo(original.metricBindings().size());
    }

    @Test
    void bootObjectMapperPayloadsRejectUnknownDuplicateAndTrailingJsonWithoutLeakingInput() {
        BiChartEntityConverter chartConverter = new BiChartEntityConverter(objectMapper);
        BiChartVersion jsonChart = new BiChartVersion(
                619L, APP_ID, 601L, 1, BiVersionStatus.DRAFT, 111L, BiChartType.KPI,
                List.of(), List.of(), null, null, defaultChartStyle(),
                DIGEST, null, draftAudit(), 0L);
        BiChartVersionEntity defaults = chartConverter.toEntity(jsonChart);
        defaults.setSortPayload("{}");
        defaults.setStylePayload("{}");
        BiChartVersion defaulted = chartConverter.toDomain(defaults, List.of(), List.of());
        assertThat(defaulted.sort()).isNull();
        assertThat(defaulted.style()).isEqualTo(BiChartStyle.defaults());

        BiChartVersionEntity unknownStyle = chartConverter.toEntity(jsonChart);
        unknownStyle.setStylePayload("{\"legend\":false,\"tooltip\":true,"
                + "\"labels\":false,\"colors\":[],\"decimalScale\":null,"
                + "\"rawSecret\":\"do-not-leak\"}");
        assertThatThrownBy(() -> chartConverter.toDomain(
                unknownStyle, List.of(), List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("stylePayload is malformed or unsupported")
                .message().doesNotContain("rawSecret", "do-not-leak");

        BiChartVersionEntity unknownSort = chartConverter.toEntity(jsonChart);
        unknownSort.setSortPayload("{\"target\":\"METRIC\",\"bindingOrder\":0,"
                + "\"direction\":\"ASC\",\"nullOrder\":\"LAST\","
                + "\"rendererField\":true}");
        assertThatThrownBy(() -> chartConverter.toDomain(
                unknownSort, List.of(), List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("sortPayload is malformed or unsupported");

        BiChartVersionEntity duplicate = chartConverter.toEntity(jsonChart);
        duplicate.setStylePayload("{\"legend\":false,\"legend\":true,"
                + "\"tooltip\":true,\"labels\":false,\"colors\":[],"
                + "\"decimalScale\":null}");
        assertThatThrownBy(() -> chartConverter.toDomain(
                duplicate, List.of(), List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("stylePayload is malformed or unsupported");

        BiChartVersionEntity trailing = chartConverter.toEntity(jsonChart);
        trailing.setStylePayload("{} true");
        assertThatThrownBy(() -> chartConverter.toDomain(
                trailing, List.of(), List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("stylePayload is malformed or unsupported");

        BiDatasetEntityConverter datasetConverter = new BiDatasetEntityConverter(objectMapper);
        assertThat(datasetConverter.toDomain(datasetConverter.toEntity(datasetDraft())))
                .isEqualTo(datasetDraft());
        BiSemanticEntityConverter semanticConverter = new BiSemanticEntityConverter(objectMapper);
        assertThat(semanticConverter.toDomain(semanticConverter.toEntity(dimensionDraft())))
                .isEqualTo(dimensionDraft());
        BiDashboardEntityConverter dashboardConverter =
                new BiDashboardEntityConverter(objectMapper);
        BiDashboardVersion dashboard = dashboardDraft();
        List<BiDashboardWidgetEntity> widgets = dashboardConverter.toWidgetEntities(dashboard);
        List<BiDashboardFilterEntity> filters = dashboardConverter.toFilterEntities(dashboard);
        List<BiDashboardFilterBindingEntity> bindings = dashboardConverter.toBindingEntities(
                dashboard, widgets, filters, chartId -> 111L);
        assertThat(dashboardConverter.toDomain(
                dashboardConverter.toEntity(dashboard), widgets, filters, bindings))
                .isEqualTo(dashboard);
    }

    @Test
    void listCountBoundsStableCasAndDraftCasAreAppScopedAndSymmetric() {
        datasetRepository.insert(dataset());
        datasetRepository.insertDraftAggregate(datasetDraft());

        assertThat(datasetRepository.count(APP_ID, "sale", false, BiVersionStatus.DRAFT)).isOne();
        assertThat(datasetRepository.list(
                APP_ID, "sale", false, BiVersionStatus.DRAFT, 0, 100))
                .containsExactly(dataset());
        assertThat(datasetRepository.count(OTHER_APP_ID, "sale", false, BiVersionStatus.DRAFT))
                .isZero();
        assertThatThrownBy(() -> datasetRepository.list(APP_ID, null, null, null, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> datasetRepository.list(APP_ID, null, null, null, 0, 101))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> datasetRepository.list(APP_ID, null, null, null, -1, 1))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(datasetRepository.updateDatasetMetadata(
                OTHER_APP_ID, 101L, "Cross app", null, 8L, CREATED_AT.plusSeconds(1), 0L))
                .isFalse();
        assertThat(datasetRepository.updateDatasetMetadata(
                APP_ID, 101L, "Renamed", null, 8L, CREATED_AT.plusSeconds(1), 9L))
                .isFalse();
        assertThat(datasetRepository.find(APP_ID, 101L).orElseThrow().name()).isEqualTo("Sales");
        assertThat(datasetRepository.findCurrentPublishedAggregate(APP_ID, 101L)).isEmpty();
        assertThat(datasetRepository.findPinnedAggregate(APP_ID, 111L)).contains(datasetDraft());
        assertThat(datasetRepository.updateDatasetMetadata(
                APP_ID, 101L, "Renamed", "Updated", 8L, CREATED_AT.plusSeconds(1), 0L))
                .isTrue();
        assertThat(datasetRepository.updateDatasetEnabled(
                OTHER_APP_ID, 101L, false, 8L, CREATED_AT.plusSeconds(2), 1L)).isFalse();
        assertThat(datasetRepository.updateDatasetEnabled(
                APP_ID, 101L, false, 8L, CREATED_AT.plusSeconds(2), 0L)).isFalse();
        assertThat(datasetRepository.updateDatasetEnabled(
                APP_ID, 101L, false, 8L, CREATED_AT.plusSeconds(2), 1L)).isTrue();
        assertThat(datasetRepository.find(APP_ID, 101L).orElseThrow())
                .extracting(BiDataset::name, BiDataset::description, BiDataset::versionNo)
                .containsExactly("Renamed", "Updated", 2L);

        BiDatasetVersion replacement = new BiDatasetVersion(
                111L, APP_ID, 101L, 1, BiVersionStatus.DRAFT,
                201L, 202L, DIGEST, 301L, 302L, DIGEST,
                "{\"type\":\"object\"}", OUTPUT_SCHEMA, List.of(),
                "order", BiDataScopeEnforcement.SQL_GUARD, DIGEST,
                200, 10, 180, "b".repeat(64), null,
                new BiVersionAudit(7L, null, CREATED_AT, CREATED_AT.plusSeconds(2), null, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 7L), 0L);
        assertThat(datasetRepository.replaceDraftAggregate(replacement, 99L)).isFalse();
        assertThat(datasetRepository.lockDraftAggregate(APP_ID, 111L)).contains(datasetDraft());
        assertThat(datasetRepository.replaceDraftAggregate(replacement, 0L)).isTrue();
        assertThat(datasetRepository.lockDraftAggregate(APP_ID, 111L).orElseThrow().versionNo())
                .isOne();
    }

    @Test
    void oneDraftAndDiscardOnlyDraftConstraintsRemainAuthoritative() {
        datasetRepository.insert(dataset());
        datasetRepository.insertDraftAggregate(datasetDraft());

        assertThat(datasetRepository.findDraftAggregate(APP_ID, 101L))
                .contains(datasetDraft());
        assertThat(datasetRepository.findDraftAggregate(OTHER_APP_ID, 101L)).isEmpty();

        assertThatThrownBy(() -> datasetRepository.insertDraftAggregate(new BiDatasetVersion(
                112L, APP_ID, 101L, 2, BiVersionStatus.DRAFT,
                201L, 202L, DIGEST, 301L, 302L, DIGEST, "{}", OUTPUT_SCHEMA, List.of(),
                "order", BiDataScopeEnforcement.SQL_GUARD, DIGEST,
                100, 10, 180, DIGEST, null, draftAudit(), 0L)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(datasetRepository.discardDraft(OTHER_APP_ID, 111L, 0L)).isFalse();
        assertThat(datasetRepository.discardDraft(APP_ID, 111L, 99L)).isFalse();
        assertThat(datasetRepository.discardDraft(APP_ID, 111L, 0L)).isTrue();
        assertThat(datasetRepository.findPinnedAggregate(APP_ID, 111L)).isEmpty();
    }

    @Test
    void datasetValidationRoundTripsWithoutChangingContentAndRejectsStaleNonDraftAndCrossApp() {
        datasetRepository.insert(dataset());
        datasetRepository.insertDraftAggregate(datasetDraft());
        BiDatasetVersion before = datasetRepository.lockDraftAggregate(APP_ID, 111L).orElseThrow();
        BiValidationResult invalid = new BiValidationResult(
                false, DIGEST,
                List.of(new BiValidationIssue(
                        "BI_DATASET_PARAMETER_MISSING", "Required parameter is missing", "to")),
                VALIDATED_AT);

        assertThat(datasetRepository.saveValidation(OTHER_APP_ID, 111L, invalid, 7L, VALIDATED_AT, 0L)).isFalse();
        assertThat(datasetRepository.saveValidation(APP_ID, 111L, invalid, 7L, VALIDATED_AT, 99L)).isFalse();
        assertThat(datasetRepository.saveValidation(APP_ID, 111L, invalid, 7L, VALIDATED_AT, 0L)).isTrue();
        BiDatasetVersion invalidReloaded = datasetRepository
                .lockDraftAggregate(APP_ID, 111L).orElseThrow();
        assertThat(invalidReloaded.validation()).isEqualTo(invalid);
        assertThat(invalidReloaded.versionNo()).isOne();
        assertDatasetDefinitionUnchanged(before, invalidReloaded);

        BiValidationResult valid = new BiValidationResult(true, DIGEST, List.of(),
                VALIDATED_AT.plusSeconds(1));
        assertThat(datasetRepository.saveValidation(APP_ID, 111L, valid, 7L, VALIDATED_AT.plusSeconds(1), 1L)).isTrue();
        BiDatasetVersion validReloaded = datasetRepository
                .lockDraftAggregate(APP_ID, 111L).orElseThrow();
        assertThat(validReloaded.validation()).isEqualTo(valid);
        assertThat(validReloaded.versionNo()).isEqualTo(2L);
        assertDatasetDefinitionUnchanged(before, validReloaded);

        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        assertThat(Boolean.TRUE.equals(transaction.execute(status -> datasetRepository.publish(
                APP_ID, 101L, new BiDatasetVersion(
                        validReloaded.versionId(), validReloaded.appId(), validReloaded.datasetId(),
                        validReloaded.revisionNo(), BiVersionStatus.PUBLISHED,
                        validReloaded.exchangeQueryId(), validReloaded.exchangeQueryVersionId(),
                        validReloaded.exchangeQueryDigest(), validReloaded.exchangeDataSourceId(),
                        validReloaded.exchangeDataSourceVersionId(),
                        validReloaded.exchangeDataSourceDigest(),
                        validReloaded.parameterSchemaSnapshot(), validReloaded.outputSchemaSnapshot(),
                        validReloaded.parameterBindings(), validReloaded.dataScopeResourceCode(),
                        validReloaded.dataScopeEnforcement(),
                        validReloaded.querySecurityScopeContractDigest(), validReloaded.maxRows(),
                        validReloaded.queryTimeoutSeconds(), validReloaded.cacheTtlSeconds(),
                        validReloaded.contentDigest(), validReloaded.validation(),
                        new BiVersionAudit(7L, 8L, CREATED_AT, VALIDATED_AT.plusSeconds(2), VALIDATED_AT.plusSeconds(2), io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 8L),
                        validReloaded.versionNo()), null, 0L)))).isTrue();
        assertThat(datasetRepository.saveValidation(APP_ID, 111L, valid, 7L, VALIDATED_AT.plusSeconds(3), 3L)).isFalse();
    }

    @Test
    void datasetValidationRejectsAuditTimestampRegression() {
        datasetRepository.insert(dataset());
        datasetRepository.insertDraftAggregate(datasetDraft());
        BiValidationResult first = new BiValidationResult(
                false, DIGEST,
                List.of(new BiValidationIssue(
                        "BI_DATASET_PARAMETER_MISSING", "Required parameter is missing", "to")),
                VALIDATED_AT);

        assertThat(datasetRepository.saveValidation(APP_ID, 111L, first, 7L, PUBLISHED_AT, 0L)).isTrue();

        BiValidationResult laterValidation = new BiValidationResult(
                true, DIGEST, List.of(), VALIDATED_AT.plusSeconds(1));
        assertThat(datasetRepository.saveValidation(APP_ID, 111L, laterValidation, 7L, VALIDATED_AT.plusSeconds(1), 1L)).isFalse();
        assertThat(datasetRepository.lockDraftAggregate(APP_ID, 111L).orElseThrow().validation())
                .isEqualTo(first);
    }

    @Test
    void datasetWritesRejectBackwardAuditTimeWithoutChangingStoredContent() {
        datasetRepository.insert(dataset());
        datasetRepository.insertDraftAggregate(datasetDraft());

        assertThat(datasetRepository.updateDatasetMetadata(
                APP_ID, 101L, "Newer", null, 8L, CREATED_AT.plusSeconds(20), 0L)).isTrue();
        assertThat(datasetRepository.updateDatasetMetadata(
                APP_ID, 101L, "Older", null, 8L, CREATED_AT.plusSeconds(5), 1L)).isFalse();
        assertThat(datasetRepository.updateDatasetEnabled(
                APP_ID, 101L, true, 8L, CREATED_AT.plusSeconds(5), 1L)).isFalse();
        assertThat(datasetRepository.find(APP_ID, 101L).orElseThrow())
                .extracting(BiDataset::name, BiDataset::enabled, BiDataset::updatedAt,
                        BiDataset::versionNo)
                .containsExactly("Newer", false, CREATED_AT.plusSeconds(20), 1L);

        BiDatasetVersion newer = new BiDatasetVersion(
                111L, APP_ID, 101L, 1, BiVersionStatus.DRAFT,
                201L, 202L, DIGEST, 301L, 302L, DIGEST,
                "{\"type\":\"object\"}", OUTPUT_SCHEMA, List.of(),
                "order", BiDataScopeEnforcement.SQL_GUARD, DIGEST,
                200, 10, 180, "b".repeat(64), null,
                new BiVersionAudit(7L, null, CREATED_AT, CREATED_AT.plusSeconds(10), null, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 7L), 1L);
        assertThat(datasetRepository.replaceDraftAggregate(newer, 0L)).isTrue();
        BiDatasetVersion older = new BiDatasetVersion(
                newer.versionId(), newer.appId(), newer.datasetId(), newer.revisionNo(),
                newer.status(), newer.exchangeQueryId(), newer.exchangeQueryVersionId(),
                newer.exchangeQueryDigest(), newer.exchangeDataSourceId(),
                newer.exchangeDataSourceVersionId(), newer.exchangeDataSourceDigest(),
                newer.parameterSchemaSnapshot(), newer.outputSchemaSnapshot(),
                newer.parameterBindings(), newer.dataScopeResourceCode(),
                newer.dataScopeEnforcement(), newer.querySecurityScopeContractDigest(),
                300, newer.queryTimeoutSeconds(), newer.cacheTtlSeconds(), "c".repeat(64),
                null, new BiVersionAudit(7L, null, CREATED_AT, CREATED_AT.plusSeconds(5), null, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 7L), 2L);
        assertThat(datasetRepository.replaceDraftAggregate(older, 1L)).isFalse();
        BiDatasetVersion stored = datasetRepository.lockDraftAggregate(APP_ID, 111L).orElseThrow();
        assertThat(stored.maxRows()).isEqualTo(200);
        assertThat(stored.audit().updatedAt()).isEqualTo(CREATED_AT.plusSeconds(10));

        BiDatasetVersion publishWithOldClock = newer.withValidation(new BiValidationResult(true, newer.contentDigest(), List.of(),
                        CREATED_AT.plusSeconds(11)), 7L, CREATED_AT.plusSeconds(11))
                .publish(8L, CREATED_AT.plusSeconds(12));
        Boolean published = new TransactionTemplate(transactionManager).execute(status ->
                datasetRepository.publish(APP_ID, 101L, publishWithOldClock,
                        null, 1L));
        assertThat(published).isFalse();
        assertThat(datasetRepository.find(APP_ID, 101L).orElseThrow()
                .currentPublishedVersionId()).isNull();
    }

    @Test
    void publishArchivesPriorVersionSwapsPointerAndKeepsPinnedHistoryReadable() {
        datasetRepository.insert(dataset());
        datasetRepository.insertDraftAggregate(datasetDraft(validValidation()));

        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        assertThat(Boolean.TRUE.equals(transaction.execute(status -> datasetRepository.publish(
                APP_ID, 101L, publishedDataset(111L, 1), null, 0L)))).isTrue();
        assertThat(datasetRepository.findCurrentPublishedAggregate(APP_ID, 101L))
                .get().extracting(BiDatasetVersion::versionId).isEqualTo(111L);
        assertThat(datasetRepository.find(APP_ID, 101L).orElseThrow().versionNo()).isOne();
        assertThat(datasetRepository.lockDraftAggregate(APP_ID, 111L)).isEmpty();
        assertThat(datasetRepository.replaceDraftAggregate(datasetDraft(), 1L)).isFalse();
        assertThat(datasetRepository.discardDraft(APP_ID, 111L, 1L)).isFalse();

        datasetRepository.insertDraftAggregate(datasetDraft(112L, 2, validValidation()));
        assertThat(Boolean.TRUE.equals(transaction.execute(status -> datasetRepository.publish(
                APP_ID, 101L, publishedDataset(112L, 2), 111L, 1L)))).isTrue();

        assertThat(datasetRepository.findCurrentPublishedAggregate(APP_ID, 101L))
                .get().extracting(BiDatasetVersion::versionId).isEqualTo(112L);
        assertThat(datasetRepository.findPinnedAggregate(APP_ID, 111L).orElseThrow().status())
                .isEqualTo(BiVersionStatus.ARCHIVED);
        assertThat(datasetRepository.findPinnedAggregate(APP_ID, 112L).orElseThrow().status())
                .isEqualTo(BiVersionStatus.PUBLISHED);
    }

    @Test
    void datasetPublishPersistsTheFinalAuditUpdateTimeOnTheStableResource() {
        datasetRepository.insert(dataset());
        datasetRepository.insertDraftAggregate(datasetDraft(validValidation()));
        BiDatasetVersion source = publishedDataset(111L, 1);
        Instant finalUpdatedAt = source.audit().publishedAt().plusSeconds(5);
        BiDatasetVersion published = new BiDatasetVersion(
                source.versionId(), source.appId(), source.datasetId(), source.revisionNo(),
                source.status(), source.exchangeQueryId(), source.exchangeQueryVersionId(),
                source.exchangeQueryDigest(), source.exchangeDataSourceId(),
                source.exchangeDataSourceVersionId(), source.exchangeDataSourceDigest(),
                source.parameterSchemaSnapshot(), source.outputSchemaSnapshot(),
                source.parameterBindings(), source.dataScopeResourceCode(),
                source.dataScopeEnforcement(), source.querySecurityScopeContractDigest(),
                source.maxRows(), source.queryTimeoutSeconds(), source.cacheTtlSeconds(),
                source.contentDigest(), source.validation(), new BiVersionAudit(source.audit().createdBy(), source.audit().publishedBy(), source.audit().createdAt(), finalUpdatedAt, source.audit().publishedAt(), io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, source.audit().publishedBy()), source.versionNo());

        Boolean result = new TransactionTemplate(transactionManager).execute(status ->
                datasetRepository.publish(APP_ID, 101L, published, null, 0L));

        assertThat(result).isTrue();
        assertThat(datasetRepository.find(APP_ID, 101L).orElseThrow().updatedAt())
                .isEqualTo(finalUpdatedAt);
    }

    @Test
    void firstPublishStableCasConflictCommitsWithoutMutatingAnyVersionFamily() {
        insertValidatedPublishChain();
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        for (PublishFixture fixture : publishFixtures()) {
            Boolean published = transaction.execute(status ->
                    fixture.first().publish(99L, 0L, null));
            assertThat(published).as(fixture.name()).isFalse();
            assertUnpublished(fixture);
        }
    }

    @Test
    void replacementPublishStableCasConflictCommitsWithPriorAndDraftUnchanged() {
        insertValidatedPublishChain();
        publishAllFirstVersions();
        insertSecondValidatedPublishChain();
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        for (PublishFixture fixture : publishFixtures()) {
            Boolean published = transaction.execute(status -> fixture.second().publish(
                    99L, 0L, fixture.firstVersionId()));
            assertThat(published).as(fixture.name()).isFalse();
            assertThat(fixture.currentVersionId().get()).as(fixture.name())
                    .isEqualTo(fixture.firstVersionId());
            assertThat(fixture.stableVersionNo().get()).as(fixture.name()).isOne();
            assertThat(fixture.versionStatus().apply(fixture.firstVersionId()))
                    .as(fixture.name()).isEqualTo(BiVersionStatus.PUBLISHED);
            assertThat(fixture.versionStatus().apply(fixture.secondVersionId()))
                    .as(fixture.name()).isEqualTo(BiVersionStatus.DRAFT);
        }
    }

    @Test
    void publishThrowsAfterStableCasWhenVersionCasFailsAndTransactionRollsBack() {
        insertValidatedPublishChain();
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        for (PublishFixture fixture : publishFixtures()) {
            assertThatThrownBy(() -> transaction.execute(status ->
                    fixture.first().publish(0L, 99L, null)))
                    .as(fixture.name())
                    .isInstanceOf(BiRepositoryConflictException.class);
            assertUnpublished(fixture);
        }
    }

    @Test
    void publishThrowsWhenArchiveCasFailsAndRollsBackStableAndDraftMutations() {
        insertValidatedPublishChain();
        publishAllFirstVersions();
        insertSecondValidatedPublishChain();
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        for (PublishFixture fixture : publishFixtures()) {
            assertThatThrownBy(() -> transaction.execute(status -> {
                jdbcTemplate.update("update " + versionTable(fixture.name())
                                + " set status = 'ARCHIVED' where app_id = ? and id = ?",
                        APP_ID, fixture.firstVersionId());
                return fixture.second().publish(1L, 0L, fixture.firstVersionId());
            })).as(fixture.name()).isInstanceOf(BiRepositoryConflictException.class);
            assertThat(fixture.currentVersionId().get()).as(fixture.name())
                    .isEqualTo(fixture.firstVersionId());
            assertThat(fixture.stableVersionNo().get()).as(fixture.name()).isOne();
            assertThat(fixture.versionStatus().apply(fixture.firstVersionId()))
                    .as(fixture.name()).isEqualTo(BiVersionStatus.PUBLISHED);
            assertThat(fixture.versionStatus().apply(fixture.secondVersionId()))
                    .as(fixture.name()).isEqualTo(BiVersionStatus.DRAFT);
        }
    }

    @Test
    void publishWithoutSurroundingTransactionFailsClosedBeforePartialState() {
        insertValidatedPublishChain();

        for (PublishFixture fixture : publishFixtures()) {
            assertThatThrownBy(() -> fixture.first().publish(0L, 0L, null))
                    .as(fixture.name())
                    .isExactlyInstanceOf(BiRepositoryTransactionRequiredException.class);
            assertUnpublished(fixture);
        }
    }

    @Test
    void databaseRejectsDraftPublishedPointersAndArchivingTheCurrentVersionForEveryFamily() {
        insertValidatedPublishChain();

        for (PublishFixture fixture : publishFixtures()) {
            String stableTable = versionTable(fixture.name()).replace("_version", "");
            assertThatThrownBy(() -> jdbcTemplate.update("update " + stableTable
                            + " set current_published_version_id = ? where app_id = ? and id = "
                            + "(select " + fixture.name().toLowerCase(java.util.Locale.ROOT)
                            + "_id from " + versionTable(fixture.name()) + " where app_id = ? and id = ?)",
                    fixture.firstVersionId(), APP_ID, APP_ID, fixture.firstVersionId()))
                    .as(fixture.name())
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("current version must be PUBLISHED");
            assertUnpublished(fixture);
        }

        publishAllFirstVersions();
        for (PublishFixture fixture : publishFixtures()) {
            assertThatThrownBy(() -> jdbcTemplate.update("update " + versionTable(fixture.name())
                            + " set status = 'ARCHIVED' where app_id = ? and id = ?",
                    APP_ID, fixture.firstVersionId()))
                    .as(fixture.name())
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("pointed version must remain PUBLISHED");
            assertThat(fixture.currentVersionId().get()).as(fixture.name())
                    .isEqualTo(fixture.firstVersionId());
            assertThat(fixture.versionStatus().apply(fixture.firstVersionId()))
                    .as(fixture.name()).isEqualTo(BiVersionStatus.PUBLISHED);
        }
    }

    @Test
    void everyVersionFamilyPublishesFirstAndReplacementWithPinnedHistory() {
        insertValidatedPublishChain();
        publishAllFirstVersions();

        for (PublishFixture fixture : publishFixtures()) {
            assertThat(fixture.currentVersionId().get()).as(fixture.name())
                    .isEqualTo(fixture.firstVersionId());
            assertThat(fixture.versionStatus().apply(fixture.firstVersionId()))
                    .as(fixture.name()).isEqualTo(BiVersionStatus.PUBLISHED);
        }
        assertThat(datasetRepository.findCurrentPublishedAggregate(APP_ID, P_DATASET_ID))
                .get().extracting(BiDatasetVersion::versionId).isEqualTo(P_DATASET_V1);
        assertThat(semanticRepository.findCurrentPublishedDimension(APP_ID, P_DIMENSION_ID))
                .get().extracting(BiDimensionVersion::versionId).isEqualTo(P_DIMENSION_V1);
        assertThat(semanticRepository.findCurrentPublishedMetric(APP_ID, P_METRIC_ID))
                .get().extracting(BiMetricVersion::versionId).isEqualTo(P_METRIC_V1);
        assertThat(chartRepository.findCurrentPublishedAggregate(APP_ID, P_CHART_ID))
                .get().extracting(BiChartVersion::versionId).isEqualTo(P_CHART_V1);
        assertThat(dashboardRepository.findCurrentPublishedAggregate(APP_ID, P_DASHBOARD_ID))
                .get().extracting(BiDashboardVersion::versionId).isEqualTo(P_DASHBOARD_V1);
        assertThat(datasetRepository.lockDraftAggregate(APP_ID, P_DATASET_V1)).isEmpty();
        assertThat(semanticRepository.findDimensionDraftAggregate(
                APP_ID, P_DIMENSION_ID)).isEmpty();
        assertThat(semanticRepository.findMetricDraftAggregate(APP_ID, P_METRIC_ID)).isEmpty();
        assertThat(chartRepository.findDraftAggregate(APP_ID, P_CHART_ID)).isEmpty();
        assertThat(dashboardRepository.lockDraftAggregate(APP_ID, P_DASHBOARD_V1)).isEmpty();
        assertThat(datasetRepository.replaceDraftAggregate(matrixDatasetVersion(
                P_DATASET_V1, 1, BiVersionStatus.DRAFT, 1L), 1L)).isFalse();
        assertThat(semanticRepository.replaceDimensionDraft(matrixDimensionVersion(
                P_DIMENSION_V1, 1, P_DATASET_V1, BiVersionStatus.DRAFT, 1L), 1L)).isFalse();
        assertThat(semanticRepository.replaceMetricDraft(matrixMetricVersion(
                P_METRIC_V1, 1, P_DATASET_V1, BiVersionStatus.DRAFT, 1L), 1L)).isFalse();
        BiChartVersion publishedChartSnapshot = chartRepository.findPinnedAggregate(
                APP_ID, P_CHART_V1).orElseThrow();
        BiDashboardVersion publishedDashboardSnapshot = dashboardRepository.findPinnedAggregate(
                APP_ID, P_DASHBOARD_V1).orElseThrow();
        assertThat(chartRepository.replaceDraftAggregate(matrixChartVersion(
                P_CHART_V1, 1, P_DATASET_V1, P_DIMENSION_V1, P_METRIC_V1,
                BiVersionStatus.DRAFT, 1L), 1L)).isFalse();
        assertThat(dashboardRepository.replaceDraftAggregate(matrixDashboardVersion(
                P_DASHBOARD_V1, 1, P_CHART_V1, P_DIMENSION_V1,
                BiVersionStatus.DRAFT, 1L), 1L)).isFalse();
        assertThat(chartRepository.findPinnedAggregate(APP_ID, P_CHART_V1))
                .contains(publishedChartSnapshot);
        assertThat(dashboardRepository.findPinnedAggregate(APP_ID, P_DASHBOARD_V1))
                .contains(publishedDashboardSnapshot);
        assertThat(datasetRepository.discardDraft(APP_ID, P_DATASET_V1, 1L)).isFalse();
        assertThat(semanticRepository.discardDimensionDraft(APP_ID, P_DIMENSION_V1, 1L)).isFalse();
        assertThat(semanticRepository.discardMetricDraft(APP_ID, P_METRIC_V1, 1L)).isFalse();
        Boolean chartDiscarded = new TransactionTemplate(transactionManager).execute(status ->
                chartRepository.discardDraft(APP_ID, P_CHART_V1, 1L));
        assertThat(chartDiscarded).isFalse();
        Boolean dashboardDiscarded = new TransactionTemplate(transactionManager).execute(status ->
                dashboardRepository.discardDraft(APP_ID, P_DASHBOARD_V1, 1L));
        assertThat(dashboardDiscarded).isFalse();

        insertSecondValidatedPublishChain();
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        for (PublishFixture fixture : publishFixtures()) {
            Boolean published = transaction.execute(status -> fixture.second().publish(
                    1L, 0L, fixture.firstVersionId()));
            assertThat(published).as(fixture.name()).isTrue();
            assertThat(fixture.currentVersionId().get()).as(fixture.name())
                    .isEqualTo(fixture.secondVersionId());
            assertThat(fixture.stableVersionNo().get()).as(fixture.name()).isEqualTo(2L);
            assertThat(fixture.versionStatus().apply(fixture.firstVersionId()))
                    .as(fixture.name()).isEqualTo(BiVersionStatus.ARCHIVED);
            assertThat(fixture.versionStatus().apply(fixture.secondVersionId()))
                    .as(fixture.name()).isEqualTo(BiVersionStatus.PUBLISHED);
        }

        assertThat(chartRepository.findPinnedAggregate(APP_ID, P_CHART_V1).orElseThrow()
                .metricBindings()).containsExactly(new BiChartMetricBinding(
                        P_METRIC_V1, BiChartMetricRole.VALUE, 0));
        assertThat(dashboardRepository.findPinnedAggregate(APP_ID, P_DASHBOARD_V1).orElseThrow()
                .filterBindings()).containsExactly(new BiDashboardFilterBinding(
                        "period", "value", P_CHART_V1, P_DIMENSION_V1, null));
    }

    @Test
    void dashboardNavigationIsBoundedAppScopedAndOrderedOnlyAfterPublishedEnablement() {
        insertDependencyChain();

        assertThat(dashboardRepository.countVisiblePublished(APP_ID)).isZero();
        assertThat(dashboardRepository.updateNavigation(
                OTHER_APP_ID, 701L, false, 2, 8L, CREATED_AT.plusSeconds(1), 0L))
                .isFalse();
        assertThatThrownBy(() -> dashboardRepository.listVisiblePublished(APP_ID, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void dashboardLifecycleSeamsAreAppScopedAndRequireTransactionsForLocks() {
        insertDependencyChain();

        assertThatThrownBy(() -> dashboardRepository.lock(APP_ID, 701L))
                .isInstanceOf(BiRepositoryTransactionRequiredException.class);
        assertThatThrownBy(() -> dashboardRepository.findDraftAggregate(APP_ID, 701L))
                .isInstanceOf(BiRepositoryTransactionRequiredException.class);
        assertThat(dashboardRepository.saveValidation(APP_ID, 711L, validValidation(), 7L, VALIDATED_AT, 0L)).isTrue();
    }

    @Test
    void semanticRepositoryPublicSurfaceIsAppScopedBoundedAndCasSafe() {
        insertDependencyChain();

        assertThat(semanticRepository.findDimension(OTHER_APP_ID, 401L)).isEmpty();
        assertThat(semanticRepository.findMetric(OTHER_APP_ID, 501L)).isEmpty();
        assertThat(semanticRepository.countDimensions(
                APP_ID, 101L, "created", false, BiVersionStatus.DRAFT)).isOne();
        assertThat(semanticRepository.listDimensions(
                APP_ID, 101L, "created", false, BiVersionStatus.DRAFT, 0, 100))
                .containsExactly(dimension());
        assertThat(semanticRepository.countMetrics(
                APP_ID, 101L, null, false, BiVersionStatus.DRAFT)).isEqualTo(2L);
        assertThat(semanticRepository.listMetrics(
                APP_ID, 101L, "revenue", false, BiVersionStatus.DRAFT, 0, 100))
                .containsExactly(metric());
        assertThat(semanticRepository.countDimensions(
                OTHER_APP_ID, 101L, null, null, null)).isZero();
        assertThat(semanticRepository.countMetrics(
                OTHER_APP_ID, 101L, null, null, null)).isZero();
        assertThatThrownBy(() -> semanticRepository.listDimensions(
                APP_ID, null, null, null, null, -1, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> semanticRepository.listMetrics(
                APP_ID, null, null, null, null, 0, 101))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(semanticRepository.findCurrentPublishedDimension(APP_ID, 401L)).isEmpty();
        assertThat(semanticRepository.findCurrentPublishedMetric(APP_ID, 501L)).isEmpty();
        assertThat(semanticRepository.findPinnedDimension(APP_ID, 411L))
                .contains(dimensionDraft());
        assertThat(semanticRepository.findPinnedMetric(APP_ID, 511L)).contains(metricDraft());
        assertThat(semanticRepository.findPinnedDimension(OTHER_APP_ID, 411L)).isEmpty();
        assertThat(semanticRepository.findPinnedMetric(OTHER_APP_ID, 511L)).isEmpty();

        assertThat(semanticRepository.updateDimensionMetadata(
                OTHER_APP_ID, 401L, "Cross App", null, 8L, CREATED_AT.plusSeconds(1), 0L))
                .isFalse();
        assertThat(semanticRepository.updateMetricMetadata(
                APP_ID, 501L, "Stale", null, 8L, CREATED_AT.plusSeconds(1), 99L))
                .isFalse();
        assertThat(semanticRepository.updateDimensionMetadata(
                APP_ID, 401L, "Created time", "Updated", 8L,
                CREATED_AT.plusSeconds(1), 0L)).isTrue();
        assertThat(semanticRepository.updateMetricMetadata(
                APP_ID, 501L, "Revenue total", "Updated", 8L,
                CREATED_AT.plusSeconds(1), 0L)).isTrue();
        assertThat(semanticRepository.updateDimensionEnabled(
                APP_ID, 401L, false, 8L, CREATED_AT.plusSeconds(2), 1L)).isTrue();
        assertThat(semanticRepository.updateMetricEnabled(
                APP_ID, 501L, false, 8L, CREATED_AT.plusSeconds(2), 1L)).isTrue();
        assertThat(semanticRepository.updateDimensionEnabled(
                OTHER_APP_ID, 401L, false, 8L, CREATED_AT.plusSeconds(3), 2L)).isFalse();
        assertThat(semanticRepository.updateMetricEnabled(
                APP_ID, 501L, false, 8L, CREATED_AT.plusSeconds(3), 1L)).isFalse();

        BiDimensionVersion changedDimension = new BiDimensionVersion(
                411L, APP_ID, 401L, 1, BiVersionStatus.DRAFT, 101L, 111L, "created_on",
                DimensionValueType.DATETIME, DimensionSemanticType.TIME,
                List.of(TimeGranularity.DAY), "Asia/Hong_Kong", TemporalSemantics.ISO_V1,
                List.of(DimensionFilterOperator.EQ), null, "yyyy-MM-dd", "DESC",
                "b".repeat(64), null,
                new BiVersionAudit(7L, null, CREATED_AT, CREATED_AT.plusSeconds(3), null, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 7L), 0L);
        BiMetricVersion changedMetric = new BiMetricVersion(
                511L, APP_ID, 501L, 1, BiVersionStatus.DRAFT, 101L, 111L, "net_amount",
                MetricAggregation.SUM, DimensionValueType.DECIMAL, "#,##0", "HKD",
                MetricEmptyValuePolicy.ZERO, "b".repeat(64), null,
                new BiVersionAudit(7L, null, CREATED_AT, CREATED_AT.plusSeconds(3), null, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 7L), 0L);
        assertThat(semanticRepository.replaceDimensionDraft(changedDimension, 99L)).isFalse();
        assertThat(semanticRepository.replaceMetricDraft(changedMetric, 99L)).isFalse();
        assertThat(semanticRepository.replaceDimensionDraft(changedDimension, 0L)).isTrue();
        assertThat(semanticRepository.replaceMetricDraft(changedMetric, 0L)).isTrue();
        assertThat(semanticRepository.findPinnedDimension(APP_ID, 411L))
                .contains(new BiDimensionVersion(
                        changedDimension.versionId(), changedDimension.appId(),
                        changedDimension.dimensionId(), changedDimension.revisionNo(),
                        changedDimension.status(), changedDimension.datasetId(),
                        changedDimension.datasetVersionId(), changedDimension.sourceColumn(),
                        changedDimension.valueType(), changedDimension.semanticType(),
                        changedDimension.timeGranularities(), changedDimension.analysisTimeZone(),
                        changedDimension.temporalSemantics(),
                        changedDimension.allowedFilterOperators(),
                        changedDimension.nullLabel(), changedDimension.displayFormat(),
                        changedDimension.defaultSort(), changedDimension.contentDigest(), null,
                        changedDimension.audit(), 1L));
        assertThat(semanticRepository.findPinnedMetric(APP_ID, 511L))
                .get().extracting(BiMetricVersion::sourceColumn, BiMetricVersion::versionNo)
                .containsExactly("net_amount", 1L);
        assertThat(semanticRepository.discardDimensionDraft(APP_ID, 411L, 0L)).isFalse();
        assertThat(semanticRepository.discardDimensionDraft(OTHER_APP_ID, 411L, 1L)).isFalse();
        assertThat(semanticRepository.findPinnedDimension(APP_ID, 411L)).isPresent();
        assertThat(semanticRepository.discardMetricDraft(OTHER_APP_ID, 511L, 1L)).isFalse();
        assertThat(semanticRepository.discardMetricDraft(APP_ID, 511L, 0L)).isFalse();
        assertThat(semanticRepository.findPinnedMetric(APP_ID, 511L)).isPresent();

        semanticRepository.insertDimension(new BiDimension(
                404L, APP_ID, 101L, "UNUSED_DIM", "Unused dimension", null, null, false,
                7L, 7L, CREATED_AT, CREATED_AT, 0L));
        semanticRepository.insertDimensionDraft(new BiDimensionVersion(
                414L, APP_ID, 404L, 1, BiVersionStatus.DRAFT, 101L, 111L, "unused",
                DimensionValueType.STRING, DimensionSemanticType.CATEGORY, List.of(), null,
                TemporalSemantics.ISO_V1, List.of(DimensionFilterOperator.EQ),
                null, null, null, DIGEST, null, draftAudit(), 0L));
        semanticRepository.insertMetric(new BiMetric(
                504L, APP_ID, 101L, "UNUSED_METRIC", "Unused metric", null, null, false,
                7L, 7L, CREATED_AT, CREATED_AT, 0L));
        semanticRepository.insertMetricDraft(new BiMetricVersion(
                514L, APP_ID, 504L, 1, BiVersionStatus.DRAFT, 101L, 111L, null,
                MetricAggregation.COUNT_ROWS, DimensionValueType.INTEGER,
                "0", null, MetricEmptyValuePolicy.ZERO, DIGEST, null, draftAudit(), 0L));
        assertThat(semanticRepository.discardDimensionDraft(APP_ID, 414L, 0L)).isTrue();
        assertThat(semanticRepository.discardMetricDraft(APP_ID, 514L, 0L)).isTrue();
    }

    @Test
    void semanticLifecycleSeamsAreAppScopedTransactionalAndValidationOnlyCasSafe() {
        datasetRepository.insert(dataset());
        datasetRepository.insertDraftAggregate(datasetDraft());
        semanticRepository.insertDimension(dimension());
        semanticRepository.insertMetric(metric());
        semanticRepository.insertDimensionDraft(dimensionDraft());
        semanticRepository.insertMetricDraft(metricDraft());

        assertThat(semanticRepository.findDimensionDraftAggregate(APP_ID, 401L))
                .contains(dimensionDraft());
        assertThat(semanticRepository.findMetricDraftAggregate(APP_ID, 501L))
                .contains(metricDraft());
        assertThat(semanticRepository.findDimensionDraftAggregate(OTHER_APP_ID, 401L)).isEmpty();
        assertThat(semanticRepository.findMetricDraftAggregate(OTHER_APP_ID, 501L)).isEmpty();
        assertThat(semanticRepository.findDimensionDraftAggregate(APP_ID, 999L)).isEmpty();
        assertThat(semanticRepository.findMetricDraftAggregate(APP_ID, 999L)).isEmpty();

        assertThatThrownBy(() -> semanticRepository.lockDimension(APP_ID, 401L))
                .isExactlyInstanceOf(BiRepositoryTransactionRequiredException.class)
                .hasMessage("BI repository lock requires an active transaction");
        assertThatThrownBy(() -> semanticRepository.lockMetric(APP_ID, 501L))
                .isExactlyInstanceOf(BiRepositoryTransactionRequiredException.class);
        assertThatThrownBy(() -> semanticRepository.lockDimensionDraftAggregate(APP_ID, 411L))
                .isExactlyInstanceOf(BiRepositoryTransactionRequiredException.class);
        assertThatThrownBy(() -> semanticRepository.lockMetricDraftAggregate(APP_ID, 511L))
                .isExactlyInstanceOf(BiRepositoryTransactionRequiredException.class);

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            assertThat(semanticRepository.lockDimension(APP_ID, 401L)).contains(dimension());
            assertThat(semanticRepository.lockMetric(APP_ID, 501L)).contains(metric());
            assertThat(semanticRepository.lockDimension(OTHER_APP_ID, 401L)).isEmpty();
            assertThat(semanticRepository.lockMetric(OTHER_APP_ID, 501L)).isEmpty();
            assertThat(semanticRepository.lockDimension(APP_ID, 999L)).isEmpty();
            assertThat(semanticRepository.lockMetric(APP_ID, 999L)).isEmpty();
            assertThat(semanticRepository.lockDimensionDraftAggregate(APP_ID, 411L))
                    .contains(dimensionDraft());
            assertThat(semanticRepository.lockMetricDraftAggregate(APP_ID, 511L))
                    .contains(metricDraft());
            assertThat(semanticRepository.lockDimensionDraftAggregate(
                    OTHER_APP_ID, 411L)).isEmpty();
            assertThat(semanticRepository.lockMetricDraftAggregate(
                    OTHER_APP_ID, 511L)).isEmpty();
            assertThat(semanticRepository.lockDimensionDraftAggregate(APP_ID, 999L)).isEmpty();
            assertThat(semanticRepository.lockMetricDraftAggregate(APP_ID, 999L)).isEmpty();
        });

        BiDimensionVersion dimensionBefore = semanticRepository
                .findDimensionDraftAggregate(APP_ID, 401L).orElseThrow();
        BiMetricVersion metricBefore = semanticRepository
                .findMetricDraftAggregate(APP_ID, 501L).orElseThrow();
        BiValidationResult invalidDimension = new BiValidationResult(
                false, dimensionBefore.contentDigest(),
                List.of(new BiValidationIssue(
                        "BI_SEMANTIC_SOURCE_TYPE_MISMATCH", "Source type is invalid", "source")),
                VALIDATED_AT);
        BiValidationResult validDimension = new BiValidationResult(
                true, dimensionBefore.contentDigest(), List.of(), VALIDATED_AT.plusSeconds(1));
        BiValidationResult validMetric = new BiValidationResult(
                true, metricBefore.contentDigest(), List.of(), VALIDATED_AT);

        assertThat(semanticRepository.saveDimensionValidation(OTHER_APP_ID, 411L, invalidDimension, 7L, VALIDATED_AT, 0L)).isFalse();
        assertThat(semanticRepository.saveDimensionValidation(APP_ID, 999L, invalidDimension, 7L, VALIDATED_AT, 0L)).isFalse();
        assertThatThrownBy(() -> semanticRepository.saveDimensionValidation(APP_ID, 411L, invalidDimension, 7L, CREATED_AT.minusNanos(1), 0L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(semanticRepository.saveDimensionValidation(APP_ID, 411L, invalidDimension, 7L, VALIDATED_AT, 99L)).isFalse();
        assertThat(semanticRepository.saveDimensionValidation(APP_ID, 411L, invalidDimension, 7L, VALIDATED_AT, 0L)).isTrue();
        assertThat(semanticRepository.saveDimensionValidation(APP_ID, 411L, validDimension, 7L, VALIDATED_AT.plusSeconds(1), 1L)).isTrue();

        assertThat(semanticRepository.saveMetricValidation(OTHER_APP_ID, 511L, validMetric, 7L, VALIDATED_AT, 0L)).isFalse();
        assertThat(semanticRepository.saveMetricValidation(APP_ID, 999L, validMetric, 7L, VALIDATED_AT, 0L)).isFalse();
        assertThatThrownBy(() -> semanticRepository.saveMetricValidation(APP_ID, 511L, validMetric, 7L, CREATED_AT.minusNanos(1), 0L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(semanticRepository.saveMetricValidation(APP_ID, 511L, validMetric, 7L, VALIDATED_AT, 99L)).isFalse();
        assertThat(semanticRepository.saveMetricValidation(APP_ID, 511L, validMetric, 7L, VALIDATED_AT, 0L)).isTrue();

        BiDimensionVersion dimensionAfter = semanticRepository
                .findDimensionDraftAggregate(APP_ID, 401L).orElseThrow();
        BiMetricVersion metricAfter = semanticRepository
                .findMetricDraftAggregate(APP_ID, 501L).orElseThrow();
        assertThat(dimensionAfter.validation()).isEqualTo(validDimension);
        assertThat(dimensionAfter.versionNo()).isEqualTo(2L);
        assertThat(dimensionAfter.sourceColumn()).isEqualTo(dimensionBefore.sourceColumn());
        assertThat(dimensionAfter.datasetVersionId())
                .isEqualTo(dimensionBefore.datasetVersionId());
        assertThat(metricAfter.validation()).isEqualTo(validMetric);
        assertThat(metricAfter.versionNo()).isOne();
        assertThat(metricAfter.aggregation()).isEqualTo(metricBefore.aggregation());
        assertThat(metricAfter.datasetVersionId()).isEqualTo(metricBefore.datasetVersionId());

        BiDimensionVersion dimensionPublished = dimensionAfter.publish(
                9L, VALIDATED_AT.plusSeconds(2));
        BiMetricVersion metricPublished = metricAfter.publish(
                9L, VALIDATED_AT.plusSeconds(2));
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        assertThat(Boolean.TRUE.equals(transaction.execute(status ->
                semanticRepository.publishDimension(
                        APP_ID, 401L, dimensionPublished, null, 0L)))).isTrue();
        assertThat(Boolean.TRUE.equals(transaction.execute(status ->
                semanticRepository.publishMetric(
                        APP_ID, 501L, metricPublished, null, 0L)))).isTrue();
        assertThat(semanticRepository.saveDimensionValidation(APP_ID, 411L, validDimension, 7L, VALIDATED_AT.plusSeconds(3), 3L)).isFalse();
        assertThat(semanticRepository.saveMetricValidation(APP_ID, 511L, validMetric, 7L, VALIDATED_AT.plusSeconds(3), 2L)).isFalse();
    }

    @Test
    void semanticRepositoryRejectsTimestampRegressionOnEveryLifecycleUpdate() {
        datasetRepository.insert(dataset());
        datasetRepository.insertDraftAggregate(datasetDraft());
        semanticRepository.insertDimension(dimension());
        semanticRepository.insertMetric(metric());
        semanticRepository.insertDimensionDraft(dimensionDraft());
        semanticRepository.insertMetricDraft(metricDraft());

        Instant older = CREATED_AT.minusNanos(1_000);
        assertThat(semanticRepository.updateDimensionMetadata(
                APP_ID, 401L, "Older", null, 9L, older, 0L)).isFalse();
        assertThat(semanticRepository.updateMetricMetadata(
                APP_ID, 501L, "Older", null, 9L, older, 0L)).isFalse();
        assertThat(semanticRepository.updateDimensionEnabled(
                APP_ID, 401L, false, 9L, older, 0L)).isFalse();
        assertThat(semanticRepository.updateMetricEnabled(
                APP_ID, 501L, false, 9L, older, 0L)).isFalse();

        BiDimensionVersion olderDimension = new BiDimensionVersion(
                411L, APP_ID, 401L, 1, BiVersionStatus.DRAFT, 101L, 111L,
                "region", DimensionValueType.STRING, DimensionSemanticType.CATEGORY,
                List.of(), null, TemporalSemantics.ISO_V1,
                List.of(DimensionFilterOperator.EQ), null, null, null,
                "b".repeat(64), null,
                new BiVersionAudit(9L, null, CREATED_AT.minusSeconds(1), older, null, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 9L), 1L);
        BiMetricVersion olderMetric = new BiMetricVersion(
                511L, APP_ID, 501L, 1, BiVersionStatus.DRAFT, 101L, 111L,
                "amount", MetricAggregation.SUM, DimensionValueType.DECIMAL,
                null, null, MetricEmptyValuePolicy.ZERO, "b".repeat(64), null,
                new BiVersionAudit(9L, null, CREATED_AT.minusSeconds(1), older, null, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 9L), 1L);
        assertThat(semanticRepository.replaceDimensionDraft(olderDimension, 0L)).isFalse();
        assertThat(semanticRepository.replaceMetricDraft(olderMetric, 0L)).isFalse();
    }

    @Test
    void chartRepositoryPublicSurfaceIsAppScopedBoundedAndPreservesChildrenOnCasFailure() {
        insertDependencyChain();

        assertThat(chartRepository.find(APP_ID, 601L)).contains(chart());
        assertThat(chartRepository.findByCode(APP_ID, "REVENUE")).contains(chart());
        assertThat(chartRepository.find(OTHER_APP_ID, 601L)).isEmpty();
        assertThat(chartRepository.findByCode(OTHER_APP_ID, "REVENUE")).isEmpty();
        assertThat(chartRepository.count(APP_ID, "revenue", false, BiVersionStatus.DRAFT)).isOne();
        assertThat(chartRepository.list(
                APP_ID, "revenue", false, BiVersionStatus.DRAFT, 0, 100))
                .containsExactly(chart());
        assertThat(chartRepository.count(OTHER_APP_ID, null, null, null)).isZero();
        assertThatThrownBy(() -> chartRepository.list(APP_ID, null, null, null, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> chartRepository.list(APP_ID, null, null, null, 0, 101))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(chartRepository.findCurrentPublishedAggregate(APP_ID, 601L)).isEmpty();
        assertThat(chartRepository.findPinnedAggregate(APP_ID, 611L)).contains(chartDraft());
        assertThat(chartRepository.findPinnedAggregate(OTHER_APP_ID, 611L)).isEmpty();

        assertThat(chartRepository.updateChartMetadata(
                OTHER_APP_ID, 601L, "Cross App", null, 8L, CREATED_AT.plusSeconds(1), 0L))
                .isFalse();
        assertThat(chartRepository.updateChartMetadata(
                APP_ID, 601L, "Revenue chart", "Updated", 8L,
                CREATED_AT.plusSeconds(1), 0L)).isTrue();
        assertThat(chartRepository.updateChartEnabled(
                APP_ID, 601L, false, 8L, CREATED_AT.plusSeconds(2), 0L)).isFalse();
        assertThat(chartRepository.updateChartEnabled(
                APP_ID, 601L, false, 8L, CREATED_AT.plusSeconds(2), 1L)).isTrue();

        BiChartVersion changed = new BiChartVersion(
                611L, APP_ID, 601L, 1, BiVersionStatus.DRAFT, 111L, BiChartType.BAR,
                List.of(new BiChartDimensionBinding(
                        411L, BiChartDimensionRole.CATEGORY, 0, null)),
                List.of(new BiChartMetricBinding(511L, BiChartMetricRole.VALUE, 0)),
                null, 5, defaultChartStyle(), "b".repeat(64), null,
                new BiVersionAudit(7L, null, CREATED_AT, CREATED_AT.plusSeconds(3), null, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 7L), 0L);
        assertThat(chartRepository.replaceDraftAggregate(changed, 0L)).isTrue();
        BiChartVersion persisted = chartRepository.findPinnedAggregate(APP_ID, 611L).orElseThrow();
        assertThat(persisted.dimensionBindings()).containsExactlyElementsOf(changed.dimensionBindings());
        assertThat(persisted.metricBindings()).containsExactlyElementsOf(changed.metricBindings());
        assertThat(chartRepository.replaceDraftAggregate(chartDraft(), 0L)).isFalse();
        assertThat(chartRepository.findPinnedAggregate(APP_ID, 611L)).contains(persisted);
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        Boolean otherAppDiscarded = transaction.execute(status ->
                chartRepository.discardDraft(OTHER_APP_ID, 612L, 0L));
        Boolean staleDiscarded = transaction.execute(status ->
                chartRepository.discardDraft(APP_ID, 612L, 99L));
        assertThat(otherAppDiscarded).isFalse();
        assertThat(staleDiscarded).isFalse();
        assertThat(chartRepository.findPinnedAggregate(APP_ID, 612L)).isPresent();
        chartRepository.insert(new BiChart(
                603L, APP_ID, "UNUSED_CHART", "Unused chart", null, null, false,
                7L, 7L, CREATED_AT, CREATED_AT, 0L));
        chartRepository.insertDraftAggregate(new BiChartVersion(
                613L, APP_ID, 603L, 1, BiVersionStatus.DRAFT, 111L, BiChartType.KPI,
                List.of(), List.of(new BiChartMetricBinding(
                        511L, BiChartMetricRole.VALUE, 0)),
                null, null, defaultChartStyle(), DIGEST, null, draftAudit(), 0L));
        assertThat(Boolean.TRUE.equals(new TransactionTemplate(transactionManager).execute(status ->
                chartRepository.discardDraft(APP_ID, 613L, 0L)))).isTrue();
        assertThat(chartRepository.findPinnedAggregate(APP_ID, 613L)).isEmpty();
    }

    @Test
    void dashboardRepositoryPublicSurfaceIsAppScopedBoundedAndPreservesChildrenOnCasFailure() {
        insertDependencyChain();

        assertThat(dashboardRepository.find(APP_ID, 701L)).contains(dashboard());
        assertThat(dashboardRepository.findByCode(APP_ID, "OVERVIEW")).contains(dashboard());
        assertThat(dashboardRepository.find(OTHER_APP_ID, 701L)).isEmpty();
        assertThat(dashboardRepository.findByCode(OTHER_APP_ID, "OVERVIEW")).isEmpty();
        assertThat(dashboardRepository.count(
                APP_ID, "overview", false, BiVersionStatus.DRAFT)).isOne();
        assertThat(dashboardRepository.list(
                APP_ID, "overview", false, BiVersionStatus.DRAFT, 0, 100))
                .containsExactly(dashboard());
        assertThat(dashboardRepository.count(OTHER_APP_ID, null, null, null)).isZero();
        assertThatThrownBy(() -> dashboardRepository.list(
                APP_ID, null, null, null, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> dashboardRepository.list(
                APP_ID, null, null, null, 0, 101))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(dashboardRepository.findCurrentPublishedAggregate(APP_ID, 701L)).isEmpty();
        assertThat(dashboardRepository.findPinnedAggregate(APP_ID, 711L)).contains(dashboardDraft());
        assertThat(dashboardRepository.findPinnedAggregate(OTHER_APP_ID, 711L)).isEmpty();

        assertThat(dashboardRepository.updateDashboardMetadata(
                OTHER_APP_ID, 701L, "Cross App", null, 8L, CREATED_AT.plusSeconds(1), 0L))
                .isFalse();
        assertThat(dashboardRepository.updateDashboardMetadata(
                APP_ID, 701L, "Operations", "Updated", 8L,
                CREATED_AT.plusSeconds(1), 0L)).isTrue();
        assertThat(dashboardRepository.updateDashboardEnabled(
                APP_ID, 701L, false, 8L, CREATED_AT.plusSeconds(2), 0L)).isFalse();
        assertThat(dashboardRepository.updateDashboardEnabled(
                APP_ID, 701L, false, 8L, CREATED_AT.plusSeconds(2), 1L)).isTrue();
        assertThat(dashboardRepository.updateNavigation(
                APP_ID, 701L, false, 4, 8L, CREATED_AT.plusSeconds(3), 1L)).isFalse();
        assertThat(dashboardRepository.updateNavigation(
                OTHER_APP_ID, 701L, false, 4, 8L, CREATED_AT.plusSeconds(3), 2L)).isFalse();
        assertThat(dashboardRepository.updateNavigation(
                APP_ID, 701L, false, 4, 8L, CREATED_AT.plusSeconds(3), 2L)).isTrue();

        BiDashboardVersion changed = new BiDashboardVersion(
                711L, APP_ID, 701L, 1, BiVersionStatus.DRAFT,
                "Changed", null, "Updated", null, 12, 40, 4,
                List.of(new BiDashboardWidget(
                        "sales", 611L, 0, 0, 12, 4, 3, 2, null, true, null)),
                List.of(new BiDashboardFilter(
                        "region", "Region", DimensionValueType.STRING,
                        DimensionFilterOperator.EQ, false,
                        new BiScalar(BiScalarType.STRING, "HK"))),
                List.of(new BiDashboardFilterBinding("region", "sales", 611L, 411L, null)),
                "b".repeat(64), null,
                new BiVersionAudit(7L, null, CREATED_AT, CREATED_AT.plusSeconds(4), null, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 7L), 0L);
        assertThat(dashboardRepository.replaceDraftAggregate(changed, 0L)).isTrue();
        BiDashboardVersion persisted = dashboardRepository.lockDraftAggregate(
                APP_ID, 711L).orElseThrow();
        assertThat(persisted.widgets()).containsExactlyElementsOf(changed.widgets());
        assertThat(persisted.filters()).containsExactlyElementsOf(changed.filters());
        assertThat(persisted.filterBindings()).containsExactlyElementsOf(changed.filterBindings());
        assertThat(dashboardRepository.replaceDraftAggregate(dashboardDraft(), 0L)).isFalse();
        assertThat(dashboardRepository.lockDraftAggregate(APP_ID, 711L)).contains(persisted);
        Boolean otherDiscarded = new TransactionTemplate(transactionManager).execute(status ->
                dashboardRepository.discardDraft(OTHER_APP_ID, 711L, 1L));
        assertThat(otherDiscarded).isFalse();
        Boolean staleDiscarded = new TransactionTemplate(transactionManager).execute(status ->
                dashboardRepository.discardDraft(APP_ID, 711L, 0L));
        assertThat(staleDiscarded).isFalse();
    }

    @Test
    void dashboardDraftReplacementPersistsRendererSpecWithMatchingDigest() {
        insertDependencyChain();
        BiDashboardRendererSpec renderer = BiDashboardRendererSpec.custom(
                "SUMMARY_PANEL", "{\"slots\":{\"overview\":\"sales\"}}");
        BiDashboardVersion changed = dashboardDraft().edit(
                "Overview", "Daily status", null, null, renderer,
                new io.saasforge.bi.domain.dashboard.DashboardLayout(12, 32, 16),
                dashboardDraft().widgets(), dashboardDraft().filters(),
                dashboardDraft().filterBindings(), 7L, CREATED_AT.plusSeconds(1));

        assertThat(dashboardRepository.replaceDraftAggregate(changed, 0L)).isTrue();

        BiDashboardVersion persisted = dashboardRepository.lockDraftAggregate(
                APP_ID, 711L).orElseThrow();
        assertThat(persisted.rendererSpec()).isEqualTo(renderer);
        assertThat(persisted.recalculateContentDigest()).isEqualTo(persisted.contentDigest());
    }

    @Test
    void draftParentForUpdateSerializesASecondRepositoryTransaction() throws Exception {
        datasetRepository.insert(dataset());
        datasetRepository.insertDraftAggregate(datasetDraft());

        CountDownLatch firstLocked = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> first = executor.submit(() -> new TransactionTemplate(transactionManager)
                    .execute(status -> {
                        assertThat(datasetRepository.lockDraftAggregate(APP_ID, 111L)).isPresent();
                        firstLocked.countDown();
                        await(releaseFirst);
                        return true;
                    }));
            assertThat(firstLocked.await(5, TimeUnit.SECONDS)).isTrue();

            Future<Boolean> second = executor.submit(() -> new TransactionTemplate(transactionManager)
                    .execute(status -> datasetRepository.lockDraftAggregate(APP_ID, 111L).isPresent()));
            assertThatThrownBy(() -> second.get(250, TimeUnit.MILLISECONDS))
                    .isInstanceOf(TimeoutException.class);

            releaseFirst.countDown();
            assertThat(first.get(5, TimeUnit.SECONDS)).isTrue();
            assertThat(second.get(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            releaseFirst.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void staleChildReplacementPreservesChartAndDashboardAggregates() {
        insertDependencyChain();

        BiChartVersion changedChart = new BiChartVersion(
                611L, APP_ID, 601L, 1, BiVersionStatus.DRAFT, 111L, BiChartType.BAR,
                List.of(), List.of(new BiChartMetricBinding(
                        511L, BiChartMetricRole.VALUE, 0)),
                null, 5, defaultChartStyle(), "b".repeat(64), null,
                new BiVersionAudit(7L, null, CREATED_AT, CREATED_AT.plusSeconds(1), null, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 7L), 0L);
        assertThat(chartRepository.replaceDraftAggregate(changedChart, 99L)).isFalse();
        assertThat(chartRepository.findPinnedAggregate(APP_ID, 611L)).contains(chartDraft());

        BiDashboardVersion changedDashboard = new BiDashboardVersion(
                711L, APP_ID, 701L, 1, BiVersionStatus.DRAFT,
                "Changed", null, null, null, 12, 40, 4,
                List.of(new BiDashboardWidget(
                        "sales", 611L, 0, 0, 12, 4, 3, 2, null, true, null)),
                List.of(), List.of(), "b".repeat(64), null,
                new BiVersionAudit(7L, null, CREATED_AT, CREATED_AT.plusSeconds(1), null, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 7L), 0L);
        assertThat(dashboardRepository.replaceDraftAggregate(changedDashboard, 99L)).isFalse();
        assertThat(dashboardRepository.lockDraftAggregate(APP_ID, 711L)).contains(dashboardDraft());
    }

    @Test
    void semanticServiceOwnsDatasetSelectionAndDiscardsOnlyScopedDrafts() {
        insertServiceDependencyChain();
        SecurityContext context = biContext(APP_ID, "ADMIN");
        var dimension = semanticService.createDimension(context, dimensionCommand(101L, "NEW_DIM"));
        var metric = semanticService.createMetric(context, metricCommand(101L, "NEW_METRIC"));
        assertThat(dimension.dimension().datasetId()).isEqualTo(101L);
        assertThat(dimension.draft().datasetId()).isEqualTo(101L);
        assertThat(dimension.draft().datasetVersionId()).isEqualTo(111L);
        assertThat(metric.metric().datasetId()).isEqualTo(101L);
        assertThat(metric.draft().datasetId()).isEqualTo(101L);
        assertThat(metric.draft().datasetVersionId()).isEqualTo(111L);

        // Edit commands cannot supply a different parent Dataset or Dataset version.
        semanticService.updateDimensionDraft(context,
                new BiSemanticApplicationService.UpdateDimensionDraftCommand(
                        dimension.draft().versionId(), 0L, "category", DimensionValueType.STRING,
                        DimensionSemanticType.CATEGORY, List.of(), null, TemporalSemantics.ISO_V1,
                        List.of(DimensionFilterOperator.EQ), "Unknown", null, null));
        semanticService.updateMetricDraft(context,
                new BiSemanticApplicationService.UpdateMetricDraftCommand(
                        metric.draft().versionId(), 0L, null, MetricAggregation.COUNT_ROWS,
                        DimensionValueType.INTEGER, "0", null, MetricEmptyValuePolicy.ZERO));
        assertThat(semanticRepository.findPinnedDimension(APP_ID, dimension.draft().versionId()))
                .get().extracting(BiDimensionVersion::datasetId, BiDimensionVersion::datasetVersionId)
                .containsExactly(101L, 111L);
        assertThat(semanticRepository.findPinnedMetric(APP_ID, metric.draft().versionId()))
                .get().extracting(BiMetricVersion::datasetId, BiMetricVersion::datasetVersionId)
                .containsExactly(101L, 111L);
        assertBiCode(() -> semanticService.createDimension(biContext(OTHER_APP_ID, "ADMIN"),
                dimensionCommand(101L, "CROSS_APP")), "BI_SEMANTIC_DATASET_CHANGED");
        assertBiCode(() -> semanticService.createMetric(biContext(OTHER_APP_ID, "ADMIN"),
                metricCommand(101L, "CROSS_APP")), "BI_SEMANTIC_DATASET_CHANGED");
        assertBiCode(() -> semanticService.discardDimensionDraft(biContext(OTHER_APP_ID, "ADMIN"),
                dimension.draft().versionId(), 1L), "BI_RESOURCE_NOT_FOUND");
        assertBiCode(() -> semanticService.discardMetricDraft(biContext(OTHER_APP_ID, "ADMIN"),
                metric.draft().versionId(), 1L), "BI_RESOURCE_NOT_FOUND");
        assertThat(semanticRepository.findPinnedDimension(APP_ID, dimension.draft().versionId())).isPresent();
        assertThat(semanticRepository.findPinnedMetric(APP_ID, metric.draft().versionId())).isPresent();
        semanticService.discardDimensionDraft(context, dimension.draft().versionId(), 1L);
        semanticService.discardMetricDraft(context, metric.draft().versionId(), 1L);
        assertThat(semanticRepository.findPinnedDimension(APP_ID, dimension.draft().versionId())).isEmpty();
        assertThat(semanticRepository.findPinnedMetric(APP_ID, metric.draft().versionId())).isEmpty();
        assertBiCode(() -> semanticService.discardDimensionDraft(context, 411L, 1L), "BI_RESOURCE_NOT_FOUND");
        assertBiCode(() -> semanticService.discardMetricDraft(context, 511L, 1L), "BI_RESOURCE_NOT_FOUND");
        assertThat(semanticRepository.findPinnedDimension(APP_ID, 411L)).get()
                .extracting(BiDimensionVersion::status).isEqualTo(BiVersionStatus.PUBLISHED);
        assertThat(semanticRepository.findPinnedMetric(APP_ID, 511L)).get()
                .extracting(BiMetricVersion::status).isEqualTo(BiVersionStatus.PUBLISHED);
    }

    @Test
    void servicesRejectUnpublishedAndCrossDatasetReferencesBeforeWritingAggregates() {
        insertServiceDependencyChain();
        SecurityContext context = biContext(APP_ID, "ADMIN");
        var dimension = semanticService.createDimension(context, dimensionCommand(101L, "DRAFT_DIM"));
        var metric = semanticService.createMetric(context, metricCommand(101L, "DRAFT_METRIC"));
        assertBiCode(() -> chartService.create(context,
                chartCommand("DRAFT_DIM_CHART", 111L, dimension.draft().versionId(), null)),
                "BI_CHART_DEPENDENCY_CHANGED");
        assertBiCode(() -> chartService.create(context,
                chartCommand("DRAFT_METRIC_CHART", 111L, null, metric.draft().versionId())),
                "BI_CHART_DEPENDENCY_CHANGED");
        assertBiCode(() -> chartService.create(context, chartCommand("OTHER_DIM_CHART", 111L, 412L, null)),
                "BI_CHART_DEPENDENCY_CHANGED");
        assertBiCode(() -> chartService.create(context, chartCommand("OTHER_METRIC_CHART", 111L, null, 512L)),
                "BI_CHART_DEPENDENCY_CHANGED");
        assertBiCode(() -> chartService.create(biContext(OTHER_APP_ID, "ADMIN"),
                chartCommand("CROSS_APP_CHART", 111L, 411L, null)), "BI_CHART_DATASET_CHANGED");
        assertThat(jdbcTemplate.queryForObject("select count(*) from bi_chart", Long.class)).isOne();

        var chart = chartService.create(context, chartCommand("VALID_DRAFT_CHART", 111L, 411L, null));
        assertBiCode(() -> dashboardService.create(context,
                dashboardCommand("DRAFT_CHART_DASHBOARD", chart.draft().versionId(), 411L)),
                "BI_DASHBOARD_DEPENDENCY_CHANGED");
        assertBiCode(() -> dashboardService.create(context,
                dashboardCommand("OTHER_DATASET_FILTER", 611L, 412L)), "BI_CONFIGURATION_INVALID");
        assertBiCode(() -> dashboardService.create(biContext(OTHER_APP_ID, "ADMIN"),
                dashboardCommand("CROSS_APP_DASHBOARD", 611L, 411L)), "BI_DASHBOARD_DEPENDENCY_CHANGED");
        assertBiCode(() -> dashboardService.create(biContext(APP_ID, "BUSINESS"),
                dashboardCommand("BUSINESS_TENANT_DASHBOARD", 611L, 411L)), "BI_CONTEXT_INVALID");
        assertThat(jdbcTemplate.queryForObject("select count(*) from bi_dashboard", Long.class)).isZero();
        var dashboard = dashboardService.create(context, dashboardCommand("VALID_DASHBOARD", 611L, 411L));
        assertThat(dashboardRepository.findPinnedAggregate(APP_ID, dashboard.draft().versionId())).isPresent();
        assertThat(dashboardRepository.findPinnedAggregate(OTHER_APP_ID, dashboard.draft().versionId())).isEmpty();

        assertBiCode(() -> chartService.discardDraft(biContext(OTHER_APP_ID, "ADMIN"),
                new BiChartApplicationService.DiscardDraftCommand(chart.draft().versionId(), 0L)),
                "BI_RESOURCE_NOT_FOUND");
        assertThat(chartRepository.findPinnedAggregate(APP_ID, chart.draft().versionId())).isPresent();
        chartService.discardDraft(context,
                new BiChartApplicationService.DiscardDraftCommand(chart.draft().versionId(), 0L));
        assertThat(chartRepository.findPinnedAggregate(APP_ID, chart.draft().versionId())).isEmpty();
        assertBiCode(() -> chartService.discardDraft(context,
                new BiChartApplicationService.DiscardDraftCommand(611L, 1L)), "BI_RESOURCE_NOT_FOUND");
        assertThat(chartRepository.findPinnedAggregate(APP_ID, 611L)).get()
                .extracting(BiChartVersion::status).isEqualTo(BiVersionStatus.PUBLISHED);
    }

    private void insertServiceDependencyChain() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            for (long offset = 0; offset < 2; offset++) {
                long datasetId = 101L + offset;
                long datasetVersionId = 111L + offset;
                BiDataset dataset = BiDataset.create(datasetId, APP_ID, "SERVICE_DATASET_" + offset,
                        "Dataset", null, 7L, CREATED_AT);
                datasetRepository.insert(dataset);
                BiDatasetVersion draft = BiDatasetVersion.draft(datasetVersionId, APP_ID, datasetId, 1,
                        new BiPublishedQuery(201L, "QUERY", 202L, 1, DIGEST, 301L, 302L, DIGEST,
                                "{}", "[{\"name\":\"category\",\"type\":\"string\"},{\"name\":\"value\",\"type\":\"integer\"}]",
                                100, 10, "order", BiDataScopeEnforcement.SQL_GUARD, DIGEST),
                        List.of(), 100, 10, 180, 7L, CREATED_AT);
                BiDatasetVersion published = draft.withValidation(serviceValidation(draft.contentDigest()),
                        7L, VALIDATED_AT).publish(7L, PUBLISHED_AT);
                assertThat(datasetRepository.publishNative(published,
                        dataset.withInstalledState(dataset.name(), null, datasetVersionId, true, 7L, PUBLISHED_AT),
                        null, 0L)).isTrue();
                BiDimension dimension = BiDimension.create(401L + offset, APP_ID, datasetId,
                        "SERVICE_DIM_" + offset, "Dimension", null, 7L, CREATED_AT);
                semanticRepository.insertDimension(dimension);
                BiDimensionVersion dimensionDraft = BiDimensionVersion.draft(411L + offset, APP_ID,
                        dimension.id(), 1, datasetId, datasetVersionId, "category", DimensionValueType.STRING,
                        DimensionSemanticType.CATEGORY, List.of(), null, TemporalSemantics.ISO_V1,
                        List.of(DimensionFilterOperator.EQ), null, null, null, 7L, CREATED_AT);
                BiDimensionVersion publishedDimension = dimensionDraft.withValidation(
                        serviceValidation(dimensionDraft.contentDigest()), 7L, VALIDATED_AT).publish(7L, PUBLISHED_AT);
                assertThat(semanticRepository.publishNativeDimension(publishedDimension,
                        dimension.withInstalledState(dimension.name(), null, publishedDimension.versionId(),
                                true, 7L, PUBLISHED_AT), null, 0L)).isTrue();
                BiMetric metric = BiMetric.create(501L + offset, APP_ID, datasetId,
                        "SERVICE_METRIC_" + offset, "Metric", null, 7L, CREATED_AT);
                semanticRepository.insertMetric(metric);
                BiMetricVersion metricDraft = BiMetricVersion.draft(511L + offset, APP_ID, metric.id(), 1,
                        datasetId, datasetVersionId, null, MetricAggregation.COUNT_ROWS, DimensionValueType.INTEGER,
                        "0", null, MetricEmptyValuePolicy.ZERO, 7L, CREATED_AT);
                BiMetricVersion publishedMetric = metricDraft.withValidation(
                        serviceValidation(metricDraft.contentDigest()), 7L, VALIDATED_AT).publish(7L, PUBLISHED_AT);
                assertThat(semanticRepository.publishNativeMetric(publishedMetric,
                        metric.withInstalledState(metric.name(), null, publishedMetric.versionId(),
                                true, 7L, PUBLISHED_AT), null, 0L)).isTrue();
            }
            BiChart chart = BiChart.create(601L, APP_ID, "SERVICE_CHART", "Chart", null, 7L, CREATED_AT);
            chartRepository.insert(chart);
            BiChartVersion chartDraft = BiChartVersion.draft(611L, APP_ID, chart.id(), 1, 111L, BiChartType.TABLE,
                    List.of(new BiChartDimensionBinding(411L, BiChartDimensionRole.TABLE_COLUMN, 0, null)),
                    List.of(), null, null, defaultChartStyle(), 7L, CREATED_AT);
            BiChartVersion published = chartDraft.withValidation(serviceValidation(chartDraft.contentDigest()),
                    7L, VALIDATED_AT).publish(7L, PUBLISHED_AT);
            assertThat(chartRepository.publishNative(published,
                    chart.withInstalledState(chart.name(), null, published.versionId(), true, 7L, PUBLISHED_AT),
                    null, 0L)).isTrue();
        });
    }

    private static BiValidationResult serviceValidation(String digest) {
        return new BiValidationResult(true, digest, List.of(), VALIDATED_AT);
    }

    private static SecurityContext biContext(Long appId, String tenantType) {
        return new SecurityContext(new TenantContext(1L, "tenant", tenantType, "Tenant", 0L),
                new AppContext(appId, "app-" + appId, "App", 0L),
                new SecurityActor(PrincipalType.SYS_USER, 7L, "Designer", "INTERNAL"),
                Set.of(), Set.of("bi:dashboard:write"), List.of(), "bi-scope-test");
    }

    private static BiSemanticApplicationService.CreateDimensionCommand dimensionCommand(Long datasetId, String code) {
        return new BiSemanticApplicationService.CreateDimensionCommand(code, "Dimension", null, datasetId,
                "category", DimensionValueType.STRING, DimensionSemanticType.CATEGORY, List.of(), null,
                TemporalSemantics.ISO_V1, List.of(DimensionFilterOperator.EQ), null, null, null);
    }

    private static BiSemanticApplicationService.CreateMetricCommand metricCommand(Long datasetId, String code) {
        return new BiSemanticApplicationService.CreateMetricCommand(code, "Metric", null, datasetId, null,
                MetricAggregation.COUNT_ROWS, DimensionValueType.INTEGER, "0", null, MetricEmptyValuePolicy.ZERO);
    }

    private static BiChartApplicationService.CreateCommand chartCommand(
            String code, Long datasetVersionId, Long dimensionVersionId, Long metricVersionId) {
        return new BiChartApplicationService.CreateCommand(code, "Chart", null, datasetVersionId, BiChartType.TABLE,
                dimensionVersionId == null ? List.of() : List.of(new BiChartApplicationService.DimensionBindingCommand(
                        dimensionVersionId, BiChartDimensionRole.TABLE_COLUMN, null)),
                metricVersionId == null ? List.of() : List.of(new BiChartApplicationService.MetricBindingCommand(
                        metricVersionId, BiChartMetricRole.TABLE_COLUMN)), null, null, defaultChartStyle());
    }

    private static BiDashboardApplicationService.CreateCommand dashboardCommand(
            String code, Long chartVersionId, Long dimensionVersionId) {
        return new BiDashboardApplicationService.CreateCommand(code, "Dashboard", null, "Dashboard", null,
                null, null, DashboardLayout.standard(),
                List.of(new BiDashboardWidget("sales", chartVersionId, 0, 0, 12, 4, 3, 2, null, true, null)),
                List.of(new BiDashboardFilter("category", "Category", DimensionValueType.STRING,
                        DimensionFilterOperator.EQ, false, null)),
                List.of(new BiDashboardFilterBinding("category", "sales", chartVersionId, dimensionVersionId, null)));
    }

    private static void assertBiCode(Runnable action, String code) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BiRuntimeException.class,
                exception -> assertThat(exception.code()).isEqualTo(code));
    }

    @Test
    void publishedEnabledDashboardAppearsInBoundedViewerNavigation() {
        insertDependencyChain();
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        assertThat(Boolean.TRUE.equals(transaction.execute(status ->
                dashboardRepository.discardDraft(APP_ID, 711L, 0L)))).isTrue();
        dashboardRepository.insertDraftAggregate(dashboardDraft(validValidation()));
        assertThat(Boolean.TRUE.equals(transaction.execute(status -> dashboardRepository.publish(
                APP_ID, 701L, publishedDashboard(), null, 0L)))).isTrue();
        assertThat(dashboardRepository.updateDashboardEnabled(
                APP_ID, 701L, true, 8L, PUBLISHED_AT.plusSeconds(1), 1L)).isTrue();
        assertThat(Boolean.TRUE.equals(transaction.execute(status ->
                dashboardRepository.updateNavigation(
                        APP_ID, 701L, true, 3, 8L,
                        PUBLISHED_AT.plusSeconds(2), 2L)))).isTrue();

        assertThat(dashboardRepository.countVisiblePublished(APP_ID)).isOne();
        assertThat(dashboardRepository.listVisiblePublished(APP_ID, 0, 100))
                .extracting(BiDashboard::code).containsExactly("OVERVIEW");
        assertThat(dashboardRepository.countVisiblePublished(OTHER_APP_ID)).isZero();
    }

    @Test
    void visibleDashboardNavigationOrdersMultipleRowsAndEnforcesOneDefaultPerApp() {
        insertDependencyChain();
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        assertThat(Boolean.TRUE.equals(transaction.execute(status ->
                dashboardRepository.discardDraft(APP_ID, 711L, 0L)))).isTrue();
        dashboardRepository.insertDraftAggregate(dashboardDraft(validValidation()));
        assertThat(Boolean.TRUE.equals(transaction.execute(status -> dashboardRepository.publish(
                APP_ID, 701L, publishedDashboard(), null, 0L)))).isTrue();
        assertThat(dashboardRepository.updateDashboardEnabled(
                APP_ID, 701L, true, 8L, PUBLISHED_AT.plusSeconds(1), 1L)).isTrue();
        assertThat(Boolean.TRUE.equals(transaction.execute(status ->
                dashboardRepository.updateNavigation(
                        APP_ID, 701L, true, 5, 8L, PUBLISHED_AT.plusSeconds(2), 2L)))).isTrue();

        BiDashboard second = new BiDashboard(
                702L, APP_ID, "ACTIVITY", "Activity", null, null, false, false, 0,
                7L, 7L, CREATED_AT, CREATED_AT, 0L);
        BiDashboardVersion secondDraft = new BiDashboardVersion(
                712L, APP_ID, 702L, 1, BiVersionStatus.DRAFT,
                "Activity", null, null, null, 12, 32, 16,
                List.of(new BiDashboardWidget(
                        "sales", 611L, 0, 0, 12, 4, 3, 2, null, true, null)),
                List.of(), List.of(), DIGEST, validValidation(), draftAudit(), 0L);
        BiDashboardVersion secondPublished = new BiDashboardVersion(
                secondDraft.versionId(), secondDraft.appId(), secondDraft.dashboardId(),
                secondDraft.revisionNo(), BiVersionStatus.PUBLISHED,
                secondDraft.title(), secondDraft.subtitle(), secondDraft.description(),
                secondDraft.viewPermissionCode(), secondDraft.gridColumns(), secondDraft.rowHeight(),
                secondDraft.gridGap(), secondDraft.widgets(), secondDraft.filters(),
                secondDraft.filterBindings(), secondDraft.contentDigest(), secondDraft.validation(),
                publishedAudit(), secondDraft.versionNo());
        dashboardRepository.insert(second);
        dashboardRepository.insertDraftAggregate(secondDraft);
        assertThat(Boolean.TRUE.equals(transaction.execute(status -> dashboardRepository.publish(
                APP_ID, 702L, secondPublished, null, 0L)))).isTrue();
        assertThat(dashboardRepository.updateDashboardEnabled(
                APP_ID, 702L, true, 8L, PUBLISHED_AT.plusSeconds(1), 1L)).isTrue();
        assertThat(dashboardRepository.updateNavigation(
                APP_ID, 702L, false, 1, 8L, PUBLISHED_AT.plusSeconds(2), 2L)).isTrue();

        assertThat(Boolean.TRUE.equals(transaction.execute(status ->
                dashboardRepository.updateNavigation(
                        APP_ID, 701L, true, 5, 8L, PUBLISHED_AT.plusSeconds(5), 3L)))).isTrue();
        assertThat(Boolean.TRUE.equals(transaction.execute(status ->
                dashboardRepository.updateNavigation(
                        APP_ID, 702L, true, 1, 8L, PUBLISHED_AT.plusSeconds(3), 3L)))).isFalse();
        BiDashboard unchangedDefault = dashboardRepository.find(APP_ID, 701L).orElseThrow();
        assertThat(unchangedDefault.isDefault()).isTrue();
        assertThat(unchangedDefault.updatedAt()).isEqualTo(PUBLISHED_AT.plusSeconds(5));

        assertThat(Boolean.TRUE.equals(transaction.execute(status ->
                dashboardRepository.updateNavigation(
                        APP_ID, 702L, true, 1, 8L, PUBLISHED_AT.plusSeconds(6), 3L)))).isTrue();
        BiDashboard previousDefault = dashboardRepository.find(APP_ID, 701L).orElseThrow();
        assertThat(previousDefault.isDefault()).isFalse();
        assertThat(previousDefault.versionNo()).isEqualTo(5L);
        assertThat(previousDefault.updatedBy()).isEqualTo(8L);
        assertThat(previousDefault.updatedAt()).isEqualTo(PUBLISHED_AT.plusSeconds(6));
        assertThat(dashboardRepository.find(APP_ID, 702L).orElseThrow().isDefault()).isTrue();
        assertThat(dashboardRepository.countVisiblePublished(APP_ID)).isEqualTo(2L);
        assertThat(dashboardRepository.listVisiblePublished(APP_ID, 0, 100))
                .extracting(BiDashboard::code).containsExactly("ACTIVITY", "OVERVIEW");
        assertThat(dashboardRepository.listVisiblePublished(APP_ID, 1, 1))
                .extracting(BiDashboard::code).containsExactly("OVERVIEW");
        assertThatThrownBy(() -> dashboardRepository.listVisiblePublished(APP_ID, 0, 101))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private void insertValidatedPublishChain() {
        datasetRepository.insert(matrixDataset());
        datasetRepository.insertDraftAggregate(matrixDatasetVersion(
                P_DATASET_V1, 1, BiVersionStatus.DRAFT, 0L));
        semanticRepository.insertDimension(matrixDimension());
        semanticRepository.insertMetric(matrixMetric());
        semanticRepository.insertDimensionDraft(matrixDimensionVersion(
                P_DIMENSION_V1, 1, P_DATASET_V1, BiVersionStatus.DRAFT, 0L));
        semanticRepository.insertMetricDraft(matrixMetricVersion(
                P_METRIC_V1, 1, P_DATASET_V1, BiVersionStatus.DRAFT, 0L));
        chartRepository.insert(matrixChart());
        chartRepository.insertDraftAggregate(matrixChartVersion(
                P_CHART_V1, 1, P_DATASET_V1, P_DIMENSION_V1, P_METRIC_V1,
                BiVersionStatus.DRAFT, 0L));
        dashboardRepository.insert(matrixDashboard());
        dashboardRepository.insertDraftAggregate(matrixDashboardVersion(
                P_DASHBOARD_V1, 1, P_CHART_V1, P_DIMENSION_V1,
                BiVersionStatus.DRAFT, 0L));
    }

    private void insertSecondValidatedPublishChain() {
        datasetRepository.insertDraftAggregate(matrixDatasetVersion(
                P_DATASET_V2, 2, BiVersionStatus.DRAFT, 0L));
        semanticRepository.insertDimensionDraft(matrixDimensionVersion(
                P_DIMENSION_V2, 2, P_DATASET_V2, BiVersionStatus.DRAFT, 0L));
        semanticRepository.insertMetricDraft(matrixMetricVersion(
                P_METRIC_V2, 2, P_DATASET_V2, BiVersionStatus.DRAFT, 0L));
        chartRepository.insertDraftAggregate(matrixChartVersion(
                P_CHART_V2, 2, P_DATASET_V2, P_DIMENSION_V2, P_METRIC_V2,
                BiVersionStatus.DRAFT, 0L));
        dashboardRepository.insertDraftAggregate(matrixDashboardVersion(
                P_DASHBOARD_V2, 2, P_CHART_V2, P_DIMENSION_V2,
                BiVersionStatus.DRAFT, 0L));
    }

    private void publishAllFirstVersions() {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        for (PublishFixture fixture : publishFixtures()) {
            Boolean published = transaction.execute(status ->
                    fixture.first().publish(0L, 0L, null));
            assertThat(published).as("publish setup: " + fixture.name()).isTrue();
        }
    }

    private List<PublishFixture> publishFixtures() {
        return List.of(
                new PublishFixture(
                        "Dataset", P_DATASET_V1, P_DATASET_V2,
                        (expectedStable, versionNo, prior) -> datasetRepository.publish(
                                APP_ID, P_DATASET_ID,
                                matrixDatasetVersion(
                                        P_DATASET_V1, 1, BiVersionStatus.PUBLISHED, versionNo),
                                prior, expectedStable),
                        (expectedStable, versionNo, prior) -> datasetRepository.publish(
                                APP_ID, P_DATASET_ID,
                                matrixDatasetVersion(
                                        P_DATASET_V2, 2, BiVersionStatus.PUBLISHED, versionNo),
                                prior, expectedStable),
                        () -> datasetRepository.find(APP_ID, P_DATASET_ID).orElseThrow()
                                .currentPublishedVersionId(),
                        () -> datasetRepository.find(APP_ID, P_DATASET_ID).orElseThrow().versionNo(),
                        id -> datasetRepository.findPinnedAggregate(APP_ID, id).orElseThrow().status()),
                new PublishFixture(
                        "Dimension", P_DIMENSION_V1, P_DIMENSION_V2,
                        (expectedStable, versionNo, prior) -> semanticRepository.publishDimension(
                                APP_ID, P_DIMENSION_ID,
                                matrixDimensionVersion(P_DIMENSION_V1, 1, P_DATASET_V1,
                                        BiVersionStatus.PUBLISHED, versionNo),
                                prior, expectedStable),
                        (expectedStable, versionNo, prior) -> semanticRepository.publishDimension(
                                APP_ID, P_DIMENSION_ID,
                                matrixDimensionVersion(P_DIMENSION_V2, 2, P_DATASET_V2,
                                        BiVersionStatus.PUBLISHED, versionNo),
                                prior, expectedStable),
                        () -> semanticRepository.findDimension(APP_ID, P_DIMENSION_ID).orElseThrow()
                                .currentPublishedVersionId(),
                        () -> semanticRepository.findDimension(APP_ID, P_DIMENSION_ID).orElseThrow()
                                .versionNo(),
                        id -> semanticRepository.findPinnedDimension(APP_ID, id).orElseThrow()
                                .status()),
                new PublishFixture(
                        "Metric", P_METRIC_V1, P_METRIC_V2,
                        (expectedStable, versionNo, prior) -> semanticRepository.publishMetric(
                                APP_ID, P_METRIC_ID,
                                matrixMetricVersion(P_METRIC_V1, 1, P_DATASET_V1,
                                        BiVersionStatus.PUBLISHED, versionNo),
                                prior, expectedStable),
                        (expectedStable, versionNo, prior) -> semanticRepository.publishMetric(
                                APP_ID, P_METRIC_ID,
                                matrixMetricVersion(P_METRIC_V2, 2, P_DATASET_V2,
                                        BiVersionStatus.PUBLISHED, versionNo),
                                prior, expectedStable),
                        () -> semanticRepository.findMetric(APP_ID, P_METRIC_ID).orElseThrow()
                                .currentPublishedVersionId(),
                        () -> semanticRepository.findMetric(APP_ID, P_METRIC_ID).orElseThrow()
                                .versionNo(),
                        id -> semanticRepository.findPinnedMetric(APP_ID, id).orElseThrow().status()),
                new PublishFixture(
                        "Chart", P_CHART_V1, P_CHART_V2,
                        (expectedStable, versionNo, prior) -> chartRepository.publish(
                                APP_ID, P_CHART_ID,
                                matrixChartVersion(P_CHART_V1, 1, P_DATASET_V1,
                                        P_DIMENSION_V1, P_METRIC_V1,
                                        BiVersionStatus.PUBLISHED, versionNo),
                                prior, expectedStable),
                        (expectedStable, versionNo, prior) -> chartRepository.publish(
                                APP_ID, P_CHART_ID,
                                matrixChartVersion(P_CHART_V2, 2, P_DATASET_V2,
                                        P_DIMENSION_V2, P_METRIC_V2,
                                        BiVersionStatus.PUBLISHED, versionNo),
                                prior, expectedStable),
                        () -> chartRepository.find(APP_ID, P_CHART_ID).orElseThrow()
                                .currentPublishedVersionId(),
                        () -> chartRepository.find(APP_ID, P_CHART_ID).orElseThrow().versionNo(),
                        id -> chartRepository.findPinnedAggregate(APP_ID, id).orElseThrow().status()),
                new PublishFixture(
                        "Dashboard", P_DASHBOARD_V1, P_DASHBOARD_V2,
                        (expectedStable, versionNo, prior) -> dashboardRepository.publish(
                                APP_ID, P_DASHBOARD_ID,
                                matrixDashboardVersion(P_DASHBOARD_V1, 1, P_CHART_V1,
                                        P_DIMENSION_V1, BiVersionStatus.PUBLISHED, versionNo),
                                prior, expectedStable),
                        (expectedStable, versionNo, prior) -> dashboardRepository.publish(
                                APP_ID, P_DASHBOARD_ID,
                                matrixDashboardVersion(P_DASHBOARD_V2, 2, P_CHART_V2,
                                        P_DIMENSION_V2, BiVersionStatus.PUBLISHED, versionNo),
                                prior, expectedStable),
                        () -> dashboardRepository.find(APP_ID, P_DASHBOARD_ID).orElseThrow()
                                .currentPublishedVersionId(),
                        () -> dashboardRepository.find(APP_ID, P_DASHBOARD_ID).orElseThrow()
                                .versionNo(),
                        id -> dashboardRepository.findPinnedAggregate(APP_ID, id).orElseThrow()
                                .status())
        );
    }

    private static void assertUnpublished(PublishFixture fixture) {
        assertThat(fixture.currentVersionId().get()).as(fixture.name()).isNull();
        assertThat(fixture.stableVersionNo().get()).as(fixture.name()).isZero();
        assertThat(fixture.versionStatus().apply(fixture.firstVersionId()))
                .as(fixture.name()).isEqualTo(BiVersionStatus.DRAFT);
    }

    private static String versionTable(String resource) {
        return switch (resource) {
            case "Dataset" -> "bi_dataset_version";
            case "Dimension" -> "bi_dimension_version";
            case "Metric" -> "bi_metric_version";
            case "Chart" -> "bi_chart_version";
            case "Dashboard" -> "bi_dashboard_version";
            default -> throw new IllegalArgumentException("Unknown BI resource: " + resource);
        };
    }

    private static BiDataset matrixDataset() {
        return new BiDataset(
                P_DATASET_ID, APP_ID, "PUBLISH_DATASET", "Publish Dataset", null,
                null, false, 7L, 7L, CREATED_AT, CREATED_AT, 0L);
    }

    private static BiDatasetVersion matrixDatasetVersion(
            long versionId, int revisionNo, BiVersionStatus status, long versionNo
    ) {
        return new BiDatasetVersion(
                versionId, APP_ID, P_DATASET_ID, revisionNo, status,
                201L, 202L, DIGEST, 301L, 302L, DIGEST,
                "{}", OUTPUT_SCHEMA, List.of(), "order", BiDataScopeEnforcement.SQL_GUARD,
                DIGEST, 100, 10, 180, DIGEST, validValidation(),
                audit(status), versionNo);
    }

    private static BiDimension matrixDimension() {
        return new BiDimension(
                P_DIMENSION_ID, APP_ID, P_DATASET_ID, "PUBLISH_TIME", "Publish time",
                null, null, false, 7L, 7L, CREATED_AT, CREATED_AT, 0L);
    }

    private static BiDimensionVersion matrixDimensionVersion(
            long versionId, int revisionNo, long datasetVersionId,
            BiVersionStatus status, long versionNo
    ) {
        return new BiDimensionVersion(
                versionId, APP_ID, P_DIMENSION_ID, revisionNo, status,
                P_DATASET_ID, datasetVersionId, "created_at",
                DimensionValueType.DATETIME, DimensionSemanticType.TIME,
                List.of(TimeGranularity.DAY), "Asia/Hong_Kong", TemporalSemantics.ISO_V1,
                List.of(DimensionFilterOperator.EQ), null, "yyyy-MM-dd", "ASC",
                DIGEST, validValidation(), audit(status), versionNo);
    }

    private static BiMetric matrixMetric() {
        return new BiMetric(
                P_METRIC_ID, APP_ID, P_DATASET_ID, "PUBLISH_VALUE", "Publish value",
                null, null, false, 7L, 7L, CREATED_AT, CREATED_AT, 0L);
    }

    private static BiMetricVersion matrixMetricVersion(
            long versionId, int revisionNo, long datasetVersionId,
            BiVersionStatus status, long versionNo
    ) {
        return new BiMetricVersion(
                versionId, APP_ID, P_METRIC_ID, revisionNo, status,
                P_DATASET_ID, datasetVersionId, "amount", MetricAggregation.SUM,
                DimensionValueType.DECIMAL, "#,##0.00", "HKD",
                MetricEmptyValuePolicy.ZERO, DIGEST, validValidation(), audit(status), versionNo);
    }

    private static BiChart matrixChart() {
        return new BiChart(
                P_CHART_ID, APP_ID, "PUBLISH_CHART", "Publish Chart", null,
                null, false, 7L, 7L, CREATED_AT, CREATED_AT, 0L);
    }

    private static BiChartVersion matrixChartVersion(
            long versionId, int revisionNo, long datasetVersionId,
            long dimensionVersionId, long metricVersionId,
            BiVersionStatus status, long versionNo
    ) {
        return new BiChartVersion(
                versionId, APP_ID, P_CHART_ID, revisionNo, status, datasetVersionId,
                BiChartType.LINE,
                List.of(new BiChartDimensionBinding(
                        dimensionVersionId, BiChartDimensionRole.CATEGORY, 0, null)),
                List.of(new BiChartMetricBinding(
                        metricVersionId, BiChartMetricRole.VALUE, 0)),
                null, 10, defaultChartStyle(), DIGEST,
                validValidation(), audit(status), versionNo);
    }

    private static BiDashboard matrixDashboard() {
        return new BiDashboard(
                P_DASHBOARD_ID, APP_ID, "PUBLISH_DASHBOARD", "Publish Dashboard", null,
                null, false, false, 0, 7L, 7L, CREATED_AT, CREATED_AT, 0L);
    }

    private static BiDashboardVersion matrixDashboardVersion(
            long versionId, int revisionNo, long chartVersionId, long dimensionVersionId,
            BiVersionStatus status, long versionNo
    ) {
        return new BiDashboardVersion(
                versionId, APP_ID, P_DASHBOARD_ID, revisionNo, status,
                "Publish Dashboard", null, null, null, 12, 32, 16,
                List.of(new BiDashboardWidget(
                        "value", chartVersionId, 0, 0, 12, 4, 3, 2,
                        null, true, null)),
                List.of(new BiDashboardFilter(
                        "period", "Period", DimensionValueType.DATETIME,
                        DimensionFilterOperator.EQ, false, null)),
                List.of(new BiDashboardFilterBinding(
                        "period", "value", chartVersionId, dimensionVersionId, null)),
                DIGEST, validValidation(), audit(status), versionNo);
    }

    private static BiVersionAudit audit(BiVersionStatus status) {
        return status == BiVersionStatus.DRAFT ? draftAudit() : publishedAudit();
    }

    @FunctionalInterface
    private interface PublishAttempt {
        boolean publish(long expectedStableVersionNo, long expectedDraftVersionNo, Long priorId);
    }

    private record PublishFixture(
            String name,
            Long firstVersionId,
            Long secondVersionId,
            PublishAttempt first,
            PublishAttempt second,
            Supplier<Long> currentVersionId,
            Supplier<Long> stableVersionNo,
            Function<Long, BiVersionStatus> versionStatus
    ) {
    }

    private void insertDependencyChain() {
        datasetRepository.insert(dataset());
        datasetRepository.insertDraftAggregate(datasetDraft());
        semanticRepository.insertDimension(dimension());
        semanticRepository.insertDimension(secondDimension());
        semanticRepository.insertMetric(metric());
        semanticRepository.insertMetric(new BiMetric(
                502L, APP_ID, 101L, "COUNT", "Count", null, null, false,
                7L, 7L, CREATED_AT, CREATED_AT, 0L));
        semanticRepository.insertDimensionDraft(dimensionDraft());
        semanticRepository.insertDimensionDraft(secondDimensionDraft());
        semanticRepository.insertMetricDraft(metricDraft());
        semanticRepository.insertMetricDraft(new BiMetricVersion(
                512L, APP_ID, 502L, 1, BiVersionStatus.DRAFT, 101L, 111L, null,
                MetricAggregation.COUNT_ROWS, DimensionValueType.INTEGER,
                "0", null, MetricEmptyValuePolicy.ZERO,
                DIGEST, null, draftAudit(), 0L));
        chartRepository.insert(chart());
        chartRepository.insert(new BiChart(
                602L, APP_ID, "TREND", "Trend", null, null, false,
                7L, 7L, CREATED_AT, CREATED_AT, 0L));
        chartRepository.insertDraftAggregate(chartDraft());
        chartRepository.insertDraftAggregate(new BiChartVersion(
                612L, APP_ID, 602L, 1, BiVersionStatus.DRAFT, 111L, BiChartType.KPI,
                List.of(), List.of(new BiChartMetricBinding(
                        511L, BiChartMetricRole.VALUE, 0)),
                null, null, defaultChartStyle(), DIGEST, null, draftAudit(), 0L));
        dashboardRepository.insert(dashboard());
        dashboardRepository.insertDraftAggregate(dashboardDraft());
    }

    private static BiDataset dataset() {
        return new BiDataset(
                101L, APP_ID, "SALES", "Sales", null, null, false,
                7L, 7L, CREATED_AT, CREATED_AT, 0L);
    }

    private static void assertDatasetDefinitionUnchanged(
            BiDatasetVersion expected,
            BiDatasetVersion actual
    ) {
        assertThat(actual)
                .extracting(
                        BiDatasetVersion::exchangeQueryId,
                        BiDatasetVersion::exchangeQueryVersionId,
                        BiDatasetVersion::exchangeQueryDigest,
                        BiDatasetVersion::exchangeDataSourceId,
                        BiDatasetVersion::exchangeDataSourceVersionId,
                        BiDatasetVersion::exchangeDataSourceDigest,
                        BiDatasetVersion::parameterSchemaSnapshot,
                        BiDatasetVersion::outputSchemaSnapshot,
                        BiDatasetVersion::parameterBindings,
                        BiDatasetVersion::dataScopeResourceCode,
                        BiDatasetVersion::dataScopeEnforcement,
                        BiDatasetVersion::querySecurityScopeContractDigest,
                        BiDatasetVersion::maxRows,
                        BiDatasetVersion::queryTimeoutSeconds,
                        BiDatasetVersion::cacheTtlSeconds,
                        version -> version.audit().createdBy(),
                        version -> version.audit().createdAt(),
                        version -> version.audit().publishedBy(),
                        version -> version.audit().publishedAt(),
                        BiDatasetVersion::contentDigest)
                .containsExactly(
                        expected.exchangeQueryId(), expected.exchangeQueryVersionId(),
                        expected.exchangeQueryDigest(), expected.exchangeDataSourceId(),
                        expected.exchangeDataSourceVersionId(), expected.exchangeDataSourceDigest(),
                        expected.parameterSchemaSnapshot(), expected.outputSchemaSnapshot(),
                        expected.parameterBindings(), expected.dataScopeResourceCode(),
                        expected.dataScopeEnforcement(),
                        expected.querySecurityScopeContractDigest(), expected.maxRows(),
                        expected.queryTimeoutSeconds(), expected.cacheTtlSeconds(),
                        expected.audit().createdBy(), expected.audit().createdAt(),
                        expected.audit().publishedBy(), expected.audit().publishedAt(),
                        expected.contentDigest());
    }

    private static BiDatasetVersion datasetDraft() {
        return datasetDraft(null);
    }

    private static BiDatasetVersion datasetDraft(BiValidationResult validation) {
        return datasetDraft(111L, 1, validation);
    }

    private static BiDatasetVersion datasetDraft(
            long versionId,
            int revision,
            BiValidationResult validation
    ) {
        return new BiDatasetVersion(
                versionId, APP_ID, 101L, revision, BiVersionStatus.DRAFT,
                201L, 202L, DIGEST, 301L, 302L, DIGEST,
                "{}", OUTPUT_SCHEMA, List.of(), "order", BiDataScopeEnforcement.SQL_GUARD,
                DIGEST, 100, 10, 180, DIGEST, validation, draftAudit(), 0L);
    }

    private static BiDatasetVersion publishedDataset(long versionId, int revision) {
        return new BiDatasetVersion(
                versionId, APP_ID, 101L, revision, BiVersionStatus.PUBLISHED,
                201L, 202L, DIGEST, 301L, 302L, DIGEST,
                "{}", OUTPUT_SCHEMA, List.of(), "order", BiDataScopeEnforcement.SQL_GUARD,
                DIGEST, 100, 10, 180, DIGEST, validValidation(), publishedAudit(), 0L);
    }

    private static BiDimension dimension() {
        return new BiDimension(
                401L, APP_ID, 101L, "CREATED_AT", "Created at", null, null, false,
                7L, 7L, CREATED_AT, CREATED_AT, 0L);
    }

    private static BiDimensionVersion dimensionDraft() {
        return new BiDimensionVersion(
                411L, APP_ID, 401L, 1, BiVersionStatus.DRAFT, 101L, 111L, "created_at",
                DimensionValueType.DATETIME, DimensionSemanticType.TIME,
                List.of(TimeGranularity.DAY), "Asia/Hong_Kong", TemporalSemantics.ISO_V1,
                List.of(DimensionFilterOperator.EQ), null, "yyyy-MM-dd", "ASC",
                DIGEST, null, draftAudit(), 0L);
    }

    private static BiDimension secondDimension() {
        return new BiDimension(
                405L, APP_ID, 101L, "REGION", "Region", null, null, false,
                7L, 7L, CREATED_AT, CREATED_AT, 0L);
    }

    private static BiDimensionVersion secondDimensionDraft() {
        return new BiDimensionVersion(
                415L, APP_ID, 405L, 1, BiVersionStatus.DRAFT, 101L, 111L, "region",
                DimensionValueType.STRING, DimensionSemanticType.CATEGORY, List.of(), null,
                TemporalSemantics.ISO_V1, List.of(DimensionFilterOperator.EQ),
                null, null, null, DIGEST, null, draftAudit(), 0L);
    }

    private static BiMetric metric() {
        return new BiMetric(
                501L, APP_ID, 101L, "REVENUE", "Revenue", null, null, false,
                7L, 7L, CREATED_AT, CREATED_AT, 0L);
    }

    private static BiMetricVersion metricDraft() {
        return new BiMetricVersion(
                511L, APP_ID, 501L, 1, BiVersionStatus.DRAFT, 101L, 111L, "amount",
                MetricAggregation.SUM, DimensionValueType.DECIMAL,
                "#,##0.00", "HKD", MetricEmptyValuePolicy.ZERO,
                DIGEST, null, draftAudit(), 0L);
    }

    private static BiChart chart() {
        return new BiChart(
                601L, APP_ID, "REVENUE", "Revenue", null, null, false,
                7L, 7L, CREATED_AT, CREATED_AT, 0L);
    }

    private static BiChartVersion chartDraft() {
        return new BiChartVersion(
                611L, APP_ID, 601L, 1, BiVersionStatus.DRAFT, 111L, BiChartType.LINE,
                List.of(
                        new BiChartDimensionBinding(
                                411L, BiChartDimensionRole.CATEGORY, 0, null),
                        new BiChartDimensionBinding(
                                415L, BiChartDimensionRole.SERIES, 1, null)),
                List.of(
                        new BiChartMetricBinding(511L, BiChartMetricRole.VALUE, 0),
                        new BiChartMetricBinding(512L, BiChartMetricRole.VALUE, 1)),
                null, 10, defaultChartStyle(), DIGEST, null, draftAudit(), 0L);
    }

    private static BiChartStyle defaultChartStyle() {
        return new BiChartStyle(false, true, false, List.of(), null);
    }

    private static BiDashboard dashboard() {
        return new BiDashboard(
                701L, APP_ID, "OVERVIEW", "Overview", null, null, false, false, 0,
                7L, 7L, CREATED_AT, CREATED_AT, 0L);
    }

    private static BiDashboardVersion dashboardDraft() {
        return dashboardDraft(null);
    }

    private static BiDashboardVersion dashboardDraft(BiValidationResult validation) {
        return new BiDashboardVersion(
                711L, APP_ID, 701L, 1, BiVersionStatus.DRAFT,
                "Overview", "Daily status", null, null, 12, 32, 16,
                List.of(
                        new BiDashboardWidget(
                                "sales", 611L, 0, 0, 6, 4, 3, 2, null, true, null),
                        new BiDashboardWidget(
                                "trend", 612L, 6, 0, 6, 4, 3, 2, null, true, null)),
                List.of(
                        new BiDashboardFilter(
                                "region", "Region", DimensionValueType.STRING,
                                DimensionFilterOperator.EQ, false,
                                new BiScalar(BiScalarType.STRING, "HK")),
                        new BiDashboardFilter(
                                "from", "From", DimensionValueType.DATE,
                                DimensionFilterOperator.GTE, true, null)),
                List.of(
                        new BiDashboardFilterBinding("region", "sales", 611L, 411L, null),
                        new BiDashboardFilterBinding("from", "sales", 611L, null, "from")),
                DIGEST, validation, draftAudit(), 0L);
    }

    private static BiDashboardVersion publishedDashboard() {
        BiDashboardVersion draft = dashboardDraft(validValidation());
        return new BiDashboardVersion(
                draft.versionId(), draft.appId(), draft.dashboardId(), draft.revisionNo(),
                BiVersionStatus.PUBLISHED, draft.title(), draft.subtitle(), draft.description(),
                draft.viewPermissionCode(), draft.gridColumns(), draft.rowHeight(), draft.gridGap(),
                draft.widgets(), draft.filters(), draft.filterBindings(), draft.contentDigest(),
                draft.validation(), publishedAudit(), draft.versionNo());
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("timed out waiting for test coordination");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("test coordination interrupted", exception);
        }
    }

    private static BiVersionAudit draftAudit() {
        return new BiVersionAudit(7L, null, CREATED_AT, CREATED_AT, null, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 7L);
    }

    private static BiVersionAudit publishedAudit() {
        return new BiVersionAudit(7L, 8L, CREATED_AT, PUBLISHED_AT, PUBLISHED_AT, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 8L);
    }

    private static BiValidationResult validValidation() {
        return new BiValidationResult(true, DIGEST, List.of(), VALIDATED_AT);
    }
}

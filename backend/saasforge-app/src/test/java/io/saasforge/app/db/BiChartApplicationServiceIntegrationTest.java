package io.saasforge.app.db;

import io.saasforge.bi.application.chart.BiChartApplicationService;
import io.saasforge.bi.application.chart.BiChartValidator;
import io.saasforge.bi.application.chart.BiResultShaper;
import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.domain.chart.BiChart;
import io.saasforge.bi.domain.chart.BiChartDimensionRole;
import io.saasforge.bi.domain.chart.BiChartMetricRole;
import io.saasforge.bi.domain.chart.BiChartStyle;
import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.chart.BiChartVersion;
import io.saasforge.bi.domain.semantic.BiMetric;
import io.saasforge.bi.domain.version.BiVersionStatus;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import io.saasforge.bi.domain.semantic.BiDimensionVersion;
import io.saasforge.bi.domain.semantic.BiMetricVersion;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.semantic.DimensionSemanticType;
import io.saasforge.bi.domain.semantic.DimensionFilterOperator;
import io.saasforge.bi.domain.semantic.TemporalSemantics;
import io.saasforge.bi.domain.semantic.MetricAggregation;
import io.saasforge.bi.domain.semantic.MetricEmptyValuePolicy;
import io.saasforge.app.testsupport.OwnedMetadataFixtureReset;
import io.saasforge.app.testsupport.OwnedMetadataFixtureReset.Family;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers(disabledWithoutDocker = true)
class BiChartApplicationServiceIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-08-11T10:00:00.123456Z");
    private static final Instant NON_MICROSECOND_NOW =
            Instant.parse("2026-08-11T10:00:00.123456100Z");

    @Container
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private BiChartRepository chartRepository;
    @Autowired
    private BiDatasetRepository datasetRepository;
    @Autowired
    private BiSemanticRepository semanticRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private PlatformTransactionManager transactionManager;

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void cleanAndSeedDependencies() {
        OwnedMetadataFixtureReset.reset(jdbcTemplate, POSTGRES, Family.BI, Family.REPORTING);
        seedDependencies();
    }

    @Test
    void realTransactionRollsBackStableWhenLateDraftInsertFails() {
        jdbcTemplate.update("""
                insert into bi_chart (
                    id, app_id, chart_code, chart_name, enabled,
                    created_by, updated_by, created_at, updated_at, version_no
                ) values (8000, 1, 'COLLISION_OWNER', 'Collision owner', false,
                    1, 1, ?, ?, 0)
                """, timestamp(NOW.minusSeconds(20)), timestamp(NOW.minusSeconds(20)));
        jdbcTemplate.update("""
                insert into bi_chart_version (updated_by_type, updated_by,
                    id, app_id, chart_id, revision_no, status, content_digest,
                    created_by, created_at, updated_at, version_no, dataset_version_id,
                    chart_type, sort_payload, style_payload
                ) values ('SYS_USER', 1, 9002, 1, 8000, 1, 'DRAFT', ?, 1, ?, ?, 0, 200,
                    'KPI', '{}'::jsonb, '{"legend":false,"tooltip":true,"labels":false,"colors":[],"decimalScale":null}'::jsonb)
                """, "f".repeat(64), timestamp(NOW.minusSeconds(10)),
                timestamp(NOW.minusSeconds(10)));

        BiChartApplicationService service = service(new AtomicLong(9000L));

        assertThatThrownBy(() -> service.create(context(), createCommand()))
                .isInstanceOfSatisfying(BiRuntimeException.class,
                        error -> assertThat(error.code()).isEqualTo("BI_CONFLICT"));
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from bi_chart where id = 9001", Long.class)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from bi_chart_version where id = 9002", Long.class)).isOne();
    }

    @Test
    void realRepositoriesCreateAndReloadTypedGranularityWithoutLosingDigest() {
        AtomicLong ids = new AtomicLong(9100L);
        BiChartApplicationService service = service(ids);
        BiChartApplicationService.ChartCreation creation = service.create(
                context(), createCommand());

        assertThat(chartRepository.find(1L, creation.chart().id())).contains(creation.chart());
        assertThat(chartRepository.findDraftAggregate(1L, creation.chart().id()))
                .contains(creation.draft());
        assertThat(jdbcTemplate.queryForObject("""
                select time_granularity from bi_chart_dimension_binding
                where chart_version_id = ?
                """, String.class, creation.draft().versionId())).isNull();
    }

    @Test
    void lateRepositoryFailureRollsBackPublishedPointerAndDraftPromotion() {
        BiChartApplicationService service = service(new AtomicLong(9200L));
        BiChartApplicationService.ChartCreation creation = service.create(
                context(), createCommand());
        var validation = service.validate(context(), new BiChartApplicationService.ValidateCommand(
                creation.draft().versionId(), creation.draft().versionNo()));
        assertThat(validation.valid()).as("chart validation: %s", validation.issues()).isTrue();
        BiChartVersion validated = chartRepository.findPinnedAggregate(
                1L, creation.draft().versionId()).orElseThrow();

        BiChartRepository failingRepository = spy(chartRepository);
        doAnswer(invocation -> {
            chartRepository.publish(
                    invocation.getArgument(0), invocation.getArgument(1),
                    invocation.getArgument(2), invocation.getArgument(3),
                    invocation.getArgument(4));
            throw new DataAccessResourceFailureException("late publish failure");
        }).when(failingRepository).publish(
                anyLong(), anyLong(), any(), any(), anyLong());
        BiChartApplicationService failingService = service(
                failingRepository, new AtomicLong(9250L), NOW);

        assertThatThrownBy(() -> failingService.publish(context(),
                new BiChartApplicationService.PublishCommand(
                        validated.versionId(), validated.versionNo(), 0L)))
                .isInstanceOfSatisfying(BiRuntimeException.class,
                        error -> assertThat(error.code())
                                .isEqualTo("BI_PERSISTENCE_UNAVAILABLE"));

        BiChart stable = chartRepository.find(1L, creation.chart().id()).orElseThrow();
        BiChartVersion rolledBack = chartRepository.findPinnedAggregate(
                1L, validated.versionId()).orElseThrow();
        assertThat(stable.currentPublishedVersionId()).isNull();
        assertThat(stable.versionNo()).isZero();
        assertThat(rolledBack.status()).isEqualTo(BiVersionStatus.DRAFT);
        assertThat(rolledBack.versionNo()).isEqualTo(validated.versionNo());
    }

    @Test
    void dependencyStateRacePreventsPublicationWithoutMovingTheStablePointer() {
        BiChartApplicationService service = service(new AtomicLong(9300L));
        BiChartApplicationService.ChartCreation creation = service.create(
                context(), createCommand());
        service.validate(context(), new BiChartApplicationService.ValidateCommand(
                creation.draft().versionId(), creation.draft().versionNo()));
        BiChartVersion validated = chartRepository.findPinnedAggregate(
                1L, creation.draft().versionId()).orElseThrow();
        jdbcTemplate.update("update bi_metric set enabled = false where id = 41");

        assertThatThrownBy(() -> service.publish(context(),
                new BiChartApplicationService.PublishCommand(
                        validated.versionId(), validated.versionNo(), 0L)))
                .isInstanceOfSatisfying(BiRuntimeException.class,
                        error -> assertThat(error.code())
                                .isEqualTo("BI_CHART_DEPENDENCY_CHANGED"));

        assertThat(chartRepository.find(1L, creation.chart().id()).orElseThrow()
                .currentPublishedVersionId()).isNull();
        assertThat(chartRepository.findPinnedAggregate(1L, validated.versionId())
                .orElseThrow().status()).isEqualTo(BiVersionStatus.DRAFT);
    }

    @Test
    void dependencyMutationBlocksChartPublishThenCommittedStateIsRevalidated()
            throws Exception {
        BiChartApplicationService service = service(new AtomicLong(9350L));
        BiChartApplicationService.ChartCreation creation = service.create(
                context(), createCommand());
        service.validate(context(), new BiChartApplicationService.ValidateCommand(
                creation.draft().versionId(), creation.draft().versionNo()));
        BiChartVersion validated = chartRepository.findPinnedAggregate(
                1L, creation.draft().versionId()).orElseThrow();
        CountDownLatch dependencyChangedButUncommitted = new CountDownLatch(1);
        CountDownLatch allowCommit = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> dependencyChange = executor.submit(() ->
                    new TransactionTemplate(transactionManager).execute(status -> {
                        BiMetric metric =
                                semanticRepository.lockMetric(1L, 41L).orElseThrow();
                        boolean changed = semanticRepository.updateMetricEnabled(
                                1L, 41L, false, 701L, NOW.plusSeconds(1),
                                metric.versionNo());
                        dependencyChangedButUncommitted.countDown();
                        await(allowCommit);
                        return changed;
                    }));
            assertThat(dependencyChangedButUncommitted.await(5, TimeUnit.SECONDS)).isTrue();
            Future<String> publisher = executor.submit(() -> {
                try {
                    service.publish(context(), new BiChartApplicationService.PublishCommand(
                            validated.versionId(), validated.versionNo(), 0L));
                    return "unexpected";
                } catch (BiRuntimeException exception) {
                    return exception.code();
                }
            });
            assertThatThrownBy(() -> publisher.get(300, TimeUnit.MILLISECONDS))
                    .isInstanceOf(TimeoutException.class);
            allowCommit.countDown();

            assertThat(dependencyChange.get(5, TimeUnit.SECONDS)).isTrue();
            assertThat(publisher.get(5, TimeUnit.SECONDS))
                    .isEqualTo("BI_CHART_DEPENDENCY_CHANGED");
            assertThat(chartRepository.find(1L, creation.chart().id()).orElseThrow()
                    .currentPublishedVersionId()).isNull();
            assertThat(chartRepository.findPinnedAggregate(1L, validated.versionId())
                    .orElseThrow().status()).isEqualTo(BiVersionStatus.DRAFT);
        } finally {
            allowCommit.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void createDraftWaitsForChartV2PublishAndClonesCommittedRevisionThree()
            throws Exception {
        AtomicLong setupIds = new AtomicLong(9600L);
        BiChartApplicationService setup = service(setupIds);
        BiChartApplicationService.ChartCreation creation = setup.create(
                context(), createCommand());
        setup.validate(context(), new BiChartApplicationService.ValidateCommand(
                creation.draft().versionId(), creation.draft().versionNo()));
        BiChartVersion firstValidated = chartRepository.findPinnedAggregate(
                1L, creation.draft().versionId()).orElseThrow();
        BiChartVersion firstPublished = setup.publish(context(),
                new BiChartApplicationService.PublishCommand(
                        firstValidated.versionId(), firstValidated.versionNo(), 0L));
        BiChartVersion secondDraft = setup.createDraft(context(), creation.chart().id());
        setup.validate(context(), new BiChartApplicationService.ValidateCommand(
                secondDraft.versionId(), secondDraft.versionNo()));
        BiChartVersion secondValidated = chartRepository.findPinnedAggregate(
                1L, secondDraft.versionId()).orElseThrow();

        CountDownLatch pointerSwappedButUncommitted = new CountDownLatch(1);
        CountDownLatch allowCommit = new CountDownLatch(1);
        BiChartRepository blockingRepository = spy(chartRepository);
        doAnswer(invocation -> {
            boolean changed = chartRepository.publish(
                    invocation.getArgument(0), invocation.getArgument(1),
                    invocation.getArgument(2), invocation.getArgument(3),
                    invocation.getArgument(4));
            pointerSwappedButUncommitted.countDown();
            await(allowCommit);
            return changed;
        }).when(blockingRepository).publish(
                anyLong(), anyLong(), any(), any(), anyLong());
        BiChartApplicationService publisher = service(
                blockingRepository, new AtomicLong(9700L), NOW.plusSeconds(10));
        BiChartApplicationService drafter = service(
                chartRepository, new AtomicLong(secondDraft.versionId()), NOW.plusSeconds(10));
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<BiChartVersion> publish = executor.submit(() -> publisher.publish(
                    context(), new BiChartApplicationService.PublishCommand(
                            secondValidated.versionId(), secondValidated.versionNo(), 1L)));
            assertThat(pointerSwappedButUncommitted.await(5, TimeUnit.SECONDS)).isTrue();
            Future<BiChartVersion> clone = executor.submit(() ->
                    drafter.createDraft(context(), creation.chart().id()));
            assertThatThrownBy(() -> clone.get(300, TimeUnit.MILLISECONDS))
                    .isInstanceOf(TimeoutException.class);
            allowCommit.countDown();

            BiChartVersion secondPublished = publish.get(5, TimeUnit.SECONDS);
            BiChartVersion thirdDraft = clone.get(5, TimeUnit.SECONDS);
            assertThat(secondPublished.revisionNo()).isEqualTo(2);
            assertThat(thirdDraft.revisionNo()).isEqualTo(3);
            assertThat(thirdDraft.contentDigest()).isEqualTo(secondPublished.contentDigest());
            assertThat(thirdDraft.dimensionBindings())
                    .isEqualTo(secondPublished.dimensionBindings());
            assertThat(thirdDraft.metricBindings()).isEqualTo(secondPublished.metricBindings());
            assertThat(chartRepository.find(1L, creation.chart().id()).orElseThrow()
                    .currentPublishedVersionId()).isEqualTo(secondPublished.versionId());
            assertThat(firstPublished.versionId()).isNotEqualTo(secondPublished.versionId());
            assertThat(chartRepository.findDraftAggregate(1L, creation.chart().id()))
                    .contains(thirdDraft);
        } finally {
            allowCommit.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void nonMicrosecondPublishReloadsFreshAndCreateDraftClonesFinalPointer() {
        BiChartApplicationService service = service(
                chartRepository, new AtomicLong(9400L), NON_MICROSECOND_NOW);
        BiChartApplicationService.ChartCreation creation = service.create(
                context(), createCommand());
        service.validate(context(), new BiChartApplicationService.ValidateCommand(
                creation.draft().versionId(), creation.draft().versionNo()));
        BiChartVersion validated = chartRepository.findPinnedAggregate(
                1L, creation.draft().versionId()).orElseThrow();

        BiChartVersion published = service.publish(context(),
                new BiChartApplicationService.PublishCommand(
                        validated.versionId(), validated.versionNo(), 0L));
        BiChartVersion clone = service.createDraft(context(), creation.chart().id());
        BiChartVersion persistedClone = chartRepository.findDraftAggregate(
                1L, creation.chart().id()).orElseThrow();

        assertThat(published.status()).isEqualTo(BiVersionStatus.PUBLISHED);
        assertThat(published.audit().publishedAt().getNano() % 1_000).isZero();
        assertThat(chartRepository.find(1L, creation.chart().id()).orElseThrow()
                .currentPublishedVersionId()).isEqualTo(published.versionId());
        assertThat(clone.datasetVersionId()).isEqualTo(published.datasetVersionId());
        assertThat(persistedClone.dimensionBindings())
                .isEqualTo(published.dimensionBindings());
        assertThat(persistedClone.metricBindings()).isEqualTo(published.metricBindings());
        assertThat(persistedClone.contentDigest()).isEqualTo(published.contentDigest());
    }

    @Test
    void appScopeHidesAnotherAppsChartWithoutChangingItsDraft() {
        BiChartApplicationService service = service(new AtomicLong(9500L));
        BiChartApplicationService.ChartCreation creation = service.create(
                context(), createCommand());

        assertThatThrownBy(() -> service.createDraft(otherAppContext(), creation.chart().id()))
                .isInstanceOfSatisfying(BiRuntimeException.class,
                        error -> assertThat(error.code()).isEqualTo("BI_RESOURCE_NOT_FOUND"));
        assertThat(chartRepository.findDraftAggregate(1L, creation.chart().id()))
                .contains(creation.draft());
        assertThat(chartRepository.find(2L, creation.chart().id())).isEmpty();
    }

    private BiChartApplicationService service(AtomicLong ids) {
        return service(chartRepository, ids, NOW);
    }

    private BiChartApplicationService service(
            BiChartRepository repository,
            AtomicLong ids,
            Instant now
    ) {
        return new BiChartApplicationService(
                repository, datasetRepository, semanticRepository,
                new BiChartValidator(Clock.fixed(now, ZoneOffset.UTC)), new BiResultShaper(),
                Clock.fixed(now, ZoneOffset.UTC), ids::incrementAndGet,
                new TransactionTemplate(transactionManager));
    }

    private static BiChartApplicationService.CreateCommand createCommand() {
        return new BiChartApplicationService.CreateCommand(
                "REAL_CHART", "Real Chart", null, 200L, BiChartType.BAR,
                List.of(new BiChartApplicationService.DimensionBindingCommand(
                        301L, BiChartDimensionRole.CATEGORY, null)),
                List.of(new BiChartApplicationService.MetricBindingCommand(
                        401L, BiChartMetricRole.VALUE)), null, 10,
                new BiChartStyle(true, true, false, List.of("#112233"), 2));
    }

    private void seedDependencies() {
        var dimensionDigest = BiDimensionVersion.draft(301L, 1L, 31L, 1, 20L, 200L, "region",
                DimensionValueType.STRING, DimensionSemanticType.CATEGORY, List.of(), null, TemporalSemantics.ISO_V1,
                List.of(DimensionFilterOperator.EQ, DimensionFilterOperator.IN, DimensionFilterOperator.IS_NULL),
                null, null, "ASC", 1L, NOW.minusSeconds(100)).contentDigest();
        var metricDigest = BiMetricVersion.draft(401L, 1L, 41L, 1, 20L, 200L, "amount", MetricAggregation.SUM,
                DimensionValueType.DECIMAL, null, null, MetricEmptyValuePolicy.ZERO, 1L, NOW.minusSeconds(100)).contentDigest();
        jdbcTemplate.update("""
                insert into bi_dataset (
                    id, app_id, dataset_code, dataset_name, enabled,
                    created_by, updated_by, created_at, updated_at, version_no
                ) values (20, 1, 'DATA', 'Data', false, 1, 1, ?, ?, 0)
                """, timestamp(NOW.minusSeconds(100)), timestamp(NOW.minusSeconds(100)));
        jdbcTemplate.update("""
                insert into bi_dataset_version (updated_by_type, updated_by,
                    id, app_id, dataset_id, revision_no, status, content_digest,
                    validation_status, validated_digest, validation_summary_payload, validated_at,
                    created_by, published_by, created_at, updated_at, published_at, version_no,
                    exchange_query_id, exchange_query_version_id, exchange_query_digest,
                    exchange_data_source_id, exchange_data_source_version_id,
                    exchange_data_source_digest, parameter_schema_snapshot, output_schema_snapshot,
                    parameter_binding_payload, data_scope_resource_code, data_scope_enforcement,
                    query_security_scope_contract_digest, max_rows, query_timeout_seconds,
                    cache_ttl_seconds
                ) values ('SYS_USER', 1,
                    200, 1, 20, 1, 'PUBLISHED', ?, 'VALID', ?,
                    '{"issues":[]}'::jsonb, ?,
                    1, 1, ?, ?, ?, 0, 71, 72, ?, 73, 74, ?,
                    '{"properties":{},"type":"object"}'::jsonb,
                    '[{"name":"region","type":"string"},{"name":"amount","type":"decimal"}]'::jsonb,
                    '[]'::jsonb, 'orders', 'SQL_GUARD', ?, 1000, 30, 180)
                """, digest(), digest(), timestamp(NOW.minusSeconds(90)),
                timestamp(NOW.minusSeconds(100)), timestamp(NOW.minusSeconds(80)),
                timestamp(NOW.minusSeconds(80)), digest(), digest(), digest());
        jdbcTemplate.update("""
                update bi_dataset set current_published_version_id = 200, enabled = true
                where id = 20
                """);
        jdbcTemplate.update("""
                insert into bi_dimension (
                    id, app_id, dataset_id, dimension_code, dimension_name, enabled,
                    created_by, updated_by, created_at, updated_at, version_no
                ) values (31, 1, 20, 'REGION', 'Region', false, 1, 1, ?, ?, 0)
                """, timestamp(NOW.minusSeconds(100)), timestamp(NOW.minusSeconds(100)));
        jdbcTemplate.update("""
                insert into bi_dimension_version (updated_by_type, updated_by,
                    id, app_id, dimension_id, revision_no, status, content_digest,
                    validation_status, validated_digest, validation_summary_payload, validated_at,
                    created_by, published_by, created_at, updated_at, published_at, version_no,
                    dataset_id, dataset_version_id, source_column, value_type, semantic_type,
                    time_granularity_payload, analysis_time_zone, temporal_semantics,
                    allowed_filter_ops_payload, format_payload, default_sort
                ) values ('SYS_USER', 1, 301, 1, 31, 1, 'PUBLISHED', ?, 'VALID', ?,
                    '{"issues":[]}'::jsonb, ?,
                    1, 1, ?, ?, ?, 0, 20, 200, 'region', 'STRING', 'CATEGORY', '[]'::jsonb,
                    null, 'ISO_V1', '["EQ","IN","IS_NULL"]'::jsonb,
                    '{"nullLabel":null,"displayFormat":null}'::jsonb, 'ASC')
                """, dimensionDigest, dimensionDigest, timestamp(NOW.minusSeconds(90)),
                timestamp(NOW.minusSeconds(100)), timestamp(NOW.minusSeconds(80)),
                timestamp(NOW.minusSeconds(80)));
        jdbcTemplate.update("""
                update bi_dimension set current_published_version_id = 301, enabled = true
                where id = 31
                """);
        jdbcTemplate.update("""
                insert into bi_metric (
                    id, app_id, dataset_id, metric_code, metric_name, enabled,
                    created_by, updated_by, created_at, updated_at, version_no
                ) values (41, 1, 20, 'TOTAL', 'Total', false, 1, 1, ?, ?, 0)
                """, timestamp(NOW.minusSeconds(100)), timestamp(NOW.minusSeconds(100)));
        jdbcTemplate.update("""
                insert into bi_metric_version (updated_by_type, updated_by,
                    id, app_id, metric_id, revision_no, status, content_digest,
                    validation_status, validated_digest, validation_summary_payload, validated_at,
                    created_by, published_by, created_at, updated_at, published_at, version_no,
                    dataset_id, dataset_version_id, source_column, aggregation, result_type,
                    format_payload, empty_value_policy
                ) values ('SYS_USER', 1, 401, 1, 41, 1, 'PUBLISHED', ?, 'VALID', ?,
                    '{"issues":[]}'::jsonb, ?,
                    1, 1, ?, ?, ?, 0, 20, 200, 'amount', 'SUM', 'DECIMAL',
                    '{"displayFormat":null,"currencyOrUnit":null}'::jsonb, 'ZERO')
                """, metricDigest, metricDigest, timestamp(NOW.minusSeconds(90)),
                timestamp(NOW.minusSeconds(100)), timestamp(NOW.minusSeconds(80)),
                timestamp(NOW.minusSeconds(80)));
        jdbcTemplate.update("""
                update bi_metric set current_published_version_id = 401, enabled = true
                where id = 41
                """);
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(41L, "tenant-41", "ADMIN", "Tenant 41", 1L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 701L, "Designer", "INTERNAL"),
                Set.of(), Set.of(), List.of(), "11111111111111111111111111111111");
    }

    private static SecurityContext otherAppContext() {
        return new SecurityContext(
                new TenantContext(42L, "tenant-42", "ADMIN", "Tenant 42", 2L),
                new AppContext(2L, "other", "Other", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 702L, "Other Designer", "INTERNAL"),
                Set.of(), Set.of(), List.of(), "22222222222222222222222222222222");
    }

    private static String digest() {
        return "a".repeat(64);
    }

    private static Timestamp timestamp(Instant value) {
        return Timestamp.from(value);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("timed out waiting for test latch");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("test interrupted", exception);
        }
    }
}

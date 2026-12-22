package io.saasforge.app.db;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.application.common.BiRepositoryConflictException;
import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.dataset.BiDatasetSchemaContract;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.semantic.BiSemanticApplicationService;
import io.saasforge.bi.application.semantic.BiSemanticValidator;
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
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionStatus;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers(disabledWithoutDocker = true)
class BiSemanticApplicationServiceIntegrationTest {

    private static final Long APP_ID = 1L;
    private static final Instant BASE = Instant.parse("2026-08-11T08:00:00Z");
    private static final String OUTPUT_SCHEMA = "[{\"name\":\"amount\",\"type\":\"decimal\"},"
            + "{\"name\":\"value\",\"type\":\"datetime\"}]";

    @Container
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private BiDatasetRepository datasetRepository;

    @Autowired
    private BiSemanticRepository semanticRepository;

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
    void clean() throws java.sql.SQLException {
        OwnedMetadataFixtureReset.reset(jdbcTemplate, POSTGRES, Family.BI, Family.REPORTING);
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(jdbcTemplate.getDataSource(), APP_ID, 41L);
    }

    @Test
    void realCreateRollsBackStableWhenDimensionOrMetricDraftInsertFails() {
        seedPublishedDataset();
        semanticRepository.insertDimension(BiDimension.create(
                90L, APP_ID, 20L, "EXISTING_DIM", "Existing", null, 701L, BASE));
        semanticRepository.insertDimensionDraft(dimensionDraft(901L, 90L, 1, 200L));
        semanticRepository.insertMetric(BiMetric.create(
                91L, APP_ID, 20L, "EXISTING_METRIC", "Existing", null, 701L, BASE));
        semanticRepository.insertMetricDraft(metricDraft(911L, 91L, 1, 200L));

        BiSemanticApplicationService dimensionService = service(
                ids(92L, 901L), BASE.plusSeconds(100), semanticRepository);
        assertCode(() -> dimensionService.createDimension(
                context(), new BiSemanticApplicationService.CreateDimensionCommand(
                        "ROLLBACK_DIM", "Rollback", null, 20L, "value",
                        DimensionValueType.DATETIME, DimensionSemanticType.TIME,
                        List.of(TimeGranularity.DAY), "Asia/Hong_Kong",
                        TemporalSemantics.ISO_V1, List.of(DimensionFilterOperator.EQ),
                        null, null, null)), "BI_VERSION_CONFLICT");
        assertThat(semanticRepository.findDimension(APP_ID, 92L)).isEmpty();

        BiSemanticApplicationService metricService = service(
                ids(93L, 911L), BASE.plusSeconds(100), semanticRepository);
        assertCode(() -> metricService.createMetric(
                context(), new BiSemanticApplicationService.CreateMetricCommand(
                        "ROLLBACK_METRIC", "Rollback", null, 20L, "amount",
                        MetricAggregation.SUM, DimensionValueType.DECIMAL,
                        null, null, MetricEmptyValuePolicy.ZERO)), "BI_VERSION_CONFLICT");
        assertThat(semanticRepository.findMetric(APP_ID, 93L)).isEmpty();
    }

    @Test
    void latePublishConflictRollsBackStablePointerAndPromotedSemanticVersion() {
        seedPublishedDataset();
        BiDimensionVersion draft = validated(dimensionDraft(101L, 10L, 1, 200L));
        semanticRepository.insertDimension(BiDimension.create(
                10L, APP_ID, 20L, "WHEN", "When", null, 701L, BASE));
        semanticRepository.insertDimensionDraft(draft);
        BiSemanticRepository conflictAfterMutation = spy(semanticRepository);
        doAnswer(invocation -> {
            boolean changed = semanticRepository.publishDimension(
                    invocation.getArgument(0), invocation.getArgument(1),
                    invocation.getArgument(2), invocation.getArgument(3),
                    invocation.getArgument(4));
            assertThat(changed).isTrue();
            throw new BiRepositoryConflictException(
                    "Dimension", 10L, "application late conflict");
        }).when(conflictAfterMutation).publishDimension(
                anyLong(), anyLong(), any(), any(), anyLong());
        BiSemanticApplicationService service = service(
                ids(1001L), BASE.plusSeconds(100), conflictAfterMutation);

        assertCode(() -> service.publishDimension(
                context(), draft.versionId(), draft.versionNo()), "BI_VERSION_CONFLICT");

        assertThat(semanticRepository.findDimension(APP_ID, 10L).orElseThrow()
                .currentPublishedVersionId()).isNull();
        assertThat(semanticRepository.findPinnedDimension(APP_ID, draft.versionId()).orElseThrow()
                .status()).isEqualTo(BiVersionStatus.DRAFT);

        BiMetricVersion metricDraft = validated(metricDraft(111L, 11L, 1, 200L));
        semanticRepository.insertMetric(BiMetric.create(
                11L, APP_ID, 20L, "TOTAL", "Total", null, 701L, BASE));
        semanticRepository.insertMetricDraft(metricDraft);
        BiSemanticRepository metricConflictAfterMutation = spy(semanticRepository);
        doAnswer(invocation -> {
            boolean changed = semanticRepository.publishMetric(
                    invocation.getArgument(0), invocation.getArgument(1),
                    invocation.getArgument(2), invocation.getArgument(3),
                    invocation.getArgument(4));
            assertThat(changed).isTrue();
            throw new BiRepositoryConflictException(
                    "Metric", 11L, "application late conflict");
        }).when(metricConflictAfterMutation).publishMetric(
                anyLong(), anyLong(), any(), any(), anyLong());
        BiSemanticApplicationService metricService = service(
                ids(1002L), BASE.plusSeconds(100), metricConflictAfterMutation);

        assertCode(() -> metricService.publishMetric(
                context(), metricDraft.versionId(), metricDraft.versionNo()),
                "BI_VERSION_CONFLICT");

        assertThat(semanticRepository.findMetric(APP_ID, 11L).orElseThrow()
                .currentPublishedVersionId()).isNull();
        assertThat(semanticRepository.findPinnedMetric(
                APP_ID, metricDraft.versionId()).orElseThrow().status())
                .isEqualTo(BiVersionStatus.DRAFT);
    }

    @Test
    void nonMicrosecondPublishReturnsExactPostgresqlRoundTripsForBothSemanticFamilies() {
        seedPublishedDataset();
        BiDimensionVersion draft = validated(dimensionDraft(101L, 10L, 1, 200L));
        semanticRepository.insertDimension(BiDimension.create(
                10L, APP_ID, 20L, "WHEN", "When", null, 701L, BASE));
        semanticRepository.insertDimensionDraft(draft);
        Instant publishAt = Instant.parse("2026-08-11T08:02:00.123456789Z");
        BiSemanticApplicationService service = service(
                ids(1001L), publishAt, semanticRepository);

        BiDimensionVersion published = service.publishDimension(
                context(), draft.versionId(), draft.versionNo());

        assertThat(published.status()).isEqualTo(BiVersionStatus.PUBLISHED);
        assertThat(published.versionNo()).isEqualTo(draft.versionNo() + 1L);
        assertThat(published.audit().publishedAt())
                .isEqualTo(Instant.parse("2026-08-11T08:02:00.123457Z"));

        BiMetricVersion metricDraft = validated(metricDraft(111L, 11L, 1, 200L));
        semanticRepository.insertMetric(BiMetric.create(
                11L, APP_ID, 20L, "TOTAL", "Total", null, 701L, BASE));
        semanticRepository.insertMetricDraft(metricDraft);

        BiMetricVersion publishedMetric = service.publishMetric(
                context(), metricDraft.versionId(), metricDraft.versionNo());

        assertThat(publishedMetric.status()).isEqualTo(BiVersionStatus.PUBLISHED);
        assertThat(publishedMetric.versionNo()).isEqualTo(metricDraft.versionNo() + 1L);
        assertThat(publishedMetric.audit().publishedAt())
                .isEqualTo(Instant.parse("2026-08-11T08:02:00.123457Z"));
    }

    @Test
    void datasetPointerPublicationSerializesBeforeSemanticPublicationAndRejectsStalePin()
            throws Exception {
        BiDatasetVersion first = seedPublishedDataset();
        BiDatasetVersion secondDraft = validatedDataset(datasetDraft(
                201L, 2, "[{\"name\":\"value\",\"type\":\"datetime\"}]",
                BASE.plusSeconds(10)));
        datasetRepository.insertDraftAggregate(secondDraft);
        BiDimensionVersion semanticDraft = validated(
                dimensionDraft(101L, 10L, 1, first.versionId()));
        semanticRepository.insertDimension(BiDimension.create(
                10L, APP_ID, 20L, "WHEN", "When", null, 701L, BASE));
        semanticRepository.insertDimensionDraft(semanticDraft);
        BiSemanticApplicationService service = service(
                ids(1001L), BASE.plusSeconds(120), semanticRepository);

        CountDownLatch datasetLocked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> publisher = executor.submit(() ->
                    new TransactionTemplate(transactionManager).execute(status -> {
                        BiDataset stable = datasetRepository.lock(APP_ID, 20L).orElseThrow();
                        datasetLocked.countDown();
                        await(release);
                        return datasetRepository.publish(
                                APP_ID, 20L,
                                secondDraft.publish(701L, BASE.plusSeconds(110)),
                                first.versionId(), stable.versionNo());
                    }));
            assertThat(datasetLocked.await(5, TimeUnit.SECONDS)).isTrue();
            Future<String> semanticPublisher = executor.submit(() -> {
                try {
                    service.publishDimension(
                            context(), semanticDraft.versionId(), semanticDraft.versionNo());
                    return "unexpected";
                } catch (BiRuntimeException exception) {
                    return exception.code();
                }
            });
            assertThatThrownBy(() -> semanticPublisher.get(300, TimeUnit.MILLISECONDS))
                    .isInstanceOf(TimeoutException.class);
            release.countDown();

            assertThat(publisher.get(5, TimeUnit.SECONDS)).isTrue();
            assertThat(semanticPublisher.get(5, TimeUnit.SECONDS))
                    .isEqualTo("BI_SEMANTIC_DATASET_CHANGED");
            assertThat(semanticRepository.findPinnedDimension(
                    APP_ID, semanticDraft.versionId()).orElseThrow().status())
                    .isEqualTo(BiVersionStatus.DRAFT);
            assertThat(semanticRepository.findDimension(APP_ID, 10L).orElseThrow()
                    .currentPublishedVersionId()).isNull();
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void datasetPointerPublicationSerializesBeforeMetricPublicationAndRejectsStalePin()
            throws Exception {
        BiDatasetVersion first = seedPublishedDataset();
        BiDatasetVersion secondDraft = validatedDataset(datasetDraft(
                201L, 2, OUTPUT_SCHEMA, BASE.plusSeconds(10)));
        datasetRepository.insertDraftAggregate(secondDraft);
        BiMetricVersion semanticDraft = validated(
                metricDraft(111L, 11L, 1, first.versionId()));
        semanticRepository.insertMetric(BiMetric.create(
                11L, APP_ID, 20L, "TOTAL", "Total", null, 701L, BASE));
        semanticRepository.insertMetricDraft(semanticDraft);
        BiSemanticApplicationService service = service(
                ids(1001L), BASE.plusSeconds(120), semanticRepository);

        CountDownLatch datasetLocked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> publisher = executor.submit(() ->
                    new TransactionTemplate(transactionManager).execute(status -> {
                        BiDataset stable = datasetRepository.lock(APP_ID, 20L).orElseThrow();
                        datasetLocked.countDown();
                        await(release);
                        return datasetRepository.publish(
                                APP_ID, 20L,
                                secondDraft.publish(701L, BASE.plusSeconds(110)),
                                first.versionId(), stable.versionNo());
                    }));
            assertThat(datasetLocked.await(5, TimeUnit.SECONDS)).isTrue();
            Future<String> semanticPublisher = executor.submit(() -> {
                try {
                    service.publishMetric(
                            context(), semanticDraft.versionId(), semanticDraft.versionNo());
                    return "unexpected";
                } catch (BiRuntimeException exception) {
                    return exception.code();
                }
            });
            assertThatThrownBy(() -> semanticPublisher.get(300, TimeUnit.MILLISECONDS))
                    .isInstanceOf(TimeoutException.class);
            release.countDown();

            assertThat(publisher.get(5, TimeUnit.SECONDS)).isTrue();
            assertThat(semanticPublisher.get(5, TimeUnit.SECONDS))
                    .isEqualTo("BI_SEMANTIC_DATASET_CHANGED");
            assertThat(semanticRepository.findPinnedMetric(
                    APP_ID, semanticDraft.versionId()).orElseThrow().status())
                    .isEqualTo(BiVersionStatus.DRAFT);
            assertThat(semanticRepository.findMetric(APP_ID, 11L).orElseThrow()
                    .currentPublishedVersionId()).isNull();
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void dimensionCreateDraftWaitsForCommittedV2AndClonesRevisionThree() throws Exception {
        seedPublishedDataset();
        BiDimensionVersion first = validated(dimensionDraft(101L, 10L, 1, 200L));
        semanticRepository.insertDimension(BiDimension.create(
                10L, APP_ID, 20L, "WHEN", "When", null, 701L, BASE));
        semanticRepository.insertDimensionDraft(first);
        new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                assertThat(semanticRepository.publishDimension(
                        APP_ID, 10L, first.publish(701L, BASE.plusSeconds(30)), null, 0L))
                        .isTrue());
        BiDimensionVersion second = validated(dimensionDraft(102L, 10L, 2, 200L));
        semanticRepository.insertDimensionDraft(second);
        BiSemanticApplicationService service = service(
                ids(103L), BASE.plusSeconds(100), semanticRepository);

        CountDownLatch publishedButUncommitted = new CountDownLatch(1);
        CountDownLatch allowCommit = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> publisher = executor.submit(() ->
                    new TransactionTemplate(transactionManager).execute(status -> {
                        BiDimension stable = semanticRepository.lockDimension(
                                APP_ID, 10L).orElseThrow();
                        boolean changed = semanticRepository.publishDimension(
                                APP_ID, 10L,
                                second.publish(701L, BASE.plusSeconds(60)),
                                first.versionId(), stable.versionNo());
                        publishedButUncommitted.countDown();
                        await(allowCommit);
                        return changed;
                    }));
            assertThat(publishedButUncommitted.await(5, TimeUnit.SECONDS)).isTrue();
            Future<BiDimensionVersion> creator = executor.submit(() ->
                    service.createDimensionDraft(context(), 10L));
            assertThatThrownBy(() -> creator.get(300, TimeUnit.MILLISECONDS))
                    .isInstanceOf(TimeoutException.class);
            allowCommit.countDown();
            assertThat(publisher.get(5, TimeUnit.SECONDS)).isTrue();

            BiDimensionVersion clone = creator.get(5, TimeUnit.SECONDS);
            assertThat(clone.revisionNo()).isEqualTo(3);
            assertThat(clone.datasetVersionId()).isEqualTo(second.datasetVersionId());
            assertThat(semanticRepository.findDimension(APP_ID, 10L).orElseThrow()
                    .currentPublishedVersionId()).isEqualTo(second.versionId());
            assertThat(semanticRepository.findDimensionDraftAggregate(APP_ID, 10L))
                    .contains(clone);
        } finally {
            allowCommit.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void metricCreateDraftWaitsForCommittedV2AndClonesRevisionThree() throws Exception {
        seedPublishedDataset();
        BiMetricVersion first = validated(metricDraft(111L, 11L, 1, 200L));
        semanticRepository.insertMetric(BiMetric.create(
                11L, APP_ID, 20L, "TOTAL", "Total", null, 701L, BASE));
        semanticRepository.insertMetricDraft(first);
        new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                assertThat(semanticRepository.publishMetric(
                        APP_ID, 11L, first.publish(701L, BASE.plusSeconds(30)), null, 0L))
                        .isTrue());
        BiMetricVersion second = validated(metricDraft(112L, 11L, 2, 200L));
        semanticRepository.insertMetricDraft(second);
        BiSemanticApplicationService service = service(
                ids(113L), BASE.plusSeconds(100), semanticRepository);

        CountDownLatch publishedButUncommitted = new CountDownLatch(1);
        CountDownLatch allowCommit = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> publisher = executor.submit(() ->
                    new TransactionTemplate(transactionManager).execute(status -> {
                        BiMetric stable = semanticRepository.lockMetric(
                                APP_ID, 11L).orElseThrow();
                        boolean changed = semanticRepository.publishMetric(
                                APP_ID, 11L,
                                second.publish(701L, BASE.plusSeconds(60)),
                                first.versionId(), stable.versionNo());
                        publishedButUncommitted.countDown();
                        await(allowCommit);
                        return changed;
                    }));
            assertThat(publishedButUncommitted.await(5, TimeUnit.SECONDS)).isTrue();
            Future<BiMetricVersion> creator = executor.submit(() ->
                    service.createMetricDraft(context(), 11L));
            assertThatThrownBy(() -> creator.get(300, TimeUnit.MILLISECONDS))
                    .isInstanceOf(TimeoutException.class);
            allowCommit.countDown();
            assertThat(publisher.get(5, TimeUnit.SECONDS)).isTrue();

            BiMetricVersion clone = creator.get(5, TimeUnit.SECONDS);
            assertThat(clone.revisionNo()).isEqualTo(3);
            assertThat(clone.datasetVersionId()).isEqualTo(second.datasetVersionId());
            assertThat(semanticRepository.findMetric(APP_ID, 11L).orElseThrow()
                    .currentPublishedVersionId()).isEqualTo(second.versionId());
            assertThat(semanticRepository.findMetricDraftAggregate(APP_ID, 11L))
                    .contains(clone);
        } finally {
            allowCommit.countDown();
            executor.shutdownNow();
        }
    }

    private BiSemanticApplicationService service(
            LongSupplier ids,
            Instant now,
            BiSemanticRepository repository
    ) {
        BiDatasetSchemaContract schema = new BiDatasetSchemaContract(objectMapper);
        return new BiSemanticApplicationService(
                repository, datasetRepository,
                new BiSemanticValidator(schema, Clock.fixed(now, ZoneOffset.UTC)),
                Clock.fixed(now, ZoneOffset.UTC), ids,
                new TransactionTemplate(transactionManager));
    }

    private BiDatasetVersion seedPublishedDataset() {
        BiDataset stable = BiDataset.create(
                20L, APP_ID, "DATA", "Data", null, 701L, BASE);
        BiDatasetVersion draft = validatedDataset(datasetDraft(
                200L, 1, OUTPUT_SCHEMA, BASE));
        datasetRepository.insert(stable);
        datasetRepository.insertDraftAggregate(draft);
        new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                assertThat(datasetRepository.publish(
                        APP_ID, 20L, draft.publish(701L, BASE.plusSeconds(30)), null, 0L))
                        .isTrue());
        assertThat(datasetRepository.updateDatasetEnabled(
                APP_ID, 20L, true, 701L, BASE.plusSeconds(40), 1L)).isTrue();
        return datasetRepository.findCurrentPublishedAggregate(APP_ID, 20L).orElseThrow();
    }

    private static BiDatasetVersion datasetDraft(
            long versionId,
            int revision,
            String outputSchema,
            Instant createdAt
    ) {
        BiPublishedQuery query = new BiPublishedQuery(
                21L, "semantic_query", 22L,
                    1, "a".repeat(64), 31L, 32L,
                "b".repeat(64), "{\"properties\":{},\"type\":\"object\"}",
                outputSchema, 1000, 30, "orders",
                BiDataScopeEnforcement.SQL_GUARD, "c".repeat(64));
        return BiDatasetVersion.draft(
                versionId, APP_ID, 20L, revision, query, List.of(), 100, 10, 180,
                701L, createdAt);
    }

    private static BiDatasetVersion validatedDataset(BiDatasetVersion draft) {
        Instant validatedAt = draft.audit().createdAt().plusSeconds(10);
        return draft.withValidation(new BiValidationResult(
                true, draft.contentDigest(), List.of(), validatedAt), 7L, validatedAt);
    }

    private static BiDimensionVersion dimensionDraft(
            long versionId,
            long dimensionId,
            int revision,
            long datasetVersionId
    ) {
        return BiDimensionVersion.draft(
                versionId, APP_ID, dimensionId, revision, 20L, datasetVersionId, "value",
                DimensionValueType.DATETIME, DimensionSemanticType.TIME,
                List.of(TimeGranularity.DAY), "Asia/Hong_Kong", TemporalSemantics.ISO_V1,
                List.of(DimensionFilterOperator.EQ), null, null, null,
                701L, BASE.plusSeconds(revision));
    }

    private static BiMetricVersion metricDraft(
            long versionId,
            long metricId,
            int revision,
            long datasetVersionId
    ) {
        return BiMetricVersion.draft(
                versionId, APP_ID, metricId, revision, 20L, datasetVersionId, "amount",
                MetricAggregation.SUM, DimensionValueType.DECIMAL, null, null,
                MetricEmptyValuePolicy.ZERO, 701L, BASE.plusSeconds(revision));
    }

    private static BiDimensionVersion validated(BiDimensionVersion draft) {
        Instant validatedAt = draft.audit().createdAt().plusSeconds(10);
        return draft.withValidation(new BiValidationResult(
                true, draft.contentDigest(), List.of(), validatedAt), 7L, validatedAt);
    }

    private static BiMetricVersion validated(BiMetricVersion draft) {
        Instant validatedAt = draft.audit().createdAt().plusSeconds(10);
        return draft.withValidation(new BiValidationResult(
                true, draft.contentDigest(), List.of(), validatedAt), 7L, validatedAt);
    }

    private static LongSupplier ids(Long... values) {
        Queue<Long> queue = new ArrayDeque<>(List.of(values));
        return () -> {
            Long value = queue.poll();
            if (value == null) {
                throw new IllegalStateException("test ID supplier exhausted");
            }
            return value;
        };
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(41L, "tenant-41", "ADMIN", "Tenant 41", APP_ID),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 701L, "Designer", "INTERNAL"),
                Set.of(), Set.of(), List.of(), "11111111111111111111111111111111");
    }

    private static void assertCode(Runnable action, String code) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(BiRuntimeException.class,
                        exception -> assertThat(exception.code()).isEqualTo(code));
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

package io.saasforge.app.db;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.dataset.BiDatasetApplicationService;
import io.saasforge.bi.application.dataset.BiDatasetSchemaContract;
import io.saasforge.bi.application.dataset.BiDatasetValidator;
import io.saasforge.bi.application.port.BiDatasetQueryPort;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.domain.dataset.BiDataScopeEnforcement;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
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
import java.util.List;
import java.util.Optional;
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
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers(disabledWithoutDocker = true)
class BiDatasetApplicationServiceIntegrationTest {

    private static final Instant BASE = Instant.parse("2026-08-11T00:00:00Z");
    private static final PostgreSQLContainer POSTGRES_IMAGE =
            new PostgreSQLContainer("postgres:16-alpine");

    @Container
    private static final PostgreSQLContainer POSTGRES = POSTGRES_IMAGE;

    @Autowired
    private BiDatasetRepository repository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void cleanBiTables() throws java.sql.SQLException {
        OwnedMetadataFixtureReset.reset(jdbcTemplate, POSTGRES_IMAGE, Family.BI, Family.REPORTING);
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(jdbcTemplate.getDataSource(), 1L, 41L);
    }

    @Test
    void createRollsBackStableInsertWhenTheRealDraftInsertFails() {
        BiPublishedQuery query = query(22L, "a".repeat(64));
        repository.insert(stable(900L, "EXISTING", null, 0L));
        repository.insertDraftAggregate(draft(702L, 900L, 1, query, BASE));
        BiDatasetQueryPort queryPort = queryPort(query);
        BiDatasetApplicationService service = service(
                repository, queryPort, sequence(701L, 702L), BASE.plusSeconds(30));

        assertThatThrownBy(() -> service.create(
                context(), new BiDatasetApplicationService.CreateDatasetCommand(
                        "ROLLBACK", "Rollback", null, query.queryVersionId(), List.of(),
                        100, 10, 180)))
                .isInstanceOfSatisfying(BiRuntimeException.class,
                        error -> assertThat(error.code()).isEqualTo("BI_VERSION_CONFLICT"));

        assertThat(repository.find(1L, 701L)).isEmpty();
        assertThat(repository.findByCode(1L, "ROLLBACK")).isEmpty();
        assertThat(repository.findPinnedAggregate(1L, 702L)).isPresent();
    }

    @Test
    void publishLateVersionCasFailureRollsBackStablePointerAndReturnsBoundedConflict() {
        BiPublishedQuery query = query(22L, "a".repeat(64));
        repository.insert(stable(800L, "PUBLISH_ROLLBACK", null, 0L));
        BiDatasetVersion draft = validated(draft(801L, 800L, 1, query, BASE));
        repository.insertDraftAggregate(draft);
        BiDatasetRepository lateCas = mock(
                BiDatasetRepository.class, delegatesTo(repository));
        doAnswer(invocation -> {
            jdbcTemplate.update("update bi_dataset_version set version_no = version_no + 1 "
                    + "where app_id = 1 and id = 801");
            return repository.publish(
                    invocation.getArgument(0), invocation.getArgument(1),
                    invocation.getArgument(2), invocation.getArgument(3),
                    invocation.getArgument(4));
        }).when(lateCas).publish(any(), any(), any(), any(), anyLong());
        BiDatasetApplicationService service = service(
                lateCas, queryPort(query), sequence(999L), BASE.plusSeconds(30));

        assertThatThrownBy(() -> service.publish(context(), 801L, draft.versionNo()))
                .isInstanceOfSatisfying(BiRuntimeException.class,
                        error -> assertThat(error.code()).isEqualTo("BI_VERSION_CONFLICT"));

        assertThat(repository.find(1L, 800L).orElseThrow())
                .extracting(BiDataset::currentPublishedVersionId, BiDataset::versionNo)
                .containsExactly(null, 0L);
        assertThat(repository.findPinnedAggregate(1L, 801L).orElseThrow())
                .extracting(BiDatasetVersion::status, BiDatasetVersion::versionNo)
                .containsExactly(BiVersionStatus.DRAFT, draft.versionNo());
    }

    @Test
    void publishAcceptsPostgresMicrosecondRoundUp() {
        assertStoredPublishTime(
                Instant.parse("2026-08-11T00:00:30.123456789Z"),
                Instant.parse("2026-08-11T00:00:30.123457Z"));
    }

    @Test
    void publishPreservesAnExactPostgresMicrosecond() {
        assertStoredPublishTime(
                Instant.parse("2026-08-11T00:00:30.123456Z"),
                Instant.parse("2026-08-11T00:00:30.123456Z"));
    }

    @Test
    void publishHandlesPostgresMicrosecondSecondCarry() {
        assertStoredPublishTime(
                Instant.parse("2026-08-11T00:00:30.999999500Z"),
                Instant.parse("2026-08-11T00:00:31Z"));
    }

    @Test
    void publishMatchesPostgresMicrosecondRoundingBeforeTheEpoch() {
        assertStoredPublishTime(
                Instant.parse("1969-12-31T23:59:59.999999500Z"),
                Instant.parse("1970-01-01T00:00:00Z"));
    }

    @Test
    void createDraftWaitsForConcurrentPublishAndClonesTheFinalCurrentVersion() throws Exception {
        BiPublishedQuery firstQuery = query(22L, "a".repeat(64));
        BiPublishedQuery secondQuery = query(23L, "d".repeat(64));
        repository.insert(stable(810L, "SERIALIZED", null, 0L));
        BiDatasetVersion firstDraft = validated(
                draft(811L, 810L, 1, firstQuery, BASE));
        repository.insertDraftAggregate(firstDraft);
        Boolean firstPublished = new TransactionTemplate(transactionManager).execute(status ->
                repository.publish(1L, 810L,
                        firstDraft.publish(701L, BASE.plusSeconds(10)), null, 0L));
        assertThat(firstPublished).isTrue();
        BiDatasetVersion secondDraft = validated(
                draft(812L, 810L, 2, secondQuery, BASE.plusSeconds(20)));
        repository.insertDraftAggregate(secondDraft);

        CountDownLatch pointerSwapped = new CountDownLatch(1);
        CountDownLatch allowPublishCommit = new CountDownLatch(1);
        BiDatasetRepository blockingPublish = mock(
                BiDatasetRepository.class, delegatesTo(repository));
        doAnswer(invocation -> {
            boolean result = repository.publish(
                    invocation.getArgument(0), invocation.getArgument(1),
                    invocation.getArgument(2), invocation.getArgument(3),
                    invocation.getArgument(4));
            pointerSwapped.countDown();
            await(allowPublishCommit);
            return result;
        }).when(blockingPublish).publish(any(), any(), any(), any(), anyLong());

        BiDatasetApplicationService publisher = service(
                blockingPublish, queryPort(secondQuery), sequence(990L),
                BASE.plusSeconds(30));
        BiDatasetApplicationService drafter = service(
                repository, queryPort(secondQuery), sequence(813L),
                BASE.plusSeconds(30));

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<BiDatasetVersion> publish = executor.submit(() ->
                    publisher.publish(context(), 812L, secondDraft.versionNo()));
            assertThat(pointerSwapped.await(5, TimeUnit.SECONDS)).isTrue();
            Future<BiDatasetVersion> clone = executor.submit(() ->
                    drafter.createDraft(context(), 810L));
            assertThatThrownBy(() -> clone.get(250, TimeUnit.MILLISECONDS))
                    .isInstanceOf(TimeoutException.class);

            allowPublishCommit.countDown();
            assertThat(publish.get(5, TimeUnit.SECONDS).status())
                    .isEqualTo(BiVersionStatus.PUBLISHED);
            BiDatasetVersion created = clone.get(5, TimeUnit.SECONDS);

            assertThat(created.exchangeQueryVersionId())
                    .isEqualTo(secondQuery.queryVersionId());
            assertThat(created.exchangeQueryDigest())
                    .isEqualTo(secondQuery.queryVersionDigest());
            assertThat(created.revisionNo()).isEqualTo(3);
            assertThat(repository.find(1L, 810L).orElseThrow()
                    .currentPublishedVersionId()).isEqualTo(812L);
            assertThat(repository.findDraftAggregate(1L, 810L)).contains(created);
        } finally {
            allowPublishCommit.countDown();
        }
    }

    private BiDatasetApplicationService service(
            BiDatasetRepository target,
            BiDatasetQueryPort queryPort,
            java.util.function.LongSupplier ids,
            Instant now
    ) {
        BiDatasetSchemaContract schema = new BiDatasetSchemaContract(new tools.jackson.databind.json.JsonMapper());
        return new BiDatasetApplicationService(
                target, queryPort, new BiDatasetValidator(
                        schema, Clock.fixed(now, ZoneOffset.UTC)), schema,
                Clock.fixed(now, ZoneOffset.UTC), ids,
                new TransactionTemplate(transactionManager));
    }

    private void assertStoredPublishTime(Instant publishTime, Instant expectedStoredTime) {
        BiPublishedQuery query = query(22L, "a".repeat(64));
        Instant createdAt = publishTime.minusSeconds(2);
        repository.insert(stableAt(820L, "ROUNDED_AUDIT", null, 0L, createdAt));
        BiDatasetVersion draft = validated(
                draft(821L, 820L, 1, query, createdAt));
        repository.insertDraftAggregate(draft);
        BiDatasetApplicationService service = service(
                repository, queryPort(query), sequence(999L), publishTime);

        BiDatasetVersion published = service.publish(
                context(), draft.versionId(), draft.versionNo());

        assertThat(published.audit().publishedAt()).isEqualTo(expectedStoredTime);
        assertThat(published.audit().updatedAt()).isEqualTo(expectedStoredTime);
        assertThat(repository.findPinnedAggregate(1L, draft.versionId()).orElseThrow().audit())
                .isEqualTo(published.audit());
    }

    private static BiDatasetQueryPort queryPort(BiPublishedQuery query) {
        BiDatasetQueryPort port = mock(BiDatasetQueryPort.class);
        when(port.listCatalog(context())).thenReturn(List.of(query));
        return port;
    }

    private static BiDataset stable(
            long id, String code, Long currentPublishedVersionId, long versionNo
    ) {
        return stableAt(id, code, currentPublishedVersionId, versionNo, BASE);
    }

    private static BiDataset stableAt(
            long id,
            String code,
            Long currentPublishedVersionId,
            long versionNo,
            Instant createdAt
    ) {
        return new BiDataset(
                id, 1L, code, code, null, currentPublishedVersionId, false,
                701L, 701L, createdAt, createdAt, versionNo);
    }

    private static BiDatasetVersion draft(
            long id, long datasetId, int revision, BiPublishedQuery query, Instant createdAt
    ) {
        return BiDatasetVersion.draft(
                id, 1L, datasetId, revision, query, List.of(),
                100, 10, 180, 701L, createdAt);
    }

    private static BiDatasetVersion validated(BiDatasetVersion draft) {
        Instant validatedAt = draft.audit().updatedAt().plusSeconds(1);
        return draft.withValidation(new BiValidationResult(
                true, draft.contentDigest(), List.of(), validatedAt), 7L, validatedAt);
    }

    private static BiPublishedQuery query(long versionId, String queryDigest) {
        return new BiPublishedQuery(
                21L, "reporting_query_" + versionId, versionId,
                1, queryDigest,
                31L, 32L, "b".repeat(64),
                "{\"type\":\"object\"}",
                "[{\"name\":\"value\",\"sensitive\":false,\"type\":\"integer\"}]",
                1_000, 30, "order:order", BiDataScopeEnforcement.SQL_GUARD,
                "c".repeat(64));
    }

    private static java.util.function.LongSupplier sequence(long... values) {
        AtomicLong index = new AtomicLong();
        return () -> values[Math.toIntExact(index.getAndIncrement())];
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(41L, "tenant-41", "ADMIN", "Tenant 41", 1L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 701L, "Designer", "INTERNAL"),
                Set.of(), Set.of(), List.of(), "11111111111111111111111111111111");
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
}

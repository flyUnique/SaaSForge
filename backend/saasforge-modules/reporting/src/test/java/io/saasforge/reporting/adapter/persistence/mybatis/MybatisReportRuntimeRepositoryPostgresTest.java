package io.saasforge.reporting.adapter.persistence.mybatis;

import io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportExecutionMapper;
import io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportResultSnapshotMapper;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.port.ReportExecutionRepository;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.reporting.domain.execution.ReportExecutionStatus;
import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class MybatisReportRuntimeRepositoryPostgresTest {

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    private static PooledDataSource dataSource;
    private static SqlSessionFactory sqlSessionFactory;

    private ReportExecutionRepository executions;
    private ReportResultSnapshotRepository snapshots;
    private ReportOperationsQueryMapper operations;
    private TransactionTemplate transaction;

    @BeforeAll
    static void createSchema() throws Exception {
        try (Connection connection = java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement statement = connection.createStatement()) {
            statement.execute("""
                    create table report_execution (
                        id bigint primary key, source_app_id bigint not null, tenant_id bigint not null,
                        report_definition_id bigint not null, report_version_id bigint not null, requested_by bigint not null,
                        execution_principal_id bigint not null, async_job_id bigint not null, idempotency_key varchar(128) not null,
                        trigger_type varchar(32) not null, parameter_json jsonb not null, parameter_digest varchar(64) not null,
                        data_scope_digest varchar(64) not null, security_context_digest varchar(64) not null,
                        compiled_plan_digest varchar(64) not null, status varchar(32) not null, started_at timestamptz,
                        finished_at timestamptz, error_code varchar(64), error_message varchar(500), created_at timestamptz not null,
                        updated_at timestamptz not null, version_no bigint not null, route_binding_id bigint not null,
                        unique (tenant_id, report_version_id, idempotency_key))
                    """);
            statement.execute("""
                    create table report_result_snapshot (
                        id bigint primary key, source_app_id bigint not null, tenant_id bigint not null, execution_id bigint not null,
                        report_definition_id bigint not null, report_version_id bigint not null, compiled_plan_digest varchar(64) not null,
                        data_scope_digest varchar(64) not null, security_context_digest varchar(64) not null, manifest_json jsonb not null,
                        result_payload_json jsonb, payload_digest varchar(64) not null, payload_storage_type varchar(32) not null,
                        created_at timestamptz not null, unique (execution_id))
                    """);
            statement.execute("""
                    create table report_export (
                        id bigint primary key, source_app_id bigint not null, tenant_id bigint not null,
                        status varchar(32) not null, created_at timestamptz not null, snapshot_id bigint)
                    """);
        }
        try (var connection = java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             var statement = connection.createStatement()) {
            statement.execute("create table report_runtime_reference(source_app_id bigint, tenant_id bigint, execution_id bigint)");
        }
        dataSource = new PooledDataSource("org.postgresql.Driver", POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Configuration configuration = new Configuration();
        configuration.setEnvironment(new Environment("test", new SpringManagedTransactionFactory(), dataSource));
        configuration.addMapper(ReportExecutionMapper.class);
        configuration.addMapper(ReportResultSnapshotMapper.class);
        configuration.addMapper(ReportOperationsQueryMapper.class);
        sqlSessionFactory = new SqlSessionFactoryBuilder().build(configuration);
    }

    @BeforeEach
    void openRepositories() throws Exception {
        try (Connection connection = java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement statement = connection.createStatement()) {
            statement.execute("truncate table report_runtime_reference, report_export, report_result_snapshot, report_execution");
        }
        SqlSessionTemplate session = new SqlSessionTemplate(sqlSessionFactory);
        ReportRuntimePersistenceMapper mapper = new ReportRuntimePersistenceMapper(new ReportCanonicalJson());
        executions = new MybatisReportExecutionRepository(session.getMapper(ReportExecutionMapper.class), mapper);
        snapshots = new MybatisReportResultSnapshotRepository(session.getMapper(ReportResultSnapshotMapper.class), mapper);
        operations = session.getMapper(ReportOperationsQueryMapper.class);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
    }

    @Test
    void executionLookupRequiresBothTenantAndSourceApp() {
        executions.insert(queuedExecution(300L, 1L, 10L, "key-300"));

        assertThat(executions.findById(1L, 10L, 300L)).isPresent();
        assertThat(executions.findById(2L, 10L, 300L)).isEmpty();
        assertThat(executions.findById(1L, 11L, 300L)).isEmpty();
        java.util.Optional<ReportExecution> wrongApp = transaction.execute(
                ignored -> executions.findByIdForUpdate(2L, 10L, 300L));
        java.util.Optional<ReportExecution> wrongTenant = transaction.execute(
                ignored -> executions.findByIdForUpdate(1L, 11L, 300L));
        assertThat(wrongApp).isEmpty();
        assertThat(wrongTenant).isEmpty();
        assertThat(java.util.Arrays.stream(ReportExecutionRepository.class.getDeclaredMethods())
                .filter(method -> method.getName().equals("findByIdForUpdate")))
                .allMatch(method -> method.getParameterCount() == 3);
    }

    @Test
    void idempotencyIsScopedByTenantAndVersion() {
        executions.insert(queuedExecution(300L, 1L, 10L, "same-key"));
        executions.insert(queuedExecution(301L, 1L, 11L, "same-key"));

        assertThat(executions.findByIdempotency(1L, 10L, 200L, "same-key").map(ReportExecution::id)).contains(300L);
        assertThat(executions.findByIdempotency(1L, 11L, 200L, "same-key").map(ReportExecution::id)).contains(301L);
        assertThat(executions.findByIdempotency(1L, 10L, 201L, "same-key")).isEmpty();
    }

    @Test
    void submissionLockRequiresAnActiveTransactionAndUsesTheScopedKey() {
        assertThatThrownBy(() -> executions.lockTenantSubmission(1L, 10L)).isInstanceOf(IllegalStateException.class);

        transaction.executeWithoutResult(ignored -> executions.lockTenantSubmission(1L, 10L));
    }

    @Test
    void countsOnlyQueuedAndRunningExecutionsInsideAppAndTenant() {
        executions.insert(queuedExecution(300L, 1L, 10L, "key-300"));
        executions.insert(runningExecution(301L, 1L, 10L, "key-301"));
        executions.insert(succeededExecution(302L, 1L, 10L, "key-302"));
        executions.insert(queuedExecution(303L, 2L, 10L, "key-303"));

        assertThat(executions.countActive(1L, 10L)).isEqualTo(2);
    }

    @Test
    void transitionUsesPersistedStatusAndVersionForOptimisticLocking() {
        executions.insert(queuedExecution(300L, 1L, 10L, "key-300"));
        ReportExecution queued = executions.findById(1L, 10L, 300L).orElseThrow();
        ReportExecution running = queued.start(700L, instant().plusSeconds(1));

        executions.transition(queued, running);
        incrementPersistedVersion(300L);

        assertThatThrownBy(() -> executions.transition(running, running.succeed(instant().plusSeconds(2))))
                .isInstanceOf(ReportingRuntimeException.class).extracting("errorCode")
                .isEqualTo(ReportingErrorCode.OPTIMISTIC_LOCK);
        assertThat(executions.findById(1L, 10L, 300L).orElseThrow().status()).isEqualTo(ReportExecutionStatus.RUNNING);
    }

    @Test
    void transitionRejectsAnInvalidPersistedStatePredicate() {
        executions.insert(queuedExecution(300L, 1L, 10L, "key-300"));
        ReportExecution running = runningExecution(300L, 1L, 10L, "key-300");

        assertThatThrownBy(() -> executions.transition(running, running.succeed(instant().plusSeconds(2))))
                .isInstanceOf(ReportingRuntimeException.class).extracting("errorCode")
                .isEqualTo(ReportingErrorCode.STATE_CONFLICT);
    }

    @Test
    void snapshotAndSuccessBecomeVisibleInOneTransaction() {
        executions.insert(queuedExecution(300L, 1L, 10L, "key-300"));
        ReportExecution queued = executions.findById(1L, 10L, 300L).orElseThrow();
        ReportExecution running = queued.start(700L, instant().plusSeconds(1));
        executions.transition(queued, running);
        ReportExecution persistedRunning = executions.findById(1L, 10L, 300L).orElseThrow();
        ReportExecution succeeded = persistedRunning.succeed(instant().plusSeconds(2)).attachSnapshot(400L);

        transaction.executeWithoutResult(ignored -> {
            snapshots.insert(inlineSnapshot(persistedRunning.succeed(instant().plusSeconds(2)), 400L));
            executions.transition(persistedRunning, succeeded);
        });

        assertThat(executions.findById(1L, 10L, 300L).orElseThrow().status()).isEqualTo(ReportExecutionStatus.SUCCEEDED);
        assertThat(snapshots.findByExecution(1L, 10L, 300L)).isPresent();
    }

    @Test
    void snapshotInsertIsImmutableAndPayloadMetadataRoundTrips() {
        ReportExecution succeeded = succeededExecution(300L, 1L, 10L, "key-300");
        executions.insert(succeeded);
        var snapshot = inlineSnapshot(succeeded, 400L);

        snapshots.insert(snapshot);

        var restoredSnapshot = snapshots.findById(1L, 10L, 400L).orElseThrow();
        assertThat(restoredSnapshot.manifest()).isEqualTo(snapshot.manifest());
        assertThat(restoredSnapshot.payloadDigest()).isEqualTo(snapshot.payloadDigest());
        assertThatThrownBy(() -> snapshots.insert(snapshot)).isInstanceOf(ReportingRuntimeException.class);
        assertThat(java.util.Arrays.stream(ReportResultSnapshotRepository.class.getMethods()).map(java.lang.reflect.Method::getName).toList())
                .doesNotContain("update");
    }

    @Test
    void operationsQueriesReadSnapshotBytesFromManifestJson() {
        ReportExecution succeeded = succeededExecution(300L, 1L, 10L, "key-300");
        executions.insert(succeeded);
        var snapshot = inlineSnapshot(succeeded, 400L);
        snapshots.insert(snapshot);

        assertThat(operations.storageSummary(1L, 10L))
                .singleElement()
                .satisfies(storage -> {
                    assertThat(storage.storageType()).isEqualTo("INLINE");
                    assertThat(storage.snapshotCount()).isEqualTo(1);
                    assertThat(storage.payloadBytes()).isEqualTo(snapshot.encodedPayloadBytes());
                    assertThat(storage.maxPayloadBytes()).isEqualTo(snapshot.encodedPayloadBytes());
                });
        assertThat(operations.trends(1L, 10L, instant().minusSeconds(1)))
                .singleElement()
                .satisfies(bucket -> {
                    assertThat(bucket.snapshots()).isEqualTo(1);
                    assertThat(bucket.snapshotBytes()).isEqualTo(snapshot.encodedPayloadBytes());
                });
    }

    @Test
    void retentionUsesFinishedAtThenIdKeysetsAndRechecksScopeOnDelete() {
        Instant first = instant().minusSeconds(5);
        executions.insert(succeededExecution(300L, 1L, 10L, "key-300", first));
        executions.insert(succeededExecution(301L, 1L, 10L, "key-301", first));
        executions.insert(succeededExecution(302L, 1L, 10L, "key-302", first.plusSeconds(1)));

        List<ReportExecution> firstPage = executions.findRetentionCandidates(1L, 10L, instant(), null, null, 2);
        List<ReportExecution> secondPage = executions.findRetentionCandidates(1L, 10L, instant(), firstPage.get(1).finishedAt(),
                firstPage.get(1).id(), 2);

        assertThat(firstPage).extracting(ReportExecution::id).containsExactly(300L, 301L);
        assertThat(secondPage).extracting(ReportExecution::id).containsExactly(302L);
        assertThat(executions.deleteTerminalWithoutSnapshot(2L, 10L, List.of(300L), instant())).isZero();
        assertThat(executions.deleteTerminalWithoutSnapshot(1L, 10L, List.of(300L), instant())).isEqualTo(1);
    }

    @Test
    void businessReferencesAndExportsProtectSnapshotsAtCandidateAndDeleteStages() {
        var execution = succeededExecution(300L, 1L, 10L, "retained", instant().minusSeconds(60));
        executions.insert(execution); snapshots.insert(inlineSnapshot(execution, 400L));
        var jdbc = new org.springframework.jdbc.core.JdbcTemplate(dataSource);
        jdbc.update("insert into report_runtime_reference values (1,10,300)");
        assertThat(executions.findRetentionCandidates(1L, 10L, instant().plusSeconds(60), null, null, 10)).isEmpty();
        assertThat(snapshots.deleteInlineByExecutionIds(1L, 10L, List.of(300L), instant().plusSeconds(60))).isZero();
        jdbc.update("delete from report_runtime_reference");
        jdbc.update("insert into report_export(id,source_app_id,tenant_id,status,created_at,snapshot_id) values(501,1,10,'RUNNING',now(),400)");
        assertThat(executions.findRetentionCandidates(1L, 10L, instant().plusSeconds(60), null, null, 10)).isEmpty();
        assertThat(snapshots.deleteByIds(1L, 10L, List.of(400L), instant().plusSeconds(60))).isZero();
        assertThat(snapshots.findById(1L, 10L, 400L)).isPresent();
    }

    @Test
    void retentionCandidateSelectionFiltersRuntimeScopeStorageStatusCutoffAndPagesInOrder() {
        Instant cutoff = instant();
        Instant first = cutoff.minusSeconds(60);
        executions.insert(succeededExecution(300L, 1L, 10L, "eligible-succeeded", first));
        executions.insert(failedExecution(301L, 1L, 10L, "eligible-failed", first));
        executions.insert(cancelledExecution(302L, 1L, 10L, "eligible-cancelled", first.plusSeconds(1)));
        executions.insert(queuedExecution(303L, 1L, 10L, "excluded-queued", first.minusSeconds(20)));
        executions.insert(runningExecution(304L, 1L, 10L, "excluded-running", first.minusSeconds(19)));
        executions.insert(succeededExecution(305L, 2L, 10L, "excluded-app", first.minusSeconds(18)));
        executions.insert(succeededExecution(306L, 1L, 11L, "excluded-tenant", first.minusSeconds(17)));
        ReportExecution fileBacked = succeededExecution(307L, 1L, 10L, "eligible-file-backed", first.minusSeconds(16));
        executions.insert(fileBacked);
        insertFileBackedSnapshot(fileBacked, 407L, first.minusSeconds(15));
        executions.insert(succeededExecution(308L, 1L, 10L, "excluded-future", cutoff.plusSeconds(1)));

        List<ReportExecution> firstPage = executions.findRetentionCandidates(1L, 10L, cutoff, null, null, 2);
        List<ReportExecution> secondPage = executions.findRetentionCandidates(
                1L, 10L, cutoff, firstPage.getLast().finishedAt(), firstPage.getLast().id(), 2);

        assertThat(firstPage).extracting(ReportExecution::id).containsExactly(307L, 300L);
        assertThat(secondPage).extracting(ReportExecution::id).containsExactly(301L, 302L);
    }

    @Test
    void completionInstantControlsCandidateSelectionAndDeletionAtTheExactBoundary() {
        var first = queuedExecution(300L, 1L, 10L, "exact-completion", instant().minusSeconds(60))
                .start(700L, instant().minusSeconds(10)).succeed(instant());
        var second = queuedExecution(301L, 1L, 10L, "recent-completion", instant().minusSeconds(60))
                .start(700L, instant().minusSeconds(10)).succeed(instant().plusSeconds(1));
        executions.insert(first);
        executions.insert(second);
        assertThat(executions.findRetentionCandidates(1L, 10L, instant(), null, null, 10))
                .extracting(ReportExecution::id).containsExactly(300L);
        assertThat(executions.deleteTerminalWithoutSnapshot(1L, 10L, List.of(300L, 301L), instant())).isOne();
        assertThat(executions.findById(1L, 10L, 301L)).isPresent();
    }

    @Test
    void fileBackedCleanupUsesOwnerPortAndDeletesTheScopedSnapshotAndExecutionInOneTransaction() {
        var expired = succeededExecution(300L, 1L, 10L, "file-backed-retention", instant().minusSeconds(60));
        executions.insert(expired);
        insertFileBackedSnapshot(expired, 400L, instant().minusSeconds(30));
        var files = org.mockito.Mockito.mock(io.saasforge.reporting.application.port.ReportFilePort.class);
        var contributor = new io.saasforge.reporting.adapter.retention.ReportRuntimeRetentionContributor(
                executions, snapshots, () -> files, transaction);
        var context = new io.saasforge.retention.core.RetentionCleanupContext(10L, 1L, 900L,
                instant().plusSeconds(1), instant(), false, io.saasforge.retention.core.RetentionResourceScope.APP);
        assertThat(contributor.apply(context, io.saasforge.retention.core.RetentionAction.DELETE, List.of(300L)).deletedCount()).isOne();
        org.mockito.Mockito.verify(files).deleteSnapshotPayload(
                new io.saasforge.reporting.application.port.ReportFilePort.DeleteRequest(1L, 10L, 400L, 900L));
        assertThat(snapshots.findById(1L, 10L, 400L)).isEmpty();
        assertThat(executions.findById(1L, 10L, 300L)).isEmpty();
    }

    @Test
    void retainedAndOtherScopeSnapshotsNeverReachTheFileOwner() {
        var expired = succeededExecution(300L, 1L, 10L, "protected-file-backed", instant().minusSeconds(60));
        executions.insert(expired);
        insertFileBackedSnapshot(expired, 400L, instant().minusSeconds(30));
        var jdbc = new org.springframework.jdbc.core.JdbcTemplate(dataSource);
        jdbc.update("insert into report_runtime_reference values (1,10,300)");
        var files = org.mockito.Mockito.mock(io.saasforge.reporting.application.port.ReportFilePort.class);
        var contributor = new io.saasforge.reporting.adapter.retention.ReportRuntimeRetentionContributor(
                executions, snapshots, () -> files, transaction);
        for (long app : List.of(1L, 2L)) {
            for (long tenant : List.of(10L, 11L)) {
                var context = new io.saasforge.retention.core.RetentionCleanupContext(tenant, app, 900L,
                        instant().plusSeconds(1), instant(), false, io.saasforge.retention.core.RetentionResourceScope.APP);
                assertThat(contributor.apply(context, io.saasforge.retention.core.RetentionAction.DELETE, List.of(300L)).deletedCount()).isZero();
            }
        }
        org.mockito.Mockito.verifyNoInteractions(files);
        assertThat(snapshots.findById(1L, 10L, 400L)).isPresent();
        jdbc.update("delete from report_runtime_reference");
        jdbc.update("insert into report_export(id,source_app_id,tenant_id,status,created_at,snapshot_id) values(501,1,10,'RUNNING',now(),400)");
        var context = new io.saasforge.retention.core.RetentionCleanupContext(10L, 1L, 900L,
                instant().plusSeconds(1), instant(), false, io.saasforge.retention.core.RetentionResourceScope.APP);
        assertThat(contributor.apply(context, io.saasforge.retention.core.RetentionAction.DELETE, List.of(300L)).deletedCount()).isZero();
        org.mockito.Mockito.verifyNoInteractions(files);
    }

    @Test
    void retentionDeleteDoesNotRemoveSnapshotCreatedAfterCutoff() {
        Instant cutoff = instant();
        ReportExecution execution = succeededExecution(300L, 1L, 10L, "key-300", cutoff.minusSeconds(10));
        executions.insert(execution);
        snapshots.insert(inlineSnapshot(execution, 400L));

        assertThat(snapshots.findRetentionCandidates(1L, 10L, cutoff, null, null, 10)).isEmpty();
        assertThat(snapshots.deleteByIds(1L, 10L, List.of(400L), cutoff)).isZero();
        assertThat(snapshots.findById(1L, 10L, 400L)).isPresent();
    }

    @Test
    void transactionRollsBackWhenSnapshotInsertionOrSuccessTransitionFails() {
        executions.insert(queuedExecution(300L, 1L, 10L, "key-300"));
        ReportExecution queued = executions.findById(1L, 10L, 300L).orElseThrow();
        ReportExecution running = queued.start(700L, instant().plusSeconds(1));
        executions.transition(queued, running);

        assertThatThrownBy(() -> transaction.executeWithoutResult(ignored -> {
            snapshots.insert(inlineSnapshot(running.succeed(instant().plusSeconds(2)), 400L));
            throw new IllegalStateException("rollback");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(snapshots.findByExecution(1L, 10L, 300L)).isEmpty();

        assertThatThrownBy(() -> transaction.executeWithoutResult(ignored -> {
            snapshots.insert(inlineSnapshot(running.succeed(instant().plusSeconds(2)), 400L));
            executions.transition(queued, running);
        })).isInstanceOf(ReportingRuntimeException.class);
        assertThat(snapshots.findByExecution(1L, 10L, 300L)).isEmpty();
    }

    private static ReportExecution queuedExecution(Long id, Long sourceAppId, Long tenantId, String idempotencyKey) {
        return ReportRuntimePersistenceMapperTest.queuedExecution(id, sourceAppId, tenantId, idempotencyKey);
    }

    private static ReportExecution queuedExecution(Long id, Long sourceAppId, Long tenantId, String idempotencyKey,
                                                    Instant submittedAt) {
        return ReportExecution.queue(id, sourceAppId, tenantId, 100L, 200L, 98L, 99L, 700L, idempotencyKey,
                io.saasforge.reporting.domain.execution.ReportTriggerType.MANUAL,
                new io.saasforge.reporting.domain.execution.ReportParameterEnvelope(java.util.Map.of()),
                ReportRuntimePersistenceMapperTest.digest('a'), ReportRuntimePersistenceMapperTest.digest('b'),
                ReportRuntimePersistenceMapperTest.digest('c'), ReportRuntimePersistenceMapperTest.digest('d'), submittedAt, 900L);
    }

    private static ReportExecution runningExecution(Long id, Long sourceAppId, Long tenantId, String idempotencyKey) {
        return queuedExecution(id, sourceAppId, tenantId, idempotencyKey).start(700L, instant().plusSeconds(1));
    }

    private static ReportExecution runningExecution(Long id, Long sourceAppId, Long tenantId, String idempotencyKey,
                                                     Instant submittedAt) {
        return queuedExecution(id, sourceAppId, tenantId, idempotencyKey, submittedAt)
                .start(700L, submittedAt.plusSeconds(1));
    }

    private static ReportExecution succeededExecution(Long id, Long sourceAppId, Long tenantId, String idempotencyKey) {
        return succeededExecution(id, sourceAppId, tenantId, idempotencyKey, instant());
    }

    private static ReportExecution succeededExecution(Long id, Long sourceAppId, Long tenantId, String idempotencyKey, Instant submittedAt) {
        return ReportExecution.queue(id, sourceAppId, tenantId, 100L, 200L, 98L, 99L, 700L, idempotencyKey,
                io.saasforge.reporting.domain.execution.ReportTriggerType.MANUAL,
                new io.saasforge.reporting.domain.execution.ReportParameterEnvelope(java.util.Map.of()),
                ReportRuntimePersistenceMapperTest.digest('a'), ReportRuntimePersistenceMapperTest.digest('b'),
                ReportRuntimePersistenceMapperTest.digest('c'), ReportRuntimePersistenceMapperTest.digest('d'), submittedAt, 900L)
                .start(700L, submittedAt.plusSeconds(1)).succeed(submittedAt.plusSeconds(2));
    }

    private static ReportExecution failedExecution(Long id, Long sourceAppId, Long tenantId, String idempotencyKey,
                                                   Instant submittedAt) {
        return queuedExecution(id, sourceAppId, tenantId, idempotencyKey, submittedAt)
                .start(700L, submittedAt.plusSeconds(1))
                .fail(ReportRuntimePersistenceMapperTest.digest('z'), "failed", submittedAt.plusSeconds(2));
    }

    private static ReportExecution cancelledExecution(Long id, Long sourceAppId, Long tenantId, String idempotencyKey,
                                                      Instant submittedAt) {
        return queuedExecution(id, sourceAppId, tenantId, idempotencyKey, submittedAt)
                .cancel(submittedAt.plusSeconds(1));
    }

    private static io.saasforge.reporting.domain.execution.ReportResultSnapshot inlineSnapshot(ReportExecution execution, Long id) {
        return ReportRuntimePersistenceMapperTest.inlineSnapshot(execution, id);
    }

    private void insertFileBackedSnapshot(ReportExecution execution, Long snapshotId, Instant createdAt) {
        var base = inlineSnapshot(execution, snapshotId);
        var previous = base.manifest();
        var external = new io.saasforge.reporting.domain.execution.ReportSnapshotExternalPayload(
                "table", io.saasforge.reporting.domain.execution.ReportSnapshotExternalPayloadKind.SLOT,
                "snapshot-file-" + snapshotId, "application/json+gzip", 1L, 32,
                ReportRuntimePersistenceMapperTest.digest('f'), 0L);
        var manifest = new io.saasforge.reporting.domain.execution.ReportSnapshotManifest(
                previous.schemaVersion(), previous.executionId(), previous.reportDefinitionId(), previous.reportVersionId(),
                previous.sourceAppId(), previous.tenantId(), previous.definitionContentDigest(), previous.compiledPlanDigest(),
                previous.parameterDigest(), previous.dataScopeDigest(), previous.securityDigest(), previous.compilerVersion(),
                previous.executedAt(), previous.zoneId(), previous.locale(), previous.datasetExecutionStamps(),
                previous.slotSchemas(), previous.repeatRegionRowCounts(), List.of(external), previous.manifestPayload(),
                previous.encodedPayloadBytes());
        snapshots.insert(io.saasforge.reporting.domain.execution.ReportResultSnapshot.fileBacked(
                snapshotId, execution, manifest, base.payloadDigest(), createdAt));
    }

    private static Instant instant() {
        return ReportRuntimePersistenceMapperTest.instant();
    }

    private static void incrementPersistedVersion(Long id) {
        try (Connection connection = java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             var statement = connection.prepareStatement("update report_execution set version_no = version_no + 1 where id = ?")) {
            statement.setLong(1, id);
            statement.executeUpdate();
        } catch (Exception exception) {
            throw new IllegalStateException("Unable to create an optimistic-lock conflict", exception);
        }
    }
}

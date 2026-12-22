package io.saasforge.fileparsing.adapter.persistence.mybatis.debug;

import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;
import java.time.Instant;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class FileParseDebugRepositoryPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18-alpine");
    static final Instant NOW = Instant.parse("2026-10-27T14:00:00Z");
    static final String HASH = "a".repeat(64);
    static final Scope SCOPE = new Scope(1L, 10L);
    static final JsonMapper JSON = JsonMapper.builder().build();
    static JdbcTemplate jdbc;
    static TransactionTemplate transactions;
    static PostgresFileParseDebugRepository repository;
    @BeforeAll static void setup() throws Exception {
        var source = new UnpooledDataSource("org.postgresql.Driver", DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        PlatformSchemaFixture.initialize(source);
        jdbc = new JdbcTemplate(source);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(source));
        repository = new PostgresFileParseDebugRepository(jdbc, transactions, JSON);
    }
    @BeforeEach void reset() {
        jdbc.execute("truncate file_parse_debug_case_action,file_parse_debug_source_pin,file_parse_debug_run_source,file_parse_debug_run_case,file_parse_debug_run,file_parse_debug_case_revision,file_parse_debug_case");
    }
    @Test void cancelledRunIsTerminalAndRejectsLateCaseResultsWithOldFence() {
        createRun(1L);
        var lease = repository.claimCase(SCOPE, 1L, 101L, 0, NOW, NOW.plusSeconds(60)).orElseThrow();
        assertThat(lease.attempt()).isOne();
        assertThat(repository.cancel(SCOPE, 1L, 77L, NOW.plusSeconds(1))).isTrue();
        assertThat(repository.completeCase(lease, FileParseDebugRecords.CaseState.PASS,
                "output", HASH, "diff", HASH, 10, null, NOW.plusSeconds(2))).isFalse();
        assertThat(repository.findRun(SCOPE, 1L).orElseThrow().state()).isEqualTo(FileParseDebugRecords.RunState.CANCELLED);
        assertThat(repository.claimCase(SCOPE, 1L, 101L, 0, NOW.plusSeconds(3), NOW.plusSeconds(60))).isEmpty();
        assertThat(repository.finish(SCOPE, 1L, 0, NOW.plusSeconds(3))).isFalse();
    }
    @Test void exactScopeIdempotencyAndFailureRollbackAreEnforcedInRealPostgres() {
        createRun(1L);
        assertThat(repository.findRun(new Scope(1L, 20L), 1L)).isEmpty();
        assertThat(repository.findRun(new Scope(2L, 10L), 1L)).isEmpty();
        assertThat(repository.findByIdempotencyKey(SCOPE, "run-1").orElseThrow().runId()).isEqualTo(1L);
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            repository.insertRun(run(2L));
            throw new IllegalStateException("rollback");
        })).hasMessage("rollback");
        assertThat(repository.findRun(SCOPE, 2L)).isEmpty();
        assertThatThrownBy(() -> jdbc.update("update file_parse_debug_run set output_bytes=209715201 where id=1"))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }
    @Test void expiredClaimCannotCommitIntoNewAttemptAndRunTotalBudgetIsAtomic() {
        createRun(1L);
        var first = repository.claimCase(SCOPE, 1L, 101L, 0, NOW, NOW.plusSeconds(1)).orElseThrow();
        var second = repository.claimCase(SCOPE, 1L, 101L, 0, NOW.plusSeconds(2), NOW.plusSeconds(60)).orElseThrow();
        assertThat(second.attempt()).isEqualTo(2);
        assertThat(repository.completeCase(first, FileParseDebugRecords.CaseState.FAIL,
                "old", HASH, "old-diff", HASH, 20, null, NOW.plusSeconds(3))).isFalse();
        assertThat(repository.completeCase(second, FileParseDebugRecords.CaseState.FAIL,
                "output", HASH, "diff", HASH, 20, null, NOW.plusSeconds(3))).isTrue();
        assertThat(repository.finish(SCOPE, 1L, 0, NOW.plusSeconds(4))).isTrue();
        var run = repository.findRun(SCOPE, 1L).orElseThrow();
        assertThat(run.failCount()).isOne();
        assertThat(run.outputBytes()).isEqualTo(20);
        assertThat(repository.completeCase(second, FileParseDebugRecords.CaseState.PASS,
                "changed", HASH, "diff", HASH, 30, null, NOW.plusSeconds(4))).isFalse();
    }
    @Test void resumeRequiresIdenticalFrozenContentAndNewRunPreservesCancelledParent() {
        createRun(1L);
        repository.cancel(SCOPE, 1L, 77L, NOW.plusSeconds(1));
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> repository.insertRun(resumed(2L, 1L, 1, "b".repeat(64)))))
                .isInstanceOf(IllegalArgumentException.class);
        transactions.executeWithoutResult(status -> repository.insertRun(resumed(2L, 1L, 1, HASH)));
        assertThat(repository.findRun(SCOPE, 1L).orElseThrow().state()).isEqualTo(FileParseDebugRecords.RunState.CANCELLED);
        assertThat(repository.findRun(SCOPE, 2L).orElseThrow().generation()).isZero();
        assertThat(repository.findRun(SCOPE, 2L).orElseThrow().resumeFromRunId()).isEqualTo(1L);
    }
    @Test void immutableRevisionCannotBeUpdatedOrDeletedAndArchivePreservesHistory() {
        createRun(1L);
        assertThatThrownBy(() -> jdbc.update("update file_parse_debug_case_revision set expected_file_code='changed' where id=201"))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("delete from file_parse_debug_case_revision where id=201"))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        transactions.executeWithoutResult(status -> assertThat(repository.archiveCase(SCOPE, 200L, 1, 88L, NOW.plusSeconds(1))).isTrue());
        assertThat(repository.findRevision(SCOPE, 201L).orElseThrow().expectedFileCode()).isEqualTo("golden");
        assertThat(repository.findCase(SCOPE, 200L).orElseThrow().updatedBy()).isEqualTo(88L);
        assertThat(repository.findCase(SCOPE, 200L).orElseThrow().createdBy()).isEqualTo(77L);
    }
    @Test void failIsReusableButChangedOutputCannotBeReusedAsAnEvaluationFact() {
        createRun(1L);
        var lease = repository.claimCase(SCOPE, 1L, 101L, 0, NOW, NOW.plusSeconds(60)).orElseThrow();
        repository.completeCase(lease, FileParseDebugRecords.CaseState.FAIL, "output", HASH, "diff", HASH, 20, null, NOW.plusSeconds(1));
        repository.finish(SCOPE, 1L, 0, NOW.plusSeconds(2));
        transactions.executeWithoutResult(status -> {
            repository.insertRun(resumed(2L, 1L, 1, HASH));
            repository.insertRunCase(new FileParseDebugRecords.RunCase(102L, SCOPE, 2L, 0, 201L,
                    FileParseDebugRecords.CaseState.FAIL, 0, null, null, null, 101L, "output", HASH, "diff", 20, HASH, null));
        });
        assertThat(repository.pageRunCases(SCOPE, 2L, 0, 10).getFirst().reusedFromRunCaseId()).isEqualTo(101L);
        assertThat(repository.findRun(SCOPE, 2L).orElseThrow().outputBytes()).isEqualTo(20);
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            repository.insertRun(resumed(3L, 1L, 1, HASH));
            repository.insertRunCase(new FileParseDebugRecords.RunCase(103L, SCOPE, 3L, 0, 201L,
                    FileParseDebugRecords.CaseState.PASS, 0, null, null, null, 101L, "forged", HASH, "diff", 20, HASH, null));
        })).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void databaseRejectsMissingActionActorAndIncompleteResultDigests() {
        createRun(1L);
        assertThatThrownBy(() -> jdbc.update("""
                insert into file_parse_debug_source_pin(id,tenant_id,source_app_id,owner_type,owner_id,source_request_id,
                    dependency_kind,dependency_id,dependency_digest,closure_digest,bound_by_type,bound_at)
                values(700,1,10,'REVISION',201,300,'ARTIFACT',400,repeat('a',64),repeat('b',64),'SYS_USER',now())
                """ )).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("update file_parse_debug_run_case set state='PASS',output_file_code='x',diff_file_code='y' where id=101"))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }
    @Test void revisionArchiveReleasesOnlyOwnPinsWhileRunPinProtectsSameSourceAndFile() {
        createRun(1L);
        seedSource();
        var dependency = new FileParseDebugRecords.Dependency(300L, null, null,
                FileParseDebugRecords.DependencyKind.ARTIFACT, 400L, HASH, "source-file", 0);
        transactions.executeWithoutResult(status -> {
            repository.bindPins(SCOPE, FileParseDebugRecords.OwnerType.REVISION, 201L, HASH, List.of(dependency), 77L, null, NOW);
            repository.bindPins(SCOPE, FileParseDebugRecords.OwnerType.RUN, 1L, HASH, List.of(dependency), null, "async-job:901", NOW);
        });
        var guard = new io.saasforge.fileparsing.adapter.file.FileParseDebugFileMutationGuard(repository);
        var asset = org.mockito.Mockito.mock(io.saasforge.file.domain.FileAsset.class);
        org.mockito.Mockito.when(asset.fileCode()).thenReturn("source-file");
        org.mockito.Mockito.when(asset.tenantId()).thenReturn(1L);
        var binding = new io.saasforge.file.domain.FileBinding(20L, 1L, 10L, 400L, "FILE_PARSE_REQUEST", "300", "INPUT",
                io.saasforge.file.domain.FileVisibility.COMPLIANCE, 0, io.saasforge.file.domain.FileActorType.SYS_USER, 77L,
                NOW, null, null, null, null, null);
        assertThatThrownBy(() -> guard.requireMutable(asset, binding, io.saasforge.file.application.FileAccessAction.DELETE))
                .isInstanceOf(io.saasforge.file.application.FileValidationException.class);
        guard.requireMutable(asset, binding, io.saasforge.file.application.FileAccessAction.PREVIEW);
        transactions.executeWithoutResult(status -> {
            repository.archiveCase(SCOPE, 200L, 1, 77L, NOW.plusSeconds(1));
            assertThat(repository.releasePins(SCOPE, FileParseDebugRecords.OwnerType.REVISION, 201L, 77L, null, NOW.plusSeconds(1))).isOne();
        });
        assertThat(repository.hasRequestPins(SCOPE, 300L)).isTrue();
        assertThat(repository.hasFilePins(new Scope(1L, 20L), "source-file")).isFalse();
        assertThat(repository.hasFilePins(new Scope(2L, 10L), "source-file")).isFalse();
        assertThatThrownBy(() -> transactions.executeWithoutResult(status ->
                repository.releasePins(SCOPE, FileParseDebugRecords.OwnerType.RUN, 1L, null, "async-job:901", NOW.plusSeconds(2))))
                .hasMessage("DEBUG_ACTIVE_RUN_PIN_REQUIRED");
        repository.cancel(SCOPE, 1L, 77L, NOW.plusSeconds(3));
        transactions.executeWithoutResult(status -> repository.releasePins(SCOPE, FileParseDebugRecords.OwnerType.RUN, 1L, null, "async-job:901", NOW.plusSeconds(4)));
        assertThat(repository.hasRequestPins(SCOPE, 300L)).isFalse();
        guard.requireMutable(asset, binding, io.saasforge.file.application.FileAccessAction.DELETE);
    }
    private void seedSource() {
        jdbc.update("""
                insert into file_parse_request(id,tenant_id,source_app_id,profile_id,profile_version_id,profile_code,business_handler_code,
                    input_file_code,input_digest,biz_type,biz_id,async_job_id,idempotency_key,status,requested_by_type,requested_by_id,created_at,version_no)
                values(300,1,10,50,51,'test','test','source-file',repeat('a',64),'TEST','source',902,'source-300','CANCELLED','SYS_USER',77,now(),0)
                on conflict(id) do nothing
                """);
    }
    private FileParseDebugRecords.Run resumed(Long id, Long parent, int depth, String hash) {
        return new FileParseDebugRecords.Run(id, SCOPE, FileParseDebugRecords.Mode.RULE_REPLAY,
                FileParseDebugRecords.RunState.PENDING, "run-" + id, hash, JSON.readTree("{}"), 77L, 900L + id,
                parent, depth, 0, 1, 0, 0, 0, 0, 0, NOW, NOW.plusSeconds(900), null, null, null);
    }
    private void createRun(Long id) {
        transactions.executeWithoutResult(status -> {
            repository.insertCase(new FileParseDebugRecords.CaseRecord(200L, SCOPE, "case", "", List.of(), null, false, 77L, 77L, 0, NOW, NOW));
            repository.appendRevision(new FileParseDebugRecords.Revision(201L, SCOPE, 200L, 1, null, 300L,
                    JSON.readTree("{}"), HASH, "golden", HASH, io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions.exact(), 77L, NOW), 0);
            repository.insertRun(run(id));
            repository.insertRunCase(new FileParseDebugRecords.RunCase(101L, SCOPE, id, 0, 201L,
                    FileParseDebugRecords.CaseState.PENDING, 0, null, null, null, null, null, null, null, 0, null, null));
        });
    }
    private FileParseDebugRecords.Run run(Long id) {
        return new FileParseDebugRecords.Run(id, SCOPE, FileParseDebugRecords.Mode.RULE_REPLAY,
                FileParseDebugRecords.RunState.PENDING, "run-" + id, HASH, JSON.readTree("{}"), 77L, 900L + id,
                null, 0, 0, 1, 0, 0, 0, 0, 0, NOW, NOW.plusSeconds(900), null, null, null);
    }
}

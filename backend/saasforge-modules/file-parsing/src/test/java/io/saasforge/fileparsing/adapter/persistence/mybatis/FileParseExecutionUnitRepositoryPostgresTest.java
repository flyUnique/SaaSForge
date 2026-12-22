package io.saasforge.fileparsing.adapter.persistence.mybatis;

import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.ParameterizedTest;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.time.Duration;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.Clock;
import io.saasforge.asynctask.core.AsyncHookDispatcher;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.core.AsyncJobResultTransitionService;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageWorkspaceView;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.application.flow.FileParseUnitExecutionService;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceWait;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseRepairSource;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.flow.FileParseUnitProfileBinding;
import io.saasforge.fileparsing.core.flow.FileParseUnitFailure;
import io.saasforge.fileparsing.core.flow.FileParseContentFailureEvidence;
import io.saasforge.fileparsing.core.quality.FileParseContentFailureReason;
import io.saasforge.fileparsing.core.quality.FileParseContentProblem;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Connection;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real SQL/JSONB and transaction boundaries; no connection to the application database. */
@Testcontainers(disabledWithoutDocker = true)
class FileParseExecutionUnitRepositoryPostgresTest {
    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18-alpine");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Instant NOW = Instant.parse("2026-10-23T08:00:00Z");
    private static final FileParseExecutionScope SCOPE = new FileParseExecutionScope(1L, 10L, 100L);
    private static JdbcTemplate jdbc;
    private static final AtomicReference<String> PREPARED_SQL = new AtomicReference<>();
    private static final AtomicInteger PREPARES = new AtomicInteger();
    private static FileParseExecutionUnitRepository repository;

    @BeforeAll
    static void initialize() throws Exception {
        var source = new UnpooledDataSource("org.postgresql.Driver", POSTGRES.getJdbcUrl(),
                POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbc = new JdbcTemplate(source);
        PlatformSchemaFixture.initialize(source);
        PlatformSchemaFixture.seedScope(source, 10L, 1L);
        PlatformSchemaFixture.seedScope(source, 10L, 2L);
        PlatformSchemaFixture.seedScope(source, 20L, 1L);
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.setEnvironment(new Environment("test", new SpringManagedTransactionFactory(), source));
        configuration.addMapper(FileParseExecutionUnitMapper.class);
        configuration.addInterceptor(new SqlCapture());
        var sql = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(configuration));
        var target = new MybatisFileParseExecutionUnitRepository(sql.getMapper(FileParseExecutionUnitMapper.class),
                JSON, new AtomicLong(1000)::incrementAndGet,Clock.fixed(NOW,ZoneOffset.UTC));
        var proxy = new ProxyFactory(target);
        proxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(source),
                new AnnotationTransactionAttributeSource()));
        repository = (FileParseExecutionUnitRepository) proxy.getProxy();
    }

    @BeforeEach
    void seed() {
        jdbc.execute("""
                truncate file_parse_execution_unit, file_parse_request, file_parse_group, file_parse_artifact,
                    file_parse_group_item, file_parse_profile_version
                """);
        jdbc.update("""
                insert into file_parse_request(id,tenant_id,source_app_id,profile_id,profile_version_id,profile_code,
                    business_handler_code,input_file_code,input_digest,biz_type,biz_id,async_job_id,idempotency_key,
                    status,requested_by_type,requested_by_id,created_at,version_no)
                select id,tenant,app,50,profile_version,'fixture_profile','handler','file-'||id,repeat('a',64),'fixture',
                    id::text,job_id,'request-'||id,'PROCESSING',requester_type,requester_id,now(),7
                from (values (100,1,10,500,'SYS_USER',88,900), (200,1,20,502,'CUSTOMER',89,901),
                    (300,2,10,500,'SYS_USER',90,902)) fixture(id,tenant,app,profile_version,requester_type,requester_id,job_id)
                """);
        jdbc.update("""
                insert into file_parse_group(group_id,tenant_id,source_app_id,request_id,group_code,group_type,group_order,
                    state,safe_summary,version_no,created_by_type,created_by_id,created_at,updated_by_type,updated_by_id,updated_at)
                select id,tenant,app,request_id,'group-'||id,'FIXTURE',id,'CONFIRMED','{}',0,'SYS_USER',88,now(),'SYS_USER',88,now()
                from (values (110,1,10,100), (120,1,10,100), (210,1,20,200), (310,2,10,300)) fixture(id,tenant,app,request_id)
                """);
        jdbc.update("""
                insert into file_parse_artifact(artifact_id,tenant_id,source_app_id,request_id,artifact_role,file_code,
                    content_type,size_bytes,checksum_sha256,groupable,restricted,safe_summary,produced_by_type,produced_by_id,created_at)
                select id,tenant,app,request_id,'INPUT','artifact-'||id,'application/pdf',10,repeat('a',64),true,false,
                    '{}','SYS_USER',88,now()
                from (values (111,1,10,100), (112,1,10,100), (121,1,10,100), (211,1,20,200),
                    (311,2,10,300), (113,1,10,100)) fixture(id,tenant,app,request_id)
                """);
        jdbc.update("""
                insert into file_parse_group_item(group_item_id,group_id,artifact_id,tenant_id,source_app_id,request_id,
                    item_order,role_in_group,bound_by_type,bound_by_id,bound_at)
                select artifact_id,group_id,artifact_id,tenant,app,request_id,item_order,'PAGE','SYS_USER',88,now()
                from (values (110,111,1,10,100,1), (110,112,1,10,100,2), (120,121,1,10,100,1),
                    (210,211,1,20,200,1), (310,311,2,10,300,1)) fixture(group_id,artifact_id,tenant,app,request_id,item_order)
                """);
        jdbc.update("""
                insert into file_parse_profile_version(id,app_id,profile_id,version_no,business_handler_code,status,input_policy,
                    stage_config,output_schema,quality_policy,review_policy,retention_policy,content_hash,created_at,created_by_type,
                    created_by_id,updated_at,updated_by_type,updated_by_id,row_version_no)
                select id,app,id,1,handler,status,'{}','{}','{}','{}','{}','{}',repeat('a',64),now(),'SYS_USER',88,now(),'SYS_USER',88,0
                from (values (500,10,'handler','PUBLISHED'), (501,10,'other','PUBLISHED'), (502,20,'handler','PUBLISHED'),
                    (503,10,'handler','DRAFT')) fixture(id,app,handler,status)
                """);
    }

    @Test
    void contentFailureColumnsAreDeclaredByTheMigration() {
        assertThat(jdbc.queryForObject("""
                select count(*) from information_schema.columns
                where table_schema = 'public' and table_name = 'file_parse_execution_unit'
                  and column_name in ('failure_kind', 'failure_evidence', 'failure_digest')
                """, Integer.class)).isEqualTo(3);
    }

    @Test
    void persistsTerminalContentFailureWithExactLeaseEvidenceAndRejectsTampering() {
        freeze();
        var root = claim(NOW);
        var plan = new FileParseUnitPlan("content-child", 110L, List.of(111L), 500L, "handler", "ocr", "v1",
                Map.of("ratio", .29), "a".repeat(64), "page-1", FileParseUnitKind.STRATEGY, null);
        repository.freeze(SCOPE, plan, 7, NOW);
        var child = repository.claim(SCOPE, "content-child", 7, NOW, NOW.plusSeconds(30)).orElseThrow();
        assertThat(repository.findById(SCOPE,child.unitId())).contains(child);
        assertThat(repository.findById(new FileParseExecutionScope(SCOPE.tenantId(),20L,SCOPE.requestId()),child.unitId())).isEmpty();
        assertThat(repository.findById(new FileParseExecutionScope(8L,SCOPE.sourceAppId(),SCOPE.requestId()),child.unitId())).isEmpty();
        var facts = FileParseContentFailureEvidence.capture(root, child,
                List.of(new FileParseContentProblem(FileParseContentFailureReason.FIELD_MISSING, "REQUIRED_FIELD_MISSING", "/reference")),
                List.of(new FileParseContentFailureEvidence.ArtifactReference(111L, FileParseArtifactRole.PREPROCESS_PAGE, "a".repeat(64))),
                List.of(new FileParseContentFailureEvidence.ArtifactReference(112L, FileParseArtifactRole.OCR_RAW, "b".repeat(64))), List.of(111L), JSON);
        var failure = FileParseUnitFailure.content("FILE_PARSE_LAYOUT_REQUIRED_FIELD_MISSING", facts, JSON);
        assertThat(repository.fail(child, failure, NOW.plusSeconds(1))).isTrue();
        var restored = repository.findAttempts(SCOPE, "page-1").getFirst();
        assertThat(restored.state()).isEqualTo(FileParseUnitSnapshot.State.FAILED);
        assertThat(restored.retryable()).isFalse();
        assertThat(restored.contentFailure()).isEqualTo(failure);
        restored.contentFailure().verifyDigest(JSON);
        assertThat(repository.claim(SCOPE, "content-child", 7, NOW.plusSeconds(2), NOW.plusSeconds(40))).isEmpty();
        for (String invalid : List.of("failure_digest = null", "failure_kind = null", "failure_evidence = null",
                "failure_kind = 'UNKNOWN'", "retryable = true", "state = 'PENDING'",
                "attempt_kind = 'ROOT', parent_unit_code = null, parent_attempt = null", "failure_evidence = '[]'::jsonb")) {
            assertThatThrownBy(() -> jdbc.update("update file_parse_execution_unit set " + invalid + " where unit_code = 'content-child'"))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        }
        jdbc.update("update file_parse_execution_unit set failure_digest = ? where unit_code = 'content-child'", "f".repeat(64));
        assertThatThrownBy(() -> repository.findAttempts(SCOPE, "page-1")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void contentFailureCannotSurviveChangedParentExpiredLeaseOrCancellation() {
        for (String change : List.of("attempt = 2", "generation = 8", "state = 'FAILED', retryable = true")) {
            seed();
            var prepared = contentAttempt(112L);
            jdbc.update("update file_parse_execution_unit set " + change + " where unit_code = 'page-1'");
            assertThat(repository.fail(prepared.child(), prepared.failure(), NOW.plusSeconds(1))).isFalse();
            assertThat(repository.findAttempts(SCOPE, "page-1").getFirst().contentFailure()).isNull();
        }
        seed();
        var expired = contentAttempt(112L);
        assertThat(repository.fail(expired.child(), expired.failure(), NOW.plusSeconds(31))).isFalse();
        assertThat(repository.findAttempts(SCOPE, "page-1").getFirst().contentFailure()).isNull();
        jdbc.update("update file_parse_request set status = 'CANCELLED' where id = 100");
        assertThatThrownBy(() -> repository.fail(expired.child(), expired.failure(), NOW.plusSeconds(1)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectsForeignEvidenceAndUnknownJsonbPropertiesWithoutWeakeningScope() {
        var foreign = contentAttempt(211L);
        assertThatThrownBy(() -> repository.fail(foreign.child(), foreign.failure(), NOW.plusSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(repository.findAttempts(SCOPE, "page-1").getFirst().contentFailure()).isNull();
        seed();
        var valid = contentAttempt(112L);
        assertThat(repository.fail(valid.child(), valid.failure(), NOW.plusSeconds(1))).isTrue();
        jdbc.update("""
                update file_parse_execution_unit
                set failure_evidence = jsonb_set(failure_evidence, '{unexpected}', 'true')
                where unit_code = 'content-child'
                """);
        assertThatThrownBy(() -> repository.findAttempts(SCOPE, "page-1")).isInstanceOf(IllegalStateException.class);
    }

    private PreparedContent contentAttempt(Long rawArtifactId) {
        freeze();
        var root = claim(NOW);
        var plan = new FileParseUnitPlan("content-child", 110L, List.of(111L), 500L, "handler", "ocr", "v1",
                Map.of("ratio", .29), "a".repeat(64), "page-1", FileParseUnitKind.STRATEGY, null);
        repository.freeze(SCOPE, plan, 7, NOW);
        var child = repository.claim(SCOPE, "content-child", 7, NOW, NOW.plusSeconds(30)).orElseThrow();
        var facts = FileParseContentFailureEvidence.capture(root, child,
                List.of(new FileParseContentProblem(FileParseContentFailureReason.FIELD_MISSING, "REQUIRED_FIELD_MISSING", "/reference")),
                List.of(new FileParseContentFailureEvidence.ArtifactReference(111L, FileParseArtifactRole.PREPROCESS_PAGE, "a".repeat(64))),
                List.of(new FileParseContentFailureEvidence.ArtifactReference(rawArtifactId, FileParseArtifactRole.OCR_RAW, "b".repeat(64))), List.of(111L), JSON);
        return new PreparedContent(child, FileParseUnitFailure.content("FILE_PARSE_LAYOUT_REQUIRED_FIELD_MISSING", facts, JSON));
    }
    private record PreparedContent(FileParseUnitSnapshot child, FileParseUnitFailure failure) { }

    @Test
    void batchRejectsEmptyDuplicateNullAndOversizedSelectionsWithoutCreatingUnits() {
        var valid = plan("page-1", 110L, List.of(111L), 500L, "handler");
        for (List<FileParseUnitPlan> invalid : java.util.Arrays.asList(null, List.<FileParseUnitPlan>of(), List.of(valid, valid),
                java.util.Arrays.asList(valid, null), java.util.Collections.nCopies(FileParseExecutionUnitRepository.MAXIMUM_FREEZE_BATCH_SIZE + 1, valid))) {
            assertThatThrownBy(() -> repository.freezeBatch(SCOPE, invalid, 7, NOW)).isInstanceOf(IllegalArgumentException.class);
            assertThat(repository.findByRequest(SCOPE)).isEmpty();
        }
    }

    @Test
    void batchCannotCommitAValidMemberAlongsideAnotherAppOrTenantSource() {
        var first = plan("page-1", 110L, List.of(111L), 500L, "handler");
        for (var foreign : List.of(plan("other-app", 210L, List.of(211L), 502L, "handler"),
                plan("other-tenant", 310L, List.of(311L), 500L, "handler"))) {
            assertThatThrownBy(() -> repository.freezeBatch(SCOPE, List.of(first, foreign), 7, NOW)).isInstanceOf(IllegalArgumentException.class);
            assertThat(repository.findByRequest(SCOPE)).isEmpty();
        }
    }

    @Test
    void invalidSecondRepairRollsBackTheWholeFrozenRoundBeforeAnyProviderCall() {
        var firstRoot = succeedRoot();
        var secondPlan = plan("page-2", 120L, List.of(121L), 500L, "handler");
        repository.freeze(SCOPE, secondPlan, 7, NOW);
        var secondLease = repository.claim(SCOPE, "page-2", 7, NOW, NOW.plusSeconds(60)).orElseThrow();
        assertThat(repository.complete(secondLease, payload(), digest(), List.of(), NOW.plusSeconds(1))).isTrue();
        var secondRoot = repository.findByRequest(SCOPE).stream().filter(unit -> unit.plan().unitCode().equals("page-2")).findFirst().orElseThrow();
        var providerCalls = new AtomicInteger();
        var execution = batchExecution(providerCalls);
        var first = repair("repair-1", firstRoot, List.of(111L));
        var invalidSecond = repair("repair-2", secondRoot, List.of(112L));
        assertThatThrownBy(() -> execution.execute(batchContext(), List.of(first, invalidSecond)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(providerCalls).hasValue(0);
        assertThat(repository.findAttempts(SCOPE, "page-1")).isEmpty();
        assertThat(repository.findAttempts(SCOPE, "page-2")).isEmpty();
        assertThat(io.saasforge.fileparsing.application.flow.FileParseUnitBatches.requireComplete(execution.execute(batchContext(), List.of(first, repair("repair-2", secondRoot, List.of(121L))))))
                .hasSize(2).allSatisfy(child -> assertThat(child.state()).isEqualTo(FileParseUnitSnapshot.State.SUCCEEDED));
        assertThat(providerCalls).hasValue(2);
    }

    @Test
    void aLaterInvalidMemberDoesNotAlterExistingSnapshotsOrCommitNewMembers() {
        var root = succeedRoot();
        var existingPlan = repair("existing-repair", root, List.of(111L));
        repository.freeze(SCOPE, existingPlan, 7, NOW.plusSeconds(2));
        var historical = jdbc.queryForList("select id, plan_snapshot::text, plan_digest, state, generation, attempt, lease_until from file_parse_execution_unit order by id");
        var providerCalls = new AtomicInteger();
        var newPlan = repair("new-repair", root, List.of(111L));
        var invalid = repair("bad-repair", root, List.of(112L));
        assertThatThrownBy(() -> batchExecution(providerCalls).execute(batchContext(), List.of(existingPlan, newPlan, invalid)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(providerCalls).hasValue(0);
        assertThat(jdbc.queryForList("select id, plan_snapshot::text, plan_digest, state, generation, attempt, lease_until from file_parse_execution_unit order by id"))
                .isEqualTo(historical);
    }

    private FileParseUnitExecutionService batchExecution(AtomicInteger calls) {
        return new FileParseUnitExecutionService(repository, (plan, context) -> {
            assertThat(jdbc.queryForObject("select count(*) from file_parse_execution_unit where parent_unit_code is not null", Long.class)).isEqualTo(2);
            calls.incrementAndGet();
            return new io.saasforge.fileparsing.core.flow.FileParseUnitExecutionResult.Complete(FileParseProcessorResult.success(Map.of("extractedCandidate", Map.of("value", "1.25"))));
        }, JSON, Clock.fixed(NOW.plusSeconds(2), ZoneOffset.UTC));
    }

    private FileParseProcessorContext batchContext() {
        var request = org.mockito.Mockito.mock(FileParseRequestSnapshot.class);
        org.mockito.Mockito.when(request.versionNo()).thenReturn(7L);
        var workspace = org.mockito.Mockito.mock(FileParseStageWorkspaceView.class);
        org.mockito.Mockito.when(workspace.request()).thenReturn(request);
        return new FileParseProcessorContext(1L, 10L, 100L,
                FileParseStageCode.EXTRACT, Map.of(), Map.of(), workspace, null);
    }

    @Test
    void legacySnapshotWithoutExplicitRoleIsRejectedWithoutMutatingHistoricalFacts() {
        freeze();
        var frozen = (tools.jackson.databind.node.ObjectNode) JSON.readTree(jdbc.queryForObject(
                "select plan_snapshot::text from file_parse_execution_unit", String.class));
        ((tools.jackson.databind.node.ObjectNode) frozen.get("plan")).remove("kind");
        String bytes = CanonicalJson.toCanonicalString(frozen);
        jdbc.update("update file_parse_execution_unit set attempt_kind = null, plan_snapshot = ?::jsonb, plan_digest = ?", bytes, CanonicalJson.sha256Hex(frozen));
        var historical = jdbc.queryForMap("select plan_snapshot::text, plan_digest, generation, attempt from file_parse_execution_unit");
        assertThatThrownBy(() -> repository.findByRequest(SCOPE)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> repository.claim(SCOPE, "page-1", 7, NOW, NOW.plusSeconds(60))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> repository.freeze(SCOPE, plan("page-1", 110L, List.of(111L), 500L, "handler"), 7, NOW))
                .isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForMap("select plan_snapshot::text, plan_digest, generation, attempt from file_parse_execution_unit"))
                .isEqualTo(historical);
    }

    @Test
    void migrationRejectsRoleAndRepairSourceForgery() {
        freeze();
        for (String change : List.of("attempt_kind = 'UNKNOWN'", "attempt_kind = 'REPAIR'", "attempt_kind = 'STRATEGY'",
                "repair_source = '{}'::jsonb")) {
            assertThatThrownBy(() -> jdbc.update("update file_parse_execution_unit set " + change))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        }
        var parent = claim(NOW);
        assertThat(repository.complete(parent, payload(), digest(), List.of(), NOW.plusSeconds(1))).isTrue();
        var root = repository.findByRequest(SCOPE).getFirst();
        repository.freeze(SCOPE, repair("repair-1", root, List.of(111L)), 7, NOW.plusSeconds(2));
        for (String source : List.of("{}", "{\"parentGeneration\":-1,\"parentAttempt\":1,\"parentResultDigest\":\"" + digest() + "\"}",
                "{\"parentGeneration\":7,\"parentAttempt\":0,\"parentResultDigest\":\"" + digest() + "\"}",
                "{\"parentGeneration\":7,\"parentAttempt\":1,\"parentResultDigest\":\"bad\"}")) {
            assertThatThrownBy(() -> jdbc.update("update file_parse_execution_unit set repair_source = ?::jsonb where unit_code = 'repair-1'", source))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        }
        jdbc.update("update file_parse_execution_unit set repair_source = jsonb_set(repair_source, '{parentGeneration}', '8') where unit_code = 'repair-1'");
        assertThatThrownBy(() -> repository.findAttempts(SCOPE, "page-1")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void succeededRepairCannotReuseAChangedClaimParentAttempt() {
        var parent = succeedRoot();
        var plan = repair("repair-1", parent, List.of(111L));
        repository.freeze(SCOPE, plan, 7, NOW.plusSeconds(2));
        var child = repository.claim(SCOPE, plan.unitCode(), 7, NOW.plusSeconds(2), NOW.plusSeconds(30)).orElseThrow();
        assertThat(repository.complete(child, payload(), digest(), List.of(), NOW.plusSeconds(3))).isTrue();
        jdbc.update("update file_parse_execution_unit set parent_attempt = 2 where unit_code = 'repair-1'");
        assertThatThrownBy(() -> repository.freeze(SCOPE, plan, 7, NOW.plusSeconds(4))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> repository.findAttempts(SCOPE, "page-1")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void repairReusesSucceededPriorGenerationRootWithoutRewritingItAndRetriesSameChild() {
        var parent = succeedRoot();
        var historical = jdbc.queryForMap("select plan_snapshot::text, plan_digest, generation, attempt from file_parse_execution_unit where unit_code = 'page-1'");
        jdbc.update("update file_parse_request set version_no = 8 where id = 100");
        var repair = repair("repair-1", parent, List.of(111L));
        var frozen = repository.freeze(SCOPE, repair, 8, NOW.plusSeconds(2));
        var lease = repository.claim(SCOPE, repair.unitCode(), 8, NOW.plusSeconds(2), NOW.plusSeconds(30)).orElseThrow();
        assertThat(lease.generation()).isEqualTo(8);
        assertThat(lease.parentAttempt()).isEqualTo(parent.attempt());
        assertThat(repository.fail(lease, FileParseUnitFailure.standard("PROVIDER_TIMEOUT", true), NOW.plusSeconds(3))).isTrue();
        var retry = repository.claim(SCOPE, repair.unitCode(), 8, NOW.plusSeconds(4), NOW.plusSeconds(30)).orElseThrow();
        assertThat(retry.unitId()).isEqualTo(frozen.unitId());
        assertThat(retry.attempt()).isEqualTo(2);
        assertThat(repository.complete(retry, payload(), digest(), List.of(), NOW.plusSeconds(5))).isTrue();
        var reused = repository.freeze(SCOPE, repair, 8, NOW.plusSeconds(6));
        assertThat(reused.state()).isEqualTo(FileParseUnitSnapshot.State.SUCCEEDED);
        assertThat(repository.claim(SCOPE, repair.unitCode(), 8, NOW.plusSeconds(6), NOW.plusSeconds(30))).isEmpty();
        assertThat(repository.findByRequest(SCOPE)).containsExactly(parent);
        assertThat(repository.findAttempts(SCOPE, "page-1")).containsExactly(reused);
        assertThat(repository.findProfileBindings(SCOPE)).containsExactly(new FileParseUnitProfileBinding(SCOPE, 110L, 500L, "handler"));
        assertThat(jdbc.queryForMap("select plan_snapshot::text, plan_digest, generation, attempt from file_parse_execution_unit where unit_code = 'page-1'"))
                .isEqualTo(historical);
    }

    @Test
    void repairRequiresSucceededRootAndExactImmutableSource() {
        freeze();
        var running = claim(NOW);
        var pretend = new FileParseUnitSnapshot(running.unitId(), running.scope(), running.plan(),
                FileParseUnitSnapshot.State.SUCCEEDED, 7, 1, null, payload(), digest(), List.of(), null, false);
        assertThatThrownBy(() -> repository.freeze(SCOPE, repair("repair-1", pretend, List.of(111L)), 7, NOW))
                .isInstanceOf(IllegalStateException.class);
        assertThat(repository.complete(running, payload(), digest(), List.of(), NOW.plusSeconds(1))).isTrue();
        var parent = repository.findByRequest(SCOPE).getFirst();
        for (var source : List.of(new FileParseRepairSource(8, 1, digest()),
                new FileParseRepairSource(7, 2, digest()), new FileParseRepairSource(7, 1, "b".repeat(64)))) {
            var invalid = new FileParseUnitPlan("repair-bad", 110L, List.of(111L), 500L, "handler", "ocr", "v1", Map.of(),
                    "a".repeat(64), "page-1", FileParseUnitKind.REPAIR, source);
            assertThatThrownBy(() -> repository.freeze(SCOPE, invalid, 7, NOW.plusSeconds(2))).isInstanceOf(IllegalStateException.class);
        }
        assertThatThrownBy(() -> repository.freeze(SCOPE, repair("wrong-source", parent, List.of(112L)), 7, NOW.plusSeconds(2)))
                .isInstanceOf(IllegalStateException.class);
        repository.freeze(SCOPE, repair("repair-1", parent, List.of(111L)), 7, NOW.plusSeconds(2));
        var child = repository.claim(SCOPE, "repair-1", 7, NOW.plusSeconds(2), NOW.plusSeconds(30)).orElseThrow();
        assertThat(repository.complete(child, payload(), digest(), List.of(), NOW.plusSeconds(3))).isTrue();
        var succeededChild = repository.findAttempts(SCOPE, "page-1").getFirst();
        assertThatThrownBy(() -> repository.freeze(SCOPE, repair("nested", succeededChild, List.of(111L)), 7, NOW.plusSeconds(4)))
                .isInstanceOf(IllegalStateException.class);
        var strategy = new FileParseUnitPlan("strategy", 110L, List.of(111L), 500L, "handler", "ocr", "v1", Map.of(),
                "a".repeat(64), "page-1", FileParseUnitKind.STRATEGY, null);
        assertThatThrownBy(() -> repository.freeze(SCOPE, strategy, 7, NOW.plusSeconds(4))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void changedRepairParentFencesFreezeClaimCompleteAndFail() {
        for (String change : List.of("generation = 8", "attempt = 2", "state = 'FAILED', retryable = true",
                "result_payload = '{\"changed\":true}'::jsonb, result_digest = '" + CanonicalJson.sha256Hex(JSON.readTree("{\"changed\":true}")) + "'")) {
            seed();
            var parent = succeedRoot();
            var plan = repair("repair-1", parent, List.of(111L));
            repository.freeze(SCOPE, plan, 7, NOW.plusSeconds(2));
            var lease = repository.claim(SCOPE, plan.unitCode(), 7, NOW.plusSeconds(2), NOW.plusSeconds(30)).orElseThrow();
            jdbc.update("update file_parse_execution_unit set " + change + " where unit_code = 'page-1'");
            assertThatThrownBy(() -> repository.freeze(SCOPE, plan, 7, NOW.plusSeconds(3))).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> repository.claim(SCOPE, plan.unitCode(), 7, NOW.plusSeconds(3), NOW.plusSeconds(30)))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(repository.complete(lease, payload(), digest(), List.of(), NOW.plusSeconds(3))).isFalse();
            assertThat(repository.fail(lease, FileParseUnitFailure.standard("STALE_PARENT", true), NOW.plusSeconds(3))).isFalse();
        }
    }

    @Test
    void repairLeaseDeadlineAndRequestCancellationPreventLateWrites() {
        var parent = succeedRoot();
        var plan = repair("repair-1", parent, List.of(111L));
        repository.freeze(SCOPE, plan, 7, NOW.plusSeconds(2));
        var lease = repository.claim(SCOPE, plan.unitCode(), 7, NOW.plusSeconds(2), NOW.plusSeconds(30)).orElseThrow();
        assertThat(repository.complete(lease, payload(), digest(), List.of(), NOW.plusSeconds(30))).isFalse();
        assertThat(repository.fail(lease, FileParseUnitFailure.standard("EXPIRED_CHILD", true), NOW.plusSeconds(30))).isFalse();
        jdbc.update("update file_parse_request set version_no = 8 where id = 100");
        assertThatThrownBy(() -> repository.complete(lease, payload(), digest(), List.of(), NOW.plusSeconds(3))).isInstanceOf(IllegalStateException.class);
        jdbc.update("update file_parse_request set status = 'CANCELLED', version_no = 7 where id = 100");
        assertThatThrownBy(() -> repository.freeze(SCOPE, plan, 7, NOW.plusSeconds(3))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> repository.claim(SCOPE, plan.unitCode(), 7, NOW.plusSeconds(3), NOW.plusSeconds(30))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> repository.fail(lease, FileParseUnitFailure.standard("CANCELLED_REQUEST", true), NOW.plusSeconds(3))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void sameRootAndRepairCodesRemainIndependentAcrossTwoAppsAndTwoTenants() {
        var scopes = List.of(SCOPE, new FileParseExecutionScope(1L, 20L, 200L), new FileParseExecutionScope(2L, 10L, 300L));
        var roots = new java.util.ArrayList<FileParseUnitSnapshot>();
        var repairs = new java.util.ArrayList<FileParseUnitSnapshot>();
        for (var scope : scopes) {
            Long group = scope.requestId() + 10;
            Long source = group + 1;
            Long profile = scope.sourceAppId() == 20 ? 502L : 500L;
            repository.freeze(scope, plan("shared-root", group, List.of(source), profile, "handler"), 7, NOW);
            var lease = repository.claim(scope, "shared-root", 7, NOW, NOW.plusSeconds(60)).orElseThrow();
            assertThat(repository.complete(lease, payload(), digest(), List.of(), NOW.plusSeconds(1))).isTrue();
            var root = repository.findByRequest(scope).getFirst();
            roots.add(root);
            repository.freeze(scope, repair("shared-repair", root, List.of(source)), 7, NOW.plusSeconds(2));
            var child = repository.claim(scope, "shared-repair", 7, NOW.plusSeconds(2), NOW.plusSeconds(30)).orElseThrow();
            assertThat(repository.complete(child, payload(), digest(), List.of(), NOW.plusSeconds(3))).isTrue();
            repairs.add(repository.findAttempts(scope, "shared-root").getFirst());
        }
        assertThat(roots).extracting(FileParseUnitSnapshot::unitId).doesNotHaveDuplicates();
        assertThat(repairs).extracting(FileParseUnitSnapshot::unitId).doesNotHaveDuplicates();
        for (int index = 0; index < scopes.size(); index++) {
            assertThat(repository.findByRequest(scopes.get(index))).containsExactly(roots.get(index));
            assertThat(repository.findAttempts(scopes.get(index), "shared-root")).containsExactly(repairs.get(index));
            assertThat(repository.findProfileBindings(scopes.get(index))).singleElement()
                    .extracting(FileParseUnitProfileBinding::scope).isEqualTo(scopes.get(index));
            int before = PREPARES.get();
            assertThat(repository.findProfileBindings(scopes.get(index).tenantId(), scopes.get(index).sourceAppId(),
                    List.of(100L, 200L, 300L))).containsExactly(new FileParseUnitProfileBinding(
                            scopes.get(index), scopes.get(index).requestId() + 10,
                            scopes.get(index).sourceAppId() == 20 ? 502L : 500L, "handler"));
            assertThat(PREPARES.get() - before).isOne();
            assertThat(PREPARED_SQL.get().toLowerCase(java.util.Locale.ROOT))
                    .contains("distinct tenant_id", "source_app_id", "request_id in", "parent_unit_code is null")
                    .doesNotContain("plan_snapshot", "result_payload");
        }
    }

    @Test
    void emptyAndInvalidProfileBindingBatchesNeverQueryAllRequests() {
        int before = PREPARES.get();
        assertThat(repository.findProfileBindings(1L, 10L, List.of())).isEmpty();
        assertThatThrownBy(() -> repository.findProfileBindings(null, 10L, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> repository.findProfileBindings(1L, 10L, List.of(0L)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(PREPARES.get()).isEqualTo(before);
    }

    @Test
    void repairCannotReadOrBindAnotherAppOrTenant() {
        var parent = succeedRoot();
        repository.freeze(SCOPE, repair("repair-1", parent, List.of(111L)), 7, NOW.plusSeconds(2));
        for (var scope : List.of(new FileParseExecutionScope(1L, 20L, 200L), new FileParseExecutionScope(2L, 10L, 300L))) {
            assertThat(repository.findByRequest(scope)).isEmpty();
            assertThat(repository.findAttempts(scope, "page-1")).isEmpty();
            assertThat(repository.claim(scope, "repair-1", 7, NOW.plusSeconds(2), NOW.plusSeconds(30))).isEmpty();
            var foreign = new FileParseUnitPlan("foreign", scope.sourceAppId() == 20 ? 210L : 310L,
                    List.of(scope.sourceAppId() == 20 ? 211L : 311L), scope.sourceAppId() == 20 ? 502L : 500L,
                    "handler", "ocr", "v1", Map.of(), "a".repeat(64), "page-1", FileParseUnitKind.REPAIR,
                    new FileParseRepairSource(7, 1, digest()));
            assertThatThrownBy(() -> repository.freeze(scope, foreign, 7, NOW.plusSeconds(2))).isInstanceOf(IllegalStateException.class);
        }
    }

    private FileParseUnitSnapshot succeedRoot() {
        freeze();
        var root = claim(NOW);
        assertThat(repository.complete(root, payload(), digest(), List.of(), NOW.plusSeconds(1))).isTrue();
        return repository.findByRequest(SCOPE).getFirst();
    }

    private static FileParseUnitPlan repair(String code, FileParseUnitSnapshot root, List<Long> sources) {
        return new FileParseUnitPlan(code, root.plan().groupId(), sources, root.plan().profileVersionId(),
                root.plan().businessHandlerCode(), "ocr", "v1", Map.of(), "a".repeat(64), root.plan().unitCode(),
                FileParseUnitKind.REPAIR, new FileParseRepairSource(root.generation(), root.attempt(), root.resultDigest()));
    }

    @Test
    void rootLeaseDeadlineIsExclusiveForCompletionAndFailure() {
        freeze();
        var root = claim(NOW);
        assertThat(repository.complete(root, payload(), digest(), List.of(), NOW.plusSeconds(60))).isFalse();
        assertThat(repository.fail(root, FileParseUnitFailure.standard("EXPIRED_ROOT", true), NOW.plusSeconds(60))).isFalse();
    }

    @Test
    void attemptsAreDurableScopedChildrenAndDoNotEnterRootRoutingQueries() {
        freeze();
        var root = repository.findByRequest(SCOPE).getFirst();
        claim(NOW);
        var attempt = new FileParseUnitPlan("page-1:strategy-1", 110L, List.of(111L), 500L,
                "handler", "ocr", "v1", Map.of("providerCode", "local"), "a".repeat(64), "page-1", FileParseUnitKind.STRATEGY, null);
        var child = repository.freeze(SCOPE, attempt, 7, NOW);
        assertThat(repository.findAttempts(SCOPE, "page-1")).containsExactly(child);
        assertThat(repository.findByRequest(SCOPE)).singleElement()
                .extracting(item -> item.unitId()).isEqualTo(root.unitId());
        assertThat(repository.findAttempts(new FileParseExecutionScope(1L, 20L, 100L), "page-1")).isEmpty();
        assertThat(repository.findProfileBindings(SCOPE)).hasSize(1);
    }

    @Test
    void attemptRequiresActiveExactParentAndRejectsNestedOrDifferentSources() {
        freeze();
        claim(NOW);
        for (FileParseUnitPlan invalid : List.of(
                new FileParseUnitPlan("bad-1", 110L, List.of(112L), 500L, "handler", "ocr", "v1", Map.of(), "a".repeat(64), "page-1", FileParseUnitKind.STRATEGY, null),
                new FileParseUnitPlan("bad-2", 120L, List.of(121L), 500L, "handler", "ocr", "v1", Map.of(), "a".repeat(64), "page-1", FileParseUnitKind.STRATEGY, null),
                new FileParseUnitPlan("bad-3", 110L, List.of(111L), 500L, "handler", "ocr", "v1", Map.of(), "a".repeat(64), "missing", FileParseUnitKind.STRATEGY, null))) {
            assertThatThrownBy(() -> repository.freeze(SCOPE, invalid, 7, NOW)).isInstanceOf(IllegalStateException.class);
        }
        var child = new FileParseUnitPlan("child", 110L, List.of(111L), 500L, "handler", "ocr", "v1", Map.of(), "a".repeat(64), "page-1", FileParseUnitKind.STRATEGY, null);
        repository.freeze(SCOPE, child, 7, NOW);
        repository.claim(SCOPE, "child", 7, NOW, NOW.plusSeconds(30));
        assertThatThrownBy(() -> repository.freeze(SCOPE, new FileParseUnitPlan("nested", 110L, List.of(111L), 500L,
                "handler", "ocr", "v1", Map.of(), "a".repeat(64), "child", FileParseUnitKind.STRATEGY, null), 7, NOW)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void activeParentAttemptFencesLateChildCompletionAfterSameGenerationRetry() {
        freeze();
        var parent = claim(NOW);
        repository.freeze(SCOPE, new FileParseUnitPlan("child", 110L, List.of(111L), 500L, "handler", "ocr", "v1", Map.of(), "a".repeat(64), "page-1", FileParseUnitKind.STRATEGY, null), 7, NOW);
        var child = repository.claim(SCOPE, "child", 7, NOW, NOW.plusSeconds(300)).orElseThrow();
        assertThat(repository.fail(parent, FileParseUnitFailure.standard("PROVIDER_TIMEOUT", true), NOW.plusSeconds(1))).isTrue();
        claim(NOW.plusSeconds(2));
        assertThat(repository.complete(child, payload(), digest(), List.of(), NOW.plusSeconds(3))).isFalse();
        assertThat(repository.fail(child, FileParseUnitFailure.standard("OLD_ATTEMPT", false), NOW.plusSeconds(3))).isFalse();
    }

    @Test
    void parentLeaseDeadlinePreventsLateChildCompletionFreezeAndClaim() {
        freeze();
        claim(NOW);
        var childPlan = new FileParseUnitPlan("child", 110L, List.of(111L), 500L, "handler", "ocr", "v1", Map.of(), "a".repeat(64), "page-1", FileParseUnitKind.STRATEGY, null);
        repository.freeze(SCOPE, childPlan, 7, NOW);
        var child = repository.claim(SCOPE, "child", 7, NOW, NOW.plusSeconds(300)).orElseThrow();
        assertThat(repository.complete(child, payload(), digest(), List.of(), NOW.plusSeconds(60))).isFalse();
        assertThat(repository.fail(child, FileParseUnitFailure.standard("OLD_ATTEMPT", false), NOW.plusSeconds(60))).isFalse();
        assertThatThrownBy(() -> repository.claim(SCOPE, "child", 7, NOW.plusSeconds(60), NOW.plusSeconds(300)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> repository.freeze(SCOPE, new FileParseUnitPlan("late-child", 110L, List.of(111L), 500L,
                "handler", "ocr", "v1", Map.of(), "a".repeat(64), "page-1", FileParseUnitKind.STRATEGY, null), 7, NOW.plusSeconds(60)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void childLeaseDeadlineIsExclusiveEvenWhenParentRemainsActive() {
        freeze();
        claim(NOW);
        repository.freeze(SCOPE, new FileParseUnitPlan("child", 110L, List.of(111L), 500L, "handler", "ocr", "v1", Map.of(), "a".repeat(64), "page-1", FileParseUnitKind.STRATEGY, null), 7, NOW);
        var child = repository.claim(SCOPE, "child", 7, NOW, NOW.plusSeconds(30)).orElseThrow();
        assertThat(repository.complete(child, payload(), digest(), List.of(), NOW.plusSeconds(30))).isFalse();
        assertThat(repository.fail(child, FileParseUnitFailure.standard("OLD_ATTEMPT", false), NOW.plusSeconds(30))).isFalse();
    }

    @Test
    void expiredChildCompletionRetriesTheSameFrozenPlanUnderTheNewParentAttempt() {
        freeze();
        claim(NOW);
        var time = new AtomicReference<>(NOW);
        var clock = org.mockito.Mockito.mock(Clock.class);
        org.mockito.Mockito.when(clock.instant()).thenAnswer(invocation -> time.get());
        var request = org.mockito.Mockito.mock(FileParseRequestSnapshot.class);
        org.mockito.Mockito.when(request.versionNo()).thenReturn(7L);
        var workspace = org.mockito.Mockito.mock(FileParseStageWorkspaceView.class);
        org.mockito.Mockito.when(workspace.request()).thenReturn(request);
        var context = new FileParseProcessorContext(1L, 10L, 100L,
                FileParseStageCode.EXTRACT, Map.of(), Map.of(), workspace, null);
        var plansSeen = new java.util.ArrayList<FileParseUnitPlan>();
        var execution = new FileParseUnitExecutionService(repository,
                (plan, ignored) -> {
                    plansSeen.add(plan);
                    time.set(NOW.plusSeconds(60));
                    return new io.saasforge.fileparsing.core.flow.FileParseUnitExecutionResult.Complete(FileParseProcessorResult.success(Map.of("value", "synthetic")));
                }, JSON, clock);
        var plan = new FileParseUnitPlan("child", 110L, List.of(111L), 500L, "handler", "ocr", "v1",
                Map.of("providerCode", "local"), "a".repeat(64), "page-1", FileParseUnitKind.STRATEGY, null);
        assertThatThrownBy(() -> execution.execute(context, List.of(plan)))
                .isInstanceOfSatisfying(FileParseStageExecutionException.class,
                        failure -> {
                            assertThat(failure.getMessage()).isEqualTo("FILE_PARSE_ATTEMPT_STALE");
                            assertThat(failure.retryable()).isTrue();
                        });
        assertThat(repository.findAttempts(SCOPE, "page-1")).singleElement()
                .extracting(item -> item.state()).isEqualTo(FileParseUnitSnapshot.State.RUNNING);
        var parent = claim(NOW.plusSeconds(60));
        assertThat(parent.attempt()).isEqualTo(2);
        var completed = io.saasforge.fileparsing.application.flow.FileParseUnitBatches.requireComplete(execution.execute(context, List.of(plan))).getFirst();
        assertThat(completed.state()).isEqualTo(FileParseUnitSnapshot.State.SUCCEEDED);
        assertThat(completed.parentAttempt()).isEqualTo(2);
        assertThat(completed.attempt()).isEqualTo(2);
        assertThat(plansSeen).containsExactly(plan, plan);
    }

    @Test
    void freezesAndReplaysCanonicalPlanAndPersistsTrustedRequester() {
        var frozen = repository.freeze(SCOPE, plan("page-1", 110L, List.of(111L), 500L, "handler"), 7, NOW);
        assertThat(frozen).isNotNull();
        assertThat(frozen.state()).isEqualTo(FileParseUnitSnapshot.State.PENDING);
        var replay = repository.freeze(SCOPE, plan("page-1", 110L, List.of(111L), 500L, "handler"), 7, NOW.plusSeconds(1));
        assertThat(replay.unitId()).isEqualTo(frozen.unitId());
        assertThat(repository.findByRequest(SCOPE)).containsExactly(frozen);
        assertThat(jdbc.queryForMap("select requested_by_type, requested_by_id, executed_by_type, executed_by_id, execution_ref from file_parse_execution_unit"))
                .containsEntry("requested_by_type", "SYS_USER").containsEntry("requested_by_id", 88L)
                .containsEntry("executed_by_type", "SYSTEM").containsEntry("executed_by_id", null)
                .containsEntry("execution_ref", "async-job:900:file-parse-unit:" + frozen.unitId());
        assertThat(jdbc.queryForObject("select pg_typeof(plan_snapshot)::text from file_parse_execution_unit", String.class)).isEqualTo("jsonb");
    }

    @Test
    void systemRequesterRemainsUnregisteredAndExecutionSourceIsExplicit() {
        jdbc.update("update file_parse_request set requested_by_type = 'SYSTEM', requested_by_id = null where id = 100");
        freeze();
        assertThat(jdbc.queryForMap("select requested_by_type, requested_by_id, executed_by_id from file_parse_execution_unit"))
                .containsEntry("requested_by_type", "SYSTEM").containsEntry("requested_by_id", null)
                .containsEntry("executed_by_id", null);
    }

    @Test
    void changedPlanCannotReplaceFrozenConfiguration() {
        freeze();
        assertThatThrownBy(() -> repository.freeze(SCOPE, plan("page-1", 110L, List.of(112L), 500L, "handler"), 7, NOW))
                .isInstanceOf(IllegalStateException.class);
        assertThat(repository.findByRequest(SCOPE).getFirst().plan().artifactIds()).containsExactly(111L);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false,true})
    void realSqlWaitRecoveryNeverConsumesPastFailureBudgetAndReusesSuccessfulSiblings(boolean realFailureFirst) {
        var time = new AtomicReference<>(NOW);
        Clock clock = new Clock() {
            public ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(ZoneId zone) { return this; }
            public Instant instant() { return time.get(); }
        };
        var request = org.mockito.Mockito.mock(FileParseRequestSnapshot.class);
        org.mockito.Mockito.when(request.versionNo()).thenReturn(7L);
        var workspace = org.mockito.Mockito.mock(FileParseStageWorkspaceView.class);
        org.mockito.Mockito.when(workspace.request()).thenReturn(request);
        var context = new FileParseProcessorContext(1L,10L,100L,
                FileParseStageCode.EXTRACT,Map.of(),Map.of(),workspace,null,700L);
        var counts = new ConcurrentHashMap<String,AtomicInteger>();
        var service = new FileParseUnitExecutionService(repository,(plan,ctx) -> {
            int number = counts.computeIfAbsent(plan.unitCode(),ignored -> new AtomicInteger()).incrementAndGet();
            if (plan.unitCode().equals("short") && number == 1) {
                if (realFailureFirst) throw new FileParseStageExecutionException("REAL_PROVIDER_FAILURE",true);
                throw new FileParseResourceWait(NOW.plusSeconds(2));
            }
            if (plan.unitCode().equals("long") && number <= 2)
                throw new FileParseResourceWait(NOW.plusSeconds(number*60L));
            return new io.saasforge.fileparsing.core.flow.FileParseUnitExecutionResult.Complete(FileParseProcessorResult.success(Map.of("text",plan.unitCode())));
        },JSON,clock,3);
        var plans = List.of(plan("short",110L,List.of(111L),500L,"handler"),plan("long",110L,List.of(112L),500L,"handler"),plan("success",120L,List.of(121L),500L,"handler"));
        var job = AsyncJob.create(new SubmitAsyncJobCommand(1L,10L,"test","GENERIC","100",Map.of(),3,null,
                AsyncJobTriggerMode.SCHEDULED,0,Duration.ofMinutes(10)),900L,
                AsyncJobRequester.system(),null,NOW.minusSeconds(1));
        var transitions = new AsyncJobResultTransitionService(clock,Duration.ofSeconds(1),AsyncHookDispatcher.noop());
        if (!realFailureFirst) {
            job.markRunning(NOW); transitions.apply(job,AsyncJobResult.failure("prior real failure"));
            time.set(NOW.plusSeconds(1));
        }
        job.markRunning(time.get());
        try { service.execute(context,plans); throw new AssertionError("first pass must suspend or fail"); }
        catch (FileParseResourceWait wait) {
            assertThat(realFailureFirst).isFalse(); assertThat(wait.nextRunAt()).isEqualTo(NOW.plusSeconds(60));
            transitions.apply(job,AsyncJobResult.rescheduleAtPreservingRetryBudget(wait.nextRunAt(),Map.of()));
        } catch (FileParseStageExecutionException real) {
            assertThat(realFailureFirst).isTrue(); assertThat(real.getMessage()).isEqualTo("REAL_PROVIDER_FAILURE");
            transitions.apply(job,AsyncJobResult.failure(real.getMessage()));
        }
        // Existing real-failure retry semantics may reset their window; resource waits must preserve it.
        var deadline = job.timeoutAt();
        time.set(NOW.plusSeconds(2));
        if (realFailureFirst) job.markRunning(time.get());
        assertThatThrownBy(() -> service.execute(context,plans)).isInstanceOfSatisfying(FileParseResourceWait.class,wait -> {
            assertThat(wait.nextRunAt()).isEqualTo(NOW.plusSeconds(60));
            if (realFailureFirst) transitions.apply(job,AsyncJobResult.rescheduleAtPreservingRetryBudget(wait.nextRunAt(),Map.of()));
        });
        assertThat(counts.get("long").get()).isOne();
        assertThat(jdbc.queryForObject("select attempt from file_parse_execution_unit where unit_code='long'",Integer.class)).isOne();
        assertThat(job.attempts()-job.retryBaselineAttempt()).isOne();
        time.set(NOW.plusSeconds(60)); job.markRunning(time.get());
        assertThatThrownBy(() -> service.execute(context,plans)).isInstanceOfSatisfying(FileParseResourceWait.class,wait -> {
            assertThat(wait.nextRunAt()).isEqualTo(NOW.plusSeconds(120));
            transitions.apply(job,AsyncJobResult.rescheduleAtPreservingRetryBudget(wait.nextRunAt(),Map.of()));
        });
        assertThat(job.attempts()-job.retryBaselineAttempt()).isOne(); assertThat(job.timeoutAt()).isEqualTo(deadline);
        time.set(NOW.plusSeconds(120)); job.markRunning(time.get());
        assertThat(io.saasforge.fileparsing.application.flow.FileParseUnitBatches.requireComplete(service.execute(context,plans))).allMatch(unit -> unit.state()==FileParseUnitSnapshot.State.SUCCEEDED);
        assertThat(counts.get("short").get()).isEqualTo(2); assertThat(counts.get("long").get()).isEqualTo(3); assertThat(counts.get("success").get()).isOne();
    }

    @Test
    void slowChildConvergenceDefersParentToFutureAndPreservesParentFenceOnEarlyChildResume() {
        var time = new AtomicReference<>(NOW);
        Clock clock = new Clock() {
            public ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(ZoneId zone) { return this; }
            public Instant instant() { return time.get(); }
        };
        var request = org.mockito.Mockito.mock(FileParseRequestSnapshot.class);
        org.mockito.Mockito.when(request.versionNo()).thenReturn(7L);
        var workspace = org.mockito.Mockito.mock(FileParseStageWorkspaceView.class);
        org.mockito.Mockito.when(workspace.request()).thenReturn(request);
        var context = new FileParseProcessorContext(1L,10L,100L,
                FileParseStageCode.EXTRACT,Map.of(),Map.of(),workspace,null,700L);
        var children = List.of(new FileParseUnitPlan("short-child",110L,List.of(111L),500L,"handler","ocr","v1",Map.of(),"a".repeat(64),"parent",FileParseUnitKind.STRATEGY,null),
                new FileParseUnitPlan("slow-child",110L,List.of(112L),500L,"handler","ocr","v1",Map.of(),"a".repeat(64),"parent",FileParseUnitKind.STRATEGY,null));
        var childService = new FileParseUnitExecutionService(repository,(plan,ctx) -> {
            if (plan.unitCode().equals("short-child")) throw new FileParseResourceWait(NOW.plusSeconds(2));
            // Wait for the real SQL defer before advancing the logical clock past the child's retry.
            boolean waiting = false;
            for (int i=0; i<100 && !waiting; i++) {
                waiting = jdbc.queryForObject("select count(*) from file_parse_execution_unit where unit_code='short-child' and state='WAITING_RESOURCE'",Integer.class)==1;
                if (!waiting) try { Thread.sleep(10); } catch (InterruptedException interrupted) { throw new IllegalStateException(interrupted); }
            }
            assertThat(waiting).isTrue(); time.set(NOW.plusSeconds(10));
            return new io.saasforge.fileparsing.core.flow.FileParseUnitExecutionResult.Complete(FileParseProcessorResult.success(Map.of("text","slow success")));
        },JSON,clock,2);
        var parents = new FileParseUnitExecutionService(repository,(plan,ctx) -> {
            childService.execute(ctx,children);
            return new io.saasforge.fileparsing.core.flow.FileParseUnitExecutionResult.Complete(FileParseProcessorResult.success(Map.of()));
        },JSON,clock);
        assertThatThrownBy(() -> parents.execute(context,List.of(plan("parent",110L,List.of(111L,112L),500L,"handler"))))
                .isInstanceOfSatisfying(FileParseResourceWait.class,
                        wait -> assertThat(wait.nextRunAt()).isEqualTo(NOW.plusSeconds(11)));
        var parent = repository.findByRequest(SCOPE).getFirst();
        assertThat(parent.state()).isEqualTo(FileParseUnitSnapshot.State.WAITING_RESOURCE);
        assertThat(parent.nextRunAt()).isEqualTo(NOW.plusSeconds(11));
        assertThat(repository.findAttempts(SCOPE,"parent")).noneMatch(unit -> unit.state()==FileParseUnitSnapshot.State.RUNNING);
        assertThatThrownBy(() -> repository.claim(SCOPE,"short-child",7,NOW.plusSeconds(1),NOW.plusSeconds(30)))
                .isInstanceOf(IllegalStateException.class); // Parent is waiting; a child's wait cannot bypass its active-parent fence.
        jdbc.update("update file_parse_request set status='CANCELLED' where id=100");
        assertThatThrownBy(() -> repository.claim(SCOPE,"parent",7,NOW.plusSeconds(10),NOW.plusSeconds(30)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void resourceDeferralPersistsNoFailureFencesOldCompletionAndHonorsRetryAndCancellation() {
        freeze();
        var first = claim(NOW);
        assertThat(repository.defer(first, NOW.plusSeconds(5), NOW.plusSeconds(1))).isTrue();
        assertThat(jdbc.queryForMap("select state,error_code,retryable,lease_until,failure_kind from file_parse_execution_unit"))
                .containsEntry("state", "WAITING_RESOURCE").containsEntry("retryable", false)
                .containsEntry("lease_until", null).containsEntry("failure_kind", null);
        assertThat(repository.complete(first, payload(), digest(), List.of(), NOW.plusSeconds(2))).isFalse();
        assertThat(repository.findByRequest(SCOPE).getFirst().nextRunAt()).isEqualTo(NOW.plusSeconds(5));
        assertThatThrownBy(() -> repository.claim(SCOPE, "page-1", 8, NOW.plusSeconds(4), NOW.plusSeconds(64)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> repository.claim(SCOPE, "page-1", 7, NOW.plusSeconds(4), NOW.plusSeconds(64)))
                .isInstanceOfSatisfying(FileParseResourceWait.class,
                        wait -> assertThat(wait.nextRunAt()).isEqualTo(NOW.plusSeconds(5)));
        var second = claim(NOW.plusSeconds(5));
        assertThat(second.attempt()).isEqualTo(2);
        assertThat(second.nextRunAt()).isNull();
        assertThat(repository.defer(second, NOW.plusSeconds(10), NOW.plusSeconds(6))).isTrue();
        jdbc.update("update file_parse_request set status='CANCELLED' where id=100");
        assertThatThrownBy(() -> claim(NOW.plusSeconds(10))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void claimSerializesAttemptsAndExpiredLeaseAllowsRetryWithoutStaleOverwrite() {
        freeze();
        var first = claim(NOW);
        assertThat(first.attempt()).isEqualTo(1);
        assertThat(repository.claim(SCOPE, "page-1", 7, NOW.plusSeconds(1), NOW.plusSeconds(90))).isEmpty();
        var second = claim(NOW.plusSeconds(60));
        assertThat(second.attempt()).isEqualTo(2);
        assertThat(repository.complete(first, payload(), digest(), List.of(), NOW.plusSeconds(61))).isFalse();
        assertThat(repository.fail(first, FileParseUnitFailure.standard("OLD", false), NOW.plusSeconds(61))).isFalse();
        assertThat(repository.complete(second, payload(), digest(), List.of(113L), NOW.plusSeconds(61))).isTrue();
        var saved = repository.findByRequest(SCOPE).getFirst();
        assertThat(CanonicalJson.toCanonicalString(saved.result()))
                .isEqualTo("{\"rows\":[{\"amount\":12}],\"source\":\"page-1\"}");
        assertThat(saved.createdArtifactIds()).containsExactly(113L);
        assertThat(saved.resultDigest()).isEqualTo(digest());
        assertThat(repository.claim(SCOPE, "page-1", 7, NOW.plusSeconds(120), NOW.plusSeconds(180))).isEmpty();
    }

    @Test
    void retryableFailureCanRetryAndPermanentFailureCannot() {
        freeze();
        var first = claim(NOW);
        assertThat(repository.fail(first, FileParseUnitFailure.standard("PROVIDER_TIMEOUT", true), NOW)).isTrue();
        assertThat(repository.findByRequest(SCOPE).getFirst().errorCode()).isEqualTo("PROVIDER_TIMEOUT");
        var retry = claim(NOW.plusSeconds(1));
        assertThat(retry.attempt()).isEqualTo(2);
        assertThat(repository.fail(retry, FileParseUnitFailure.standard("UNSUPPORTED", false), NOW.plusSeconds(2))).isTrue();
        assertThat(repository.claim(SCOPE, "page-1", 7, NOW.plusSeconds(3), NOW.plusSeconds(63))).isEmpty();
    }

    @Test
    void parentGenerationAndCancellationFenceAllMutations() {
        freeze();
        var old = claim(NOW);
        jdbc.update("update file_parse_request set version_no = 8 where id = 100");
        assertThatThrownBy(() -> repository.complete(old, payload(), digest(), List.of(), NOW)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> repository.fail(old, FileParseUnitFailure.standard("OLD", true), NOW)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> repository.freeze(SCOPE, plan("page-2", 110L, List.of(112L), 500L, "handler"), 7, NOW)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> repository.claim(SCOPE, "page-1", 7, NOW, NOW.plusSeconds(60))).isInstanceOf(IllegalStateException.class);
        var current = repository.claim(SCOPE, "page-1", 8, NOW, NOW.plusSeconds(60)).orElseThrow();
        assertThat(current.attempt()).isEqualTo(2);
        jdbc.update("update file_parse_request set status = 'CANCELLED' where id = 100");
        assertThatThrownBy(() -> repository.complete(current, payload(), digest(), List.of(), NOW)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> repository.claim(SCOPE, "page-1", 8, NOW, NOW.plusSeconds(60))).isInstanceOf(IllegalStateException.class);
        assertThat(repository.findByRequest(SCOPE).getFirst().state()).isEqualTo(FileParseUnitSnapshot.State.RUNNING);
    }

    @Test
    void wrongAppTenantRequestCannotReadClaimOrFreeze() {
        freeze();
        for (var other : List.of(new FileParseExecutionScope(1L, 20L, 100L), new FileParseExecutionScope(2L, 10L, 100L), new FileParseExecutionScope(1L, 10L, 200L))) {
            assertThat(repository.findByRequest(other)).isEmpty();
            assertThatThrownBy(() -> repository.claim(other, "page-1", 7, NOW, NOW.plusSeconds(60))).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> repository.freeze(other, plan("page-1", 110L, List.of(111L), 500L, "handler"), 7, NOW)).isInstanceOf(IllegalStateException.class);
        }
        var secondApp = new FileParseExecutionScope(1L, 20L, 200L);
        repository.freeze(secondApp, plan("page-1", 210L, List.of(211L), 502L, "handler"), 7, NOW);
        repository.freeze(new FileParseExecutionScope(2L, 10L, 300L), plan("page-1", 310L, List.of(311L), 500L, "handler"), 7, NOW);
        assertThat(repository.findByRequest(SCOPE)).hasSize(1);
        assertThat(repository.findByRequest(secondApp)).hasSize(1);
    }

    @Test
    void sourceArtifactsMustBelongToExactGroupRequestAppAndTenant() {
        for (Long source : List.of(121L, 211L, 311L, 999L)) {
            assertThatThrownBy(() -> repository.freeze(SCOPE, plan("bad", 110L, List.of(source), 500L, "handler"), 7, NOW)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> repository.freeze(SCOPE, plan("bad", 210L, List.of(211L), 500L, "handler"), 7, NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThat(repository.findByRequest(SCOPE)).isEmpty();
    }

    @Test
    void profileMustBePublishedInExactAppWithMatchingHandlerAndFrozenGroupBinding() {
        for (Long profile : List.of(501L, 502L, 503L, 999L)) {
            assertThatThrownBy(() -> repository.freeze(SCOPE, plan("bad", 110L, List.of(111L), profile, "handler"), 7, NOW)).isInstanceOf(IllegalArgumentException.class);
        }
        freeze();
        assertThatThrownBy(() -> repository.freeze(SCOPE, plan("other-page", 110L, List.of(112L), 501L, "other"), 7, NOW)).isInstanceOf(IllegalStateException.class);
        assertThat(repository.findByRequest(SCOPE)).hasSize(1);
    }

    @Test
    void rejectsWrongResultDigestAndForeignOutputArtifactsWithoutLosingLease() {
        freeze();
        var lease = claim(NOW);
        assertThatThrownBy(() -> repository.complete(lease, payload(), "0".repeat(64), List.of(), NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> repository.complete(lease, payload(), digest(), List.of(211L), NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThat(repository.findByRequest(SCOPE).getFirst().state()).isEqualTo(FileParseUnitSnapshot.State.RUNNING);
        assertThat(repository.complete(lease, payload(), digest(), List.of(), NOW)).isTrue();
    }

    @Test
    void migrationRejectsMissingSuccessDigestAndForgedExecutionActors() {
        freeze();
        assertThatThrownBy(() -> jdbc.update("update file_parse_execution_unit set state = 'SUCCEEDED', result_payload = '{}'::jsonb, result_digest = null"))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("update file_parse_execution_unit set executed_by_id = 0"))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("update file_parse_execution_unit set requested_by_id = 0"))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject("select count(*) from pg_constraint where conrelid = 'file_parse_execution_unit'::regclass and contype = 'f'", Long.class)).isZero();
    }

    @Test
    void concurrentClaimsHaveOneWinner() throws Exception {
        freeze();
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var ready = new CountDownLatch(2);
            var go = new CountDownLatch(1);
            java.util.concurrent.Callable<Boolean> task = () -> {
                ready.countDown();
                if (!go.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("claim barrier timeout");
                return repository.claim(SCOPE, "page-1", 7, NOW, NOW.plusSeconds(60)).isPresent();
            };
            var first = executor.submit(task);
            var second = executor.submit(task);
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            assertThat(List.of(first.get(10, TimeUnit.SECONDS),
                    second.get(10, TimeUnit.SECONDS))).containsExactlyInAnyOrder(true, false);
        }
        assertThat(repository.findByRequest(SCOPE).getFirst().attempt()).isEqualTo(1);
    }

    @Test
    void preciseNumericPlanAndResultSurviveJsonbWithoutChangingDigests() {
        var original = new FileParseUnitPlan("decimal", 110L, List.of(111L), 500L, "handler", "ocr", "v1",
                Map.of("amount", new java.math.BigDecimal("1234567890123456789.1234567890123456789")), "a".repeat(64), null, FileParseUnitKind.ROOT, null);
        repository.freeze(SCOPE, original, 7, NOW);
        var saved = repository.findByRequest(SCOPE).getFirst();
        assertThat(saved.plan().parameters().get("amount").toString()).isEqualTo("1234567890123456789.1234567890123456789");
        var lease = repository.claim(SCOPE, "decimal", 7, NOW, NOW.plusSeconds(60)).orElseThrow();
        var result = io.saasforge.common.json.JsonContractSupport.strictMapper()
                .readTree("{\"amount\":1234567890123456789.1234567890123456789}");
        assertThat(repository.complete(lease, result, CanonicalJson.sha256Hex(result), List.of(), NOW)).isTrue();
        assertThat(repository.findByRequest(SCOPE).getFirst().result().get("amount").decimalValue())
                .isEqualByComparingTo("1234567890123456789.1234567890123456789");
    }

    @Test
    void corruptedStoredResultCannotBeReusedAndCancelledUnitCannotRun() {
        freeze();
        var lease = claim(NOW);
        assertThat(repository.complete(lease, payload(), digest(), List.of(), NOW)).isTrue();
        jdbc.update("update file_parse_execution_unit set result_payload = '{\"corrupted\":true}'::jsonb");
        assertThatThrownBy(() -> repository.findByRequest(SCOPE)).isInstanceOf(IllegalStateException.class);
        jdbc.update("update file_parse_execution_unit set result_payload = null, result_digest = null, state = 'CANCELLED'");
        assertThat(repository.claim(SCOPE, "page-1", 7, NOW, NOW.plusSeconds(60))).isEmpty();
    }

    @Test
    void deterministicReadsRejectCorruptedPlanIdentityOrPayloadDigest() {
        repository.freeze(SCOPE, plan("z", 110L, List.of(111L), 500L, "handler"), 7, NOW);
        repository.freeze(SCOPE, plan("a", 110L, List.of(112L), 500L, "handler"), 7, NOW);
        assertThat(repository.findByRequest(SCOPE)).extracting(unit -> unit.plan().unitCode()).containsExactly("a", "z");
        jdbc.update("update file_parse_execution_unit set group_id = 120 where unit_code = 'a'");
        assertThatThrownBy(() -> repository.findByRequest(SCOPE)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void profileBindingProjectionReadsOnlyScopedRelationalColumnsAndNeverParsesResultPayload() {
        freeze();
        repository.freeze(SCOPE, plan("page-2", 110L, List.of(112L), 500L, "handler"), 7, NOW);
        var lease = claim(NOW);
        assertThat(repository.complete(lease, payload(), digest(), List.of(), NOW)).isTrue();
        jdbc.update("update file_parse_execution_unit set result_payload = '{\"corrupted\":true}'::jsonb where unit_code = 'page-1'");
        PREPARED_SQL.set(null);
        assertThat(repository.findProfileBindings(SCOPE))
                .containsExactly(new FileParseUnitProfileBinding(SCOPE, 110L, 500L, "handler"));
        assertThat(PREPARED_SQL.get().toLowerCase(java.util.Locale.ROOT))
                .contains("tenant_id", "source_app_id", "request_id", "group_id", "profile_version_id", "business_handler_code")
                .doesNotContain("result_payload", "result_digest", "plan_snapshot", "source_artifact_ids", "created_artifact_ids");
        assertThatThrownBy(() -> repository.findByRequest(SCOPE))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("result digest");
        for (var other : List.of(new FileParseExecutionScope(1L, 20L, 100L),
                new FileParseExecutionScope(2L, 10L, 100L), new FileParseExecutionScope(1L, 10L, 200L))) {
            assertThat(repository.findProfileBindings(other)).isEmpty();
        }
    }

    @Intercepts(@Signature(type = StatementHandler.class, method = "prepare", args = {Connection.class, Integer.class}))
    private static final class SqlCapture implements Interceptor {
        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            PREPARES.incrementAndGet();
            PREPARED_SQL.set(((StatementHandler) invocation.getTarget()).getBoundSql().getSql());
            return invocation.proceed();
        }
    }

    private void freeze() { assertThat(repository.freeze(SCOPE, plan("page-1", 110L, List.of(111L), 500L, "handler"), 7, NOW)).isNotNull(); }
    private FileParseUnitSnapshot claim(Instant now) { return repository.claim(SCOPE, "page-1", 7, now, now.plusSeconds(60)).orElseThrow(); }
    private static FileParseUnitPlan plan(String code, Long group, List<Long> sources, Long profile, String handler) {
        return new FileParseUnitPlan(code, group, sources, profile, handler, "ocr", "v1",
                Map.of("nested", Map.of("preserve", true), "threshold", 12), "a".repeat(64), null, FileParseUnitKind.ROOT, null);
    }
    private static JsonNode payload() { return JSON.readTree("{\"rows\":[{\"amount\":12}],\"source\":\"page-1\"}"); }
    private static String digest() { return CanonicalJson.sha256Hex(payload()); }
}

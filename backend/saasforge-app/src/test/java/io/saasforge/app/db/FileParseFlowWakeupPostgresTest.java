package io.saasforge.app.db;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import io.saasforge.asynctask.adapter.persistence.mybatis.job.AsyncJobMapper;
import io.saasforge.asynctask.adapter.trigger.CompositeAsyncJobTrigger;
import io.saasforge.asynctask.adapter.trigger.SpringTransactionAwareAsyncJobTrigger;
import io.saasforge.asynctask.adapter.persistence.mybatis.job.MybatisAsyncJobDeletion;
import io.saasforge.asynctask.adapter.persistence.mybatis.job.MybatisPlusAsyncJobRepository;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobScheduler;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.expression.port.ExpressionCompiler;
import io.saasforge.expression.port.ExpressionEvaluator;
import io.saasforge.expression.registry.ExpressionEngineRegistry;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.fileparsing.adapter.asynctask.FileParseFlowNodeAsyncJobHandler;
import io.saasforge.fileparsing.adapter.asynctask.FileParseFlowNodeJobSubmission;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseStageReceiptMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParsingEntityConverter;
import io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseStageReceiptRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowRunMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowNodeMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowAttemptMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowDecisionMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowItemMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowDependencyMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowRunRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowNodeRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowAttemptRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowRuntimeRepository;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowExpressionAdapter;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowAdvanceResult;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowExecutionService;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNodeExecutionService;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowReducer;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowLimits;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowAdmission;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowExecutionWindow;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowInputSnapshot;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.FileParseFlowReceiptFence;
import io.saasforge.fileparsing.port.FileParseStageOutput;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowToolInvocationPort;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import org.apache.ibatis.mapping.Environment;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** Real Scheduler/Worker and SQL; notifications are recorded without execution to exercise scanner recovery. */
@Testcontainers
class FileParseFlowWakeupPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String HASH = "a".repeat(64);
    static final FileParseFlowScope SCOPE = new FileParseFlowScope(7L, 10L);
    static final Instant START = Instant.parse("2026-10-30T00:00:00Z");
    static final Instant DEADLINE = START.plusSeconds(600);
    static final String EMPTY = "{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}";
    static JdbcTemplate jdbc;
    static DataSourceTransactionManager manager;
    static SqlSessionTemplate sql;
    final MutableClock clock = new MutableClock();
    final AtomicLong ids = new AtomicLong(10000);

    @BeforeAll static void initialize() {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
        jdbc = new JdbcTemplate(source);
        manager = new DataSourceTransactionManager(source);
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.setEnvironment(new Environment("flow-wakeup", new SpringManagedTransactionFactory(), source));
        for (Class<?> mapper : List.of(AsyncJobMapper.class, FileParseStageReceiptMapper.class, FileParseFlowRunMapper.class,
                FileParseFlowNodeMapper.class, FileParseFlowAttemptMapper.class, FileParseFlowDecisionMapper.class,
                FileParseFlowItemMapper.class, FileParseFlowDependencyMapper.class)) configuration.addMapper(mapper);
        sql = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(configuration));
    }
    @BeforeEach void seed() {
        jdbc.execute("truncate file_parse_flow_dependency,file_parse_flow_item,file_parse_flow_decision,file_parse_flow_attempt,file_parse_flow_node,file_parse_flow_run,file_parse_request,file_parse_stage_receipt,file_parse_profile_version,async_job");
        jdbc.update("""
                insert into file_parse_profile_version(id,app_id,profile_id,version_no,business_handler_code,status,input_policy,stage_config,output_schema,quality_policy,review_policy,retention_policy,content_hash,created_at,created_by_type,created_by_id,updated_at,updated_by_type,updated_by_id,published_at,published_by_type,published_by_id,row_version_no,published_display_name)
                values (500,10,499,1,'handler','PUBLISHED','{}','[]','{}','{}','{}','{}',?,?,'SYS_USER',8,?,'SYS_USER',8,?,'SYS_USER',8,0,'Wakeup fixture')
                """, HASH, at(START), at(START), at(START));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void schedulerRecoversWithoutHooksAndThreeParentTicksPreserveTheRunningChild(boolean cancelAfterTicks) throws Exception {
        var entered = new CountDownLatch(1);
        var released = new CountDownLatch(1);
        var calls = new AtomicInteger();
        var harness = harness(new Tool(input -> {
            calls.incrementAndGet(); entered.countDown();
            try { assertThat(released.await(20, TimeUnit.SECONDS)).isTrue(); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted); }
            return FileParseToolResult.success(JSON.readTree("{}"));
        }));
        assertThat(harness.scheduler.runDueJobs(1)).isEqualTo(1);
        Long child = jdbc.queryForObject("select current_job_id from file_parse_flow_node where kind='TOOL'", Long.class);
        assertThat(harness.parent.triggerMode()).isEqualTo(AsyncJobTriggerMode.SCHEDULED);
        assertThat(harness.jobs.findById(7L, child).orElseThrow().triggerMode()).isEqualTo(AsyncJobTriggerMode.THREAD);
        assertThat(harness.threadHints).containsExactly(child);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var running = executor.submit(() -> harness.worker.runById(child));
            try {
                assertThat(entered.await(20, TimeUnit.SECONDS)).isTrue();
                for (int tick = 0; tick < 3; tick++) {
                    clock.advance(); assertThat(harness.scheduler.runDueJobs(1)).isEqualTo(1);
                }
                assertThat(harness.jobs.findById(7L, harness.parent.jobId()).orElseThrow().attempts()).isEqualTo(4);
                assertThat(jdbc.queryForObject("select version_no from file_parse_request where id=100", Long.class)).isEqualTo(7);
                assertThat(jdbc.queryForObject("select generation from file_parse_flow_run", Long.class)).isEqualTo(1);
                assertThat(jdbc.queryForObject("select count(*) from file_parse_stage_receipt", Integer.class)).isEqualTo(1);
                assertThat(jdbc.queryForObject("select attempts-retry_baseline_attempt from async_job where job_id=?", Integer.class, harness.parent.jobId())).isZero();
                assertThat(jdbc.queryForObject("select status from async_job where job_id=?", String.class, child)).isEqualTo("RUNNING");
                if (cancelAfterTicks) {
                    var current = harness.jobs.findById(7L,harness.parent.jobId()).orElseThrow();
                    long version = current.versionNo();
                    current.requestCancellation(clock.instant());
                    assertThat(harness.jobs.updateIfVersionMatches(current,version)).isTrue();
                }
            } finally { released.countDown(); }
            assertThat(running.get(20, TimeUnit.SECONDS)).isTrue();
        }
        if (cancelAfterTicks) {
            assertThat(harness.jobs.findById(7L,harness.parent.jobId()).orElseThrow().status()).isEqualTo(AsyncJobStatus.CANCELLED);
            assertThat(jdbc.queryForObject("select accepted_attempt_id from file_parse_flow_node where kind='TOOL'",Long.class)).isNull();
            assertThat(jdbc.queryForObject("select outcome from file_parse_flow_attempt",String.class)).isEqualTo("RUNNING");
            assertThat(calls).hasValue(1);
            return;
        }
        clock.advance(); assertThat(harness.scheduler.runDueJobs(1)).isEqualTo(1);
        assertThat(harness.jobs.findById(7L, harness.parent.jobId()).orElseThrow().status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
        assertThat(jdbc.queryForObject("select status from file_parse_stage_receipt where id=400", String.class)).isEqualTo("SUCCEEDED");
        assertThat(jdbc.queryForObject("select pending_flow_nodes from file_parse_stage_receipt where id=400", Boolean.class)).isFalse();
        assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_attempt", Integer.class)).isEqualTo(1);
        assertThat(calls).hasValue(1);
    }

    @Test void invalidToolOutputIsAcceptedAsAHardFailureInsteadOfLeavingARunningNode() {
        var harness = harness(new Tool(input -> FileParseToolResult.success(JSON.readTree("{\"unexpected\":true}"))));
        assertThat(harness.scheduler.runDueJobs(2)).isEqualTo(2);
        assertThat(harness.threadHints).hasSize(1);
        clock.advance(); harness.scheduler.runDueJobs(1);
        assertThat(jdbc.queryForObject("select state from file_parse_flow_node where kind='TOOL'", String.class)).isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("select outcome from file_parse_flow_attempt", String.class)).isEqualTo("KNOWN_FAILED");
        assertThat(harness.jobs.findById(7L, harness.parent.jobId()).orElseThrow().status()).isEqualTo(AsyncJobStatus.FAILED);
    }

    private Harness harness(FileParseTool tool) {
        var mapper = sql.getMapper(AsyncJobMapper.class);
        var jobs = new MybatisPlusAsyncJobRepository(mapper, JSON, new MybatisAsyncJobDeletion(mapper, manager, List.of()));
        var threadHints = new ArrayList<Long>();
        var thread = new AsyncJobTrigger() {
            @Override public boolean supports(AsyncJobTriggerMode mode) { return mode == AsyncJobTriggerMode.THREAD; }
            @Override public void trigger(AsyncJob job) {
                requireSupported(job.triggerMode());
                threadHints.add(job.jobId());
            }
        };
        var trigger = new SpringTransactionAwareAsyncJobTrigger(
                new CompositeAsyncJobTrigger(List.of(AsyncJobTrigger.scheduled(), thread)));
        var submission = new AsyncJobService(jobs, ids::incrementAndGet, clock, trigger);
        var parent = submission.submit(new SubmitAsyncJobCommand(7L,10L,"flow-coordinator-test","FILE_PARSE","100",Map.of(),1,"parent",AsyncJobTriggerMode.SCHEDULED,0,Duration.ofSeconds(600)));
        jdbc.update("""
                insert into file_parse_request(id,tenant_id,source_app_id,profile_id,profile_version_id,profile_code,business_handler_code,input_file_code,input_digest,biz_type,biz_id,async_job_id,idempotency_key,status,requested_by_type,requested_by_id,created_at,version_no,current_stage_code)
                values (100,7,10,499,500,'profile','handler','synthetic-file',?,'TEST','fixture',?,'request','PROCESSING','SYS_USER',8,?,7,'EXTRACT')
                """,HASH,parent.jobId(),at(START));
        jdbc.update("""
                insert into file_parse_stage_receipt(id,tenant_id,source_app_id,request_id,async_job_id,stage_code,stage_order,processor_code,processor_version,stage_attempt,job_attempt,stage_idempotency_key,execution_target,status,input_digest,input_artifact_refs,output_artifact_refs,safe_metrics,retryable,created_at,version_no,request_generation)
                values (400,7,10,100,?,'EXTRACT',7,'flow.extract','1',1,1,?,'IN_PROCESS','PREPARED',?,'{}','{}','{}',false,?,0,7)
                """,parent.jobId(),HASH,HASH,at(START));
        var store = new FileParseFlowPersistenceSupport(jdbc,new TransactionTemplate(manager),JSON,ids::incrementAndGet,clock,
                sql.getMapper(FileParseFlowRunMapper.class),sql.getMapper(FileParseFlowNodeMapper.class),sql.getMapper(FileParseFlowAttemptMapper.class),
                sql.getMapper(FileParseFlowDecisionMapper.class),sql.getMapper(FileParseFlowItemMapper.class),sql.getMapper(FileParseFlowDependencyMapper.class));
        var runs = new MybatisFileParseFlowRunRepository(store);
        var nodes = new MybatisFileParseFlowNodeRepository(store);
        var attempts = new MybatisFileParseFlowAttemptRepository(store);
        var runtime = new MybatisFileParseFlowRuntimeRepository(store,new FileParseFlowNodeJobSubmission(submission,clock),
                (run,node,source) -> { throw new AssertionError("no manifest"); },(run,attempt,result) -> null);
        var expressions = new FileParseFlowExpressionAdapter(mock(ExpressionCompiler.class),mock(ExpressionEvaluator.class),ExpressionEngineRegistry.from(List.of()));
        var registry = new FileParseToolRegistry(List.of(tool));
        var schema = new FileParseFlowPortSchema(JSON.readTree(EMPTY));
        var definition = FileParseFlowDefinition.parse("{\"schemaVersion\":\"file-parse-tool-flow/v1\",\"body\":{\"type\":\"TOOL\",\"id\":\"inspect\",\"tool\":{\"code\":\"test.inspect\",\"version\":\"1\"},\"inputs\":{},\"parameters\":{},\"retry\":{\"maxAttempts\":1}}}");
        var plan = new FileParseFlowCompiler(registry,expressions).compile(new FileParseFlowCompileRequest(definition,FileParseStageCode.EXTRACT,schema,ExpressionScopeKey.app(10L),"profile:500",1L,FileParseFlowLimits.defaults(),FileParseFlowCompileRequest.Mode.PUBLISH));
        FileParseFlowPlanResolver resolver = run -> new FileParseFlowPlanResolver.Resolved(plan,false,false);
        var recovery = new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeRecoveryService(
                new io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowRecoveryRepository(store),resolver,registry,
                (candidate,preparation) -> {throw new IllegalStateException("PURE fixture has no native source");});
        var service = new FileParseFlowExecutionService(runs,runtime,resolver,expressions,new FileParseFlowReducer(),clock,recovery);
        var ref = service.open(new FileParseFlowAdmission(new FileParseFlowOwner.StageOwner(SCOPE,100L,FileParseStageCode.EXTRACT),plan,
                new FileParseFlowInputSnapshot(new FileParseFlowRuntimeRecords.DefinitionReference(FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE,500L,null,null),new FileParseFlowRuntimeRecords.Payload(JSON.readTree("{}"),262144)),
                new FileParseFlowExecutionWindow(7,parent.jobId(),400L,1,DEADLINE,null,null,"async-job:"+parent.jobId())));
        var receipts = new MybatisFileParseStageReceiptRepository(sql.getMapper(FileParseStageReceiptMapper.class),new FileParsingEntityConverter(JSON));
        AsyncJobHandler coordinator = new AsyncJobHandler() {
            @Override public String jobType() { return "flow-coordinator-test"; }
            @Override public AsyncJobResult handle(AsyncJob job) {
                var result = service.advance(ref,new FlowExecutionAuthority(7,1,parent.jobId(),1,DEADLINE,job.jobId(),job.attempts(),null,null,HASH,HASH,DEADLINE));
                var receipt = receipts.findById(7L,10L,400L).orElseThrow();
                var fence = new FileParseFlowReceiptFence(receipt,job.attempts());
                if (result instanceof FileParseFlowAdvanceResult.Pending pending) {
                    assertThat(receipts.deferFlowNodes(fence,List.of(ref),pending.nextRunAt(),pending.reason(),clock.instant())).isTrue();
                    assertThat(receipts.findOpenFlow(7L,20L,100L,parent.jobId(),FileParseStageCode.EXTRACT)).isEmpty();
                    return AsyncJobResult.rescheduleAtPreservingRetryBudget(pending.nextRunAt(),Map.of());
                }
                if (result instanceof FileParseFlowAdvanceResult.Complete complete) {
                    String body = complete.output().json().toString();
                    receipts.saveFlowStageOutput(fence,new FileParseStageOutput(body,CanonicalJson.sha256Hex(complete.output().json()),"fixture/v1",Map.of(),7,1),clock.instant());
                    assertThat(receipts.completeFlowNodes(fence,FileParseStageReceiptStatus.SUCCEEDED,HASH,Map.of(),Map.of(),null,false,clock.instant())).isTrue();
                    return AsyncJobResult.success(Map.of());
                }
                return AsyncJobResult.permanentFailure("FLOW_FAILED");
            }
        };
        var child = new FileParseFlowNodeAsyncJobHandler(new FileParseFlowNodeExecutionService(runs,nodes,attempts,runtime,resolver,registry,FileParseFlowToolInvocationPort.pure(),clock,recovery));
        var worker = new AsyncJobWorker(jobs,List.of(coordinator,child),clock,Duration.ofSeconds(1));
        return new Harness(jobs,parent,worker,new AsyncJobScheduler(worker),ref,threadHints);
    }
    record Harness(MybatisPlusAsyncJobRepository jobs,AsyncJob parent,AsyncJobWorker worker,AsyncJobScheduler scheduler,FileParseFlowRunRef ref,List<Long> threadHints) { }
    record Tool(java.util.function.Function<FileParseToolInput,FileParseToolResult> body) implements FileParseTool {
        @Override public FileParseToolDescriptor descriptor() {
            return new FileParseToolDescriptor("test.inspect","1",HASH,Set.of(FileParseStageCode.EXTRACT),Set.of(FileParseExecutionTarget.IN_PROCESS),
                    JSON.readTree(EMPTY),JSON.readTree(EMPTY),JSON.readTree(EMPTY),FileParseToolDescriptor.EffectClass.PURE,
                    FileParseToolDescriptor.ResourceLimits.defaults(),Set.of(),FileParseToolDescriptor.ReplayContract.PURE_RECOMPUTE,Set.of(),Set.of(),"pure-value/v1",new FileParseToolDescriptor.RetryContract(Set.of(),1,false,false),Set.of());
        }
        @Override public FileParseToolResult execute(FileParseToolInput input,FileParseToolExecutionContext context) { return body.apply(input); }
    }
    static Timestamp at(Instant value) { return Timestamp.from(value); }
    static final class MutableClock extends Clock {
        private final AtomicReference<Instant> now = new AtomicReference<>(START);
        void advance() { now.updateAndGet(value -> value.plusSeconds(2)); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now.get(); }
    }
}

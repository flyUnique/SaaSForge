package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowBudgetService;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowLimits;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowExecutionWindow;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowInputSnapshot;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.apache.ibatis.mapping.Environment;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

@Testcontainers
abstract class FileParseFlowPostgresSupport {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final Instant NOW = Instant.parse("2026-10-30T00:00:00Z");
    static final Instant DEADLINE = NOW.plusSeconds(600);
    static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    static final FileParseFlowScope SCOPE = new FileParseFlowScope(7L, 10L);
    static final String HASH = "a".repeat(64);
    static final AtomicLong IDS = new AtomicLong(10000);
    private static PooledDataSource source;
    static JdbcTemplate jdbc;
    static TransactionTemplate tx;
    static FileParseFlowPersistenceSupport store;
    static MybatisFileParseFlowRunRepository runs;
    static MybatisFileParseFlowNodeRepository nodes;
    static MybatisFileParseFlowAttemptRepository attempts;
    static MybatisFileParseFlowDecisionRepository decisions;
    static MybatisFileParseFlowItemRepository items;
    static MybatisFileParseFlowDependencyRepository dependencies;
    static FileParseFlowBudgetService budgets;
    static SqlSessionTemplate sql;

    @BeforeAll static void initialize() throws Exception {
        source = new PooledDataSource("org.postgresql.Driver", DATABASE.getJdbcUrl(),
                DATABASE.getUsername(), DATABASE.getPassword());
        // Keep short repository calls on a bounded set of physical forwarded connections.
        source.setPoolMaximumActiveConnections(8);
        source.setPoolMaximumIdleConnections(5);
        PlatformSchemaFixture.initialize(source);
        PlatformSchemaFixture.seedScope(source,10,7);PlatformSchemaFixture.seedScope(source,20,7);PlatformSchemaFixture.seedScope(source,10,8);
        jdbc = new JdbcTemplate(source); tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        var configuration = new MybatisConfiguration(); configuration.setMapUnderscoreToCamelCase(true);
        configuration.setEnvironment(new Environment("flow-test", new SpringManagedTransactionFactory(), source));
        for (Class<?> mapper : List.of(FileParseFlowRunMapper.class, FileParseFlowNodeMapper.class, FileParseFlowAttemptMapper.class,
                FileParseFlowDecisionMapper.class, FileParseFlowItemMapper.class, FileParseFlowDependencyMapper.class,
                io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseExecutionUnitMapper.class)) configuration.addMapper(mapper);
        sql = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(configuration));
        store = new FileParseFlowPersistenceSupport(jdbc, tx, JSON, IDS::incrementAndGet, CLOCK,
                sql.getMapper(FileParseFlowRunMapper.class), sql.getMapper(FileParseFlowNodeMapper.class),
                sql.getMapper(FileParseFlowAttemptMapper.class), sql.getMapper(FileParseFlowDecisionMapper.class),
                sql.getMapper(FileParseFlowItemMapper.class), sql.getMapper(FileParseFlowDependencyMapper.class));
        runs = new MybatisFileParseFlowRunRepository(store); nodes = new MybatisFileParseFlowNodeRepository(store);
        attempts = new MybatisFileParseFlowAttemptRepository(store); decisions = new MybatisFileParseFlowDecisionRepository(store);
        items = new MybatisFileParseFlowItemRepository(store); dependencies = new MybatisFileParseFlowDependencyRepository(store);
        budgets = new FileParseFlowBudgetService(runs);
    }
    @AfterAll static void closeTestConnections() {
        if (source != null) { source.forceCloseAll(); }
    }

    @BeforeEach void seed() {
        jdbc.execute("truncate file_parse_flow_dependency,file_parse_flow_item,file_parse_flow_decision,file_parse_flow_attempt,file_parse_flow_node,file_parse_flow_run,file_parse_request,file_parse_stage_receipt,file_parse_execution_unit,file_parse_debug_run_case,file_parse_debug_run,file_parse_profile_version,async_job");
        for (long[] scope : List.of(new long[]{7,10,100,500,900},new long[]{7,20,200,600,910},new long[]{8,10,300,650,920})) {
            long tenant=scope[0],app=scope[1],request=scope[2],profile=scope[3],job=scope[4];
            jdbc.update("""
                    insert into file_parse_profile_version(id,app_id,profile_id,version_no,business_handler_code,status,input_policy,stage_config,output_schema,quality_policy,review_policy,retention_policy,content_hash,created_at,created_by_type,created_by_id,updated_at,updated_by_type,updated_by_id,published_at,published_by_type,published_by_id,row_version_no,published_display_name)
                    values (?,?,?,1,'handler','PUBLISHED','{}','[]','{}','{}','{}','{"intermediateDays":1}',?,?,'SYS_USER',8,?,'SYS_USER',8,?,'SYS_USER',8,0,'Flow repository fixture')
                    """,profile,app,profile-1,HASH,at(NOW),at(NOW),at(NOW));
            job(job,tenant,app,"RUNNING",1);
            jdbc.update("""
                    insert into file_parse_request(id,tenant_id,source_app_id,profile_id,profile_version_id,profile_code,business_handler_code,input_file_code,input_digest,biz_type,biz_id,async_job_id,idempotency_key,status,requested_by_type,requested_by_id,created_at,version_no,current_stage_code)
                    values (?,?,?, ?,?,'profile','handler','synthetic-file',?,'TEST','fixture',?,?,'PROCESSING','SYS_USER',8,?,7,'EXTRACT')
                    """,request,tenant,app,profile-1,profile,HASH,job,"flow-test-"+request,at(NOW));
            jdbc.update("""
                    insert into file_parse_stage_receipt(id,tenant_id,source_app_id,request_id,async_job_id,stage_code,stage_order,processor_code,processor_version,stage_attempt,job_attempt,stage_idempotency_key,execution_target,status,input_digest,input_artifact_refs,output_artifact_refs,safe_metrics,retryable,created_at,version_no,request_generation)
                    values (?,?,?, ?,?,'EXTRACT',7,'flow.extract','1',1,1,?,'IN_PROCESS','PREPARED',?,'[]','[]','{}',false,?,0,7)
                    """,request+300,tenant,app,request,job,HASH,HASH,at(NOW));
        }
        job(901,7,10,"RUNNING",1); job(902,7,10,"RUNNING",1);
        job(970,7,10,"RUNNING",1);
        String frozen="{\"baseline\":{},\"candidate\":{}}";
        jdbc.update("""
                insert into file_parse_debug_run(id,tenant_id,source_app_id,mode,state,idempotency_key,frozen_digest,frozen_definition,requested_by,async_job_id,execution_ref,reuse_depth,generation,case_count,created_at,deadline,retention_seconds)
                values (700,7,10,'PARSE_COMPARE','RUNNING','debug-flow',?,?::jsonb,8,970,'async-job:970',0,3,1,?,?,2592000)
                """,CanonicalJson.sha256Hex(JSON.readTree(frozen)),frozen,at(NOW),at(DEADLINE));
        jdbc.update("""
                insert into file_parse_debug_run_case(id,tenant_id,source_app_id,run_id,case_order,revision_id,state,attempt,lease_token,lease_until,native_job_attempt)
                values (710,7,10,700,0,720,'RUNNING',1,'case-token',?,1)
                """,at(NOW.plusSeconds(60)));
    }
    static void job(long id,long tenant,long app,String status,int attempt) {
        jdbc.update("""
                insert into async_job(job_id,tenant_id,source_app_id,execution_scope,job_type,biz_type,biz_id,trigger_mode,status,max_attempts,attempts,next_run_at,timeout_at,created_at,updated_at,requested_by_type,requested_by_id)
                values (?,?,?,'APP','file-parse-flow','FLOW',?,'THREAD',?,3,?,?,?,?,?,'SYSTEM',null)
                """,id,tenant,app,""+id,status,attempt,at(NOW),at(DEADLINE),at(NOW),at(NOW));
    }
    static Timestamp at(Instant time) { return Timestamp.from(time); }
    static FileParseFlowOwner.StageOwner owner() { return new FileParseFlowOwner.StageOwner(SCOPE,100L,FileParseStageCode.EXTRACT); }
    static FileParseFlowPlan plan() {
        var definition=FileParseFlowDefinition.parse("{\"schemaVersion\":\"file-parse-tool-flow/v1\",\"body\":{\"type\":\"TOOL\",\"id\":\"extract\",\"tool\":{\"code\":\"test.extract\",\"version\":\"1\"},\"inputs\":{},\"parameters\":{},\"retry\":{\"maxAttempts\":3}}}");
        var schema=new FileParseFlowPortSchema(JSON.readTree("{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}"));
        return new FileParseFlowPlan("1",definition,FileParseStageCode.EXTRACT,schema,Map.of("body",schema),Map.of(),List.of(),FileParseFlowLimits.defaults(),new FileParseFlowPlan.Cost(1,1,3,0,262144),HASH);
    }
    static FileParseFlowInputSnapshot input() {
        return new FileParseFlowInputSnapshot(new FileParseFlowRuntimeRecords.DefinitionReference(FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE,500L,null,null),new FileParseFlowRuntimeRecords.Payload(JSON.readTree("{}"),262144));
    }
    static FileParseFlowExecutionWindow window() { return new FileParseFlowExecutionWindow(7,900L,400L,1,DEADLINE,null,null,"async-job:900"); }
    static FileParseFlowRuntimeRecords.FlowRunSnapshot freeze() { return runs.freeze(owner(),plan(),input(),window()); }
    static FlowNodeRef ready(FileParseFlowRuntimeRecords.FlowRunSnapshot run) {
        var ref=new FileParseFlowRunRef(SCOPE,run.id());
        var node=nodes.activate(ref,"body",HASH,null,null,null,plan().definition().body().kind(),901L,"async-job:900");
        return new FlowNodeRef(ref,node.id());
    }
    static FlowExecutionAuthority authority() { return new FlowExecutionAuthority(7,1,900L,1,DEADLINE,901L,1,null,null,HASH,HASH,NOW.plusSeconds(60)); }
    static JsonNode object(int number) { return JSON.valueToTree(Map.of("number",number)); }
    static io.saasforge.fileparsing.adapter.toolflow.owner.ProductionFlowArtifactAdapter productionArtifactAdapter(io.saasforge.fileparsing.port.FileParseArtifactPort files) {
        var configuration=sql.getConfiguration();
        for(var type:List.of(io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseArtifactMapper.class,
                io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseArtifactRelationMapper.class,io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseInputItemMapper.class))
            if(!configuration.hasMapper(type))configuration.addMapper(type);
        var converter=new io.saasforge.fileparsing.adapter.persistence.mybatis.FileParsingEntityConverter(JSON);
        var artifacts=new io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseArtifactRepository(sql.getMapper(io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseArtifactMapper.class),converter);
        var relations=new io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseArtifactRelationRepository(sql.getMapper(io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseArtifactRelationMapper.class),sql.getMapper(io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseArtifactMapper.class),converter);
        var inputs=new io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseInputItemRepository(sql.getMapper(io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseInputItemMapper.class),converter);
        var workspace=new io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspaceWriter(artifacts,relations,inputs,
                org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseGroupRepository.class),org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseCandidateItemRepository.class),
                org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseIssueRepository.class),org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseCheckpointRepository.class),IDS::incrementAndGet,CLOCK);
        return new io.saasforge.fileparsing.adapter.toolflow.owner.ProductionFlowArtifactAdapter(new MybatisFileParseFlowArtifactAuthority(store),preprocessRepository(),artifacts,files,workspace);
    }
    static io.saasforge.fileparsing.adapter.persistence.mybatis.preprocess.MybatisFileParseFlowPreprocessRepository preprocessRepository() {
        var type=io.saasforge.fileparsing.adapter.persistence.mybatis.preprocess.FileParsePreprocessMapper.class;
        if(!sql.getConfiguration().hasMapper(type))sql.getConfiguration().addMapper(type);
        var ordinary=new io.saasforge.fileparsing.adapter.persistence.mybatis.preprocess.MybatisFileParsePreprocessUnitRepository(sql.getMapper(type),JSON,IDS::incrementAndGet);
        return new io.saasforge.fileparsing.adapter.persistence.mybatis.preprocess.MybatisFileParseFlowPreprocessRepository(jdbc,tx,JSON,IDS::incrementAndGet,CLOCK,new MybatisFileParseFlowArtifactAuthority(store),ordinary);
    }

}

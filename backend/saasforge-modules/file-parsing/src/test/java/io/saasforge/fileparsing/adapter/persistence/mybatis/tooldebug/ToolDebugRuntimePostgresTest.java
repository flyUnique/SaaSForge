package io.saasforge.fileparsing.adapter.persistence.mybatis.tooldebug;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import io.saasforge.asynctask.adapter.persistence.mybatis.job.AsyncJobMapper;
import io.saasforge.asynctask.adapter.persistence.mybatis.job.MybatisAsyncJobDeletion;
import io.saasforge.asynctask.adapter.persistence.mybatis.job.MybatisPlusAsyncJobRepository;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.file.adapter.persistence.mybatis.FileAssetMapper;
import io.saasforge.file.adapter.persistence.mybatis.FileBindingMapper;
import io.saasforge.file.adapter.persistence.mybatis.MybatisPlusFileRepository;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileProperties;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.fileparsing.adapter.asynctask.ToolDebugAsyncJobHandler;
import io.saasforge.fileparsing.adapter.file.ToolDebugFileAdapter;
import io.saasforge.fileparsing.adapter.file.ToolDebugFileMutationGuard;
import io.saasforge.fileparsing.adapter.file.ToolDebugStagingCleanup;
import io.saasforge.fileparsing.application.tooldebug.ToolDebugAuthorization;
import io.saasforge.fileparsing.application.tooldebug.ToolDebugRetentionService;
import io.saasforge.fileparsing.application.tooldebug.ToolDebugService;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.State;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugScope;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugContext;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugOperation;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugOperationRegistry;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.apache.ibatis.mapping.Environment;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Real PostgreSQL, File and AsyncJob lifecycle; only object storage and the explicit test Tool are controlled. */
@Testcontainers(disabledWithoutDocker = true)
class ToolDebugRuntimePostgresTest {
    @Container static final PostgreSQLContainer DATABASE=new PostgreSQLContainer("postgres:18-alpine");
    static final tools.jackson.databind.ObjectMapper JSON=io.saasforge.common.json.JsonContractSupport.strictMapper();
    static JdbcTemplate jdbc;static TransactionTemplate tx;static SqlSessionTemplate sql;
    final MutableClock clock=new MutableClock();final AtomicLong ids=new AtomicLong(1000);final AtomicInteger calls=new AtomicInteger();final AtomicInteger dispatches=new AtomicInteger();final AtomicInteger reconciliations=new AtomicInteger();
    final java.util.concurrent.atomic.AtomicReference<ToolDebugContext> firstContext=new java.util.concurrent.atomic.AtomicReference<>();
    final java.util.concurrent.atomic.AtomicReference<io.saasforge.asynctask.core.AsyncJob> firstClaim=new java.util.concurrent.atomic.AtomicReference<>();
    final Map<String,byte[]> objects=new ConcurrentHashMap<>();final Set<Long> heldFiles=ConcurrentHashMap.newKeySet();
    JdbcToolDebugRepository repository;MybatisPlusAsyncJobRepository jobs;FileApplicationService nativeFiles;ObjectStoragePort storage;ToolDebugFileAdapter files;ToolDebugService service;ToolDebugRetentionService retention;ToolDebugStagingCleanup cleanup;AsyncJobWorker worker;
    volatile boolean revoked;volatile boolean readRevoked;volatile String behavior="echo";
    @BeforeAll static void schema()throws Exception{
        var source=new DriverManagerDataSource(DATABASE.getJdbcUrl(),DATABASE.getUsername(),DATABASE.getPassword());PlatformSchemaFixture.initialize(source);jdbc=new JdbcTemplate(source);tx=new TransactionTemplate(new DataSourceTransactionManager(source));
        var config=new MybatisConfiguration();config.setMapUnderscoreToCamelCase(true);config.setEnvironment(new Environment("tool-debug",new SpringManagedTransactionFactory(),source));for(var type:List.of(FileAssetMapper.class,FileBindingMapper.class,AsyncJobMapper.class))config.addMapper(type);sql=new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
    }
    @BeforeEach void runtime(){
        jdbc.execute("truncate file_parse_resource_lease,file_parse_resource_pool_state,file_parse_tool_debug_native_call,file_parse_tool_debug_artifact,file_parse_tool_debug_file_staging,file_parse_tool_debug_run,file_parse_tool_debug_session,file_asset,file_binding,async_job");
        repository=new JdbcToolDebugRepository(jdbc,JSON);var jobMapper=sql.getMapper(AsyncJobMapper.class);jobs=new MybatisPlusAsyncJobRepository(jobMapper,JSON,new MybatisAsyncJobDeletion(jobMapper,tx.getTransactionManager(),List.of()));
        var holds=(io.saasforge.retention.port.RetentionHoldLookup)(context,target,values,now)->"file-internal-upload".equals(target)?values.stream().filter(heldFiles::contains).collect(java.util.stream.Collectors.toSet()):Set.of();
        retention=new ToolDebugRetentionService(repository,jobs,holds,tx,clock);storage=mock(ObjectStoragePort.class);
        doAnswer(c->{assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();var put=(io.saasforge.file.port.PutObjectRequest)c.getArgument(0);objects.put(put.objectKey(),put.inputStream().readAllBytes());return null;}).when(storage).putObject(any());
        when(storage.openObjectBounded(any(),anyInt())).thenAnswer(c->{assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();byte[] bytes=objects.get(c.getArgument(0));if(bytes==null)throw new IllegalStateException("object missing");return new java.io.ByteArrayInputStream(bytes);});
        doAnswer(c->{assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();objects.remove(c.getArgument(0));return null;}).when(storage).deleteObject(any());
        nativeFiles=new FileApplicationService(new MybatisPlusFileRepository(sql.getMapper(FileAssetMapper.class),sql.getMapper(FileBindingMapper.class)),storage,ids::incrementAndGet,()->"tool-file-"+ids.incrementAndGet(),clock,new FileProperties(),List.of(new ToolDebugFileMutationGuard(repository,()->retention)));
        files=new ToolDebugFileAdapter(repository,nativeFiles,tx,clock,ids::incrementAndGet);
        useOperations(new ToolDebugOperationRegistry(List.of(operation("fixture.echo","JSON"),operation("fixture.file","FILE"))));
        cleanup=new ToolDebugStagingCleanup(repository,nativeFiles,retention,tx,(context,target,id,action)->!heldFiles.contains(id)&&action.getAsBoolean(),clock);
    }
    private void useOperations(ToolDebugOperationRegistry operations) {
        service=new ToolDebugService(repository,operations,files,new AsyncJobService(jobs,ids::incrementAndGet,clock,AsyncJobTrigger.scheduled()),jobs,scope->{if(revoked)throw new io.saasforge.error.ApplicationException(io.saasforge.error.ErrorType.FORBIDDEN,"AUTH_TENANT_DENIED","tenant is not available");var who=actor(scope.tenantId(),scope.sourceAppId(),scope.requestedBy());return new SecurityContext(who.tenantContext(),who.appContext(),who.actor(),who.roleCodes(),readRevoked?Set.of(ToolDebugAuthorization.EXECUTE,ToolDebugAuthorization.CATALOG):who.permissionCodes(),who.dataScopes(),who.traceId());},tx,JSON,clock,ids::incrementAndGet);
        var handler=new ToolDebugAsyncJobHandler(service);worker=new AsyncJobWorker(jobs,List.of(handler),clock,Duration.ofSeconds(1),new io.saasforge.asynctask.core.AsyncHookDispatcher(List.of(handler)));
    }
    @Test void removedVersionFailsBeforeCreatingTechnicalInputAndPreservesIdempotency() {
        var session=session("fixture.echo");var submitted=command("old-version",JSON.createObjectNode());var run=service.submit(actor(),session.id(),submitted);
        useOperations(new ToolDebugOperationRegistry(List.of()));
        assertThat(service.submit(actor(),session.id(),submitted).id()).isEqualTo(run.id());
        worker.runById(run.asyncJobId());var after=service.query(actor(),run.id());
        assertThat(after.state()).isEqualTo(State.FAILED);assertThat(after.errorCode()).isEqualTo("TOOL_DEBUG_EXACT_VERSION_UNAVAILABLE");
        assertThat(repository.artifacts(run.scope(),run.id(),0,100)).isEmpty();assertThat(calls).hasValue(0);
    }
    @Test void removedVersionConfirmsReturnedFactButNeverRecoversOrPublishes() {
        behavior="returned-recover";var session=session("fixture.echo");var run=service.submit(actor(),session.id(),command("old-return",JSON.createObjectNode()));
        worker.runById(run.asyncJobId());assertThat(service.query(actor(),run.id()).state()).isEqualTo(State.PENDING);
        useOperations(new ToolDebugOperationRegistry(List.of(),null,context->java.util.Optional.of(new ToolDebugOperation.NativeReconciliation(Set.of("recovered"),Set.of("recovered"),new org.springframework.dao.DataAccessResourceFailureException("controlled")))));
        clock.now=clock.now.plusSeconds(2);worker.runById(run.asyncJobId());var actual=service.query(actor(),run.id());
        assertThat(actual.state()).isEqualTo(State.FAILED);assertThat(actual.outputArtifactId()).isNull();assertThat(actual.localRecoveryAttempts()).isEqualTo(1);
        assertThat(dispatches).hasValue(1);assertThat(calls).hasValue(1);assertThat(repository.nativeCalls(run.scope(),run.id()).getFirst().state()).isEqualTo("RETURNED");
    }
    @Test void removedVersionPreservesUnresolvedNativeCallAlongsideKnownReturn() {
        behavior="returned-recover";var session=session("fixture.echo");var run=service.submit(actor(),session.id(),command("old-pending-unknown",JSON.createObjectNode()));
        worker.runById(run.asyncJobId());assertThat(service.query(actor(),run.id()).state()).isEqualTo(State.PENDING);
        firstContext.get().associateNative("uncertain","TEST_NATIVE",1000L,"UNKNOWN",JSON.createObjectNode());
        useOperations(new ToolDebugOperationRegistry(List.of(),null,context->java.util.Optional.of(new ToolDebugOperation.NativeReconciliation(Set.of("recovered"),Set.of("recovered"),null))));
        clock.now=clock.now.plusSeconds(2);worker.runById(run.asyncJobId());var actual=service.query(actor(),run.id());
        assertThat(actual.state()).isEqualTo(State.UNKNOWN);assertThat(actual.outputArtifactId()).isNull();assertThat(actual.referencesReleasedAt()).isNull();
        assertThat(dispatches).hasValue(1);assertThat(calls).hasValue(1);
    }
    @Test void removedVersionLeavesTerminalUnknownUnchanged() {
        behavior="unknown";var session=session("fixture.echo");var run=service.submit(actor(),session.id(),command("old-unknown",JSON.createObjectNode()));
        worker.runById(run.asyncJobId());assertThat(service.query(actor(),run.id()).state()).isEqualTo(State.UNKNOWN);
        useOperations(new ToolDebugOperationRegistry(List.of()));assertThat(worker.runById(run.asyncJobId())).isFalse();
        service.converge(jobs.findById(run.asyncJobId()).orElseThrow());assertThat(service.query(actor(),run.id()).state()).isEqualTo(State.UNKNOWN);assertThat(calls).hasValue(1);
    }
    @Test void oldSuccessfulOutputRemainsReadableAndReusableAfterVersionRemoval() {
        var old=session("fixture.echo");var request=command("old-success",JSON.readTree("{\"value\":42}"));var run=service.submit(actor(),old.id(),request);worker.runById(run.asyncJobId());
        var output=service.query(actor(),run.id()).outputArtifactId();var saved=service.output(actor(),run.id());
        var next=withVersion(operation("fixture.file","FILE"),"1","b".repeat(64));useOperations(new ToolDebugOperationRegistry(List.of(next)));
        assertThat(service.submit(actor(),old.id(),request).id()).isEqualTo(run.id());assertThat(service.output(actor(),run.id())).isEqualTo(saved);
        for(var other:List.of(actor(8,10,9),actor(7,20,9),actor(7,10,11))) {
            assertThatThrownBy(()->service.query(other,run.id())).isInstanceOf(SecurityException.class);
            assertThatThrownBy(()->service.artifactContent(other,run.id(),output)).isInstanceOf(SecurityException.class);
            var foreign=service.createSession(other,"fixture.file","1","b".repeat(64));
            assertThatThrownBy(()->service.submit(other,foreign.id(),new ToolDebugService.Submit("reuse-foreign",null,JSON.createObjectNode(),JSON.createObjectNode(),JSON.createObjectNode(),output))).isInstanceOf(SecurityException.class);
        }
        var current=service.createSession(actor(),"fixture.file","1","b".repeat(64));
        var consumer=service.submit(actor(),current.id(),new ToolDebugService.Submit("reuse-old",null,JSON.createObjectNode(),JSON.createObjectNode(),JSON.createObjectNode(),output));
        worker.runById(consumer.asyncJobId());assertThat(service.query(actor(),consumer.id()).state()).isEqualTo(State.SUCCEEDED);
    }
    @Test void changedDigestAlsoFailsBeforeTechnicalInput() {
        var old=session("fixture.echo");var run=service.submit(actor(),old.id(),command("changed",JSON.createObjectNode()));
        useOperations(new ToolDebugOperationRegistry(List.of(withVersion(operation("fixture.echo","JSON"),"2","b".repeat(64)))));
        worker.runById(run.asyncJobId());assertThat(service.query(actor(),run.id()).errorCode()).isEqualTo("TOOL_DEBUG_IMPLEMENTATION_CHANGED");
        assertThat(repository.artifacts(run.scope(),run.id(),0,100)).isEmpty();assertThat(calls).hasValue(0);
    }
    private ToolDebugOperation withVersion(ToolDebugOperation original,String version,String digest) {
        return new ToolDebugOperation() {
            public FileParseToolDescriptor descriptor(){var d=original.descriptor();return new FileParseToolDescriptor(d.code(),version,digest,d.allowedStages(),d.supportedTargets(),d.inputSchema(),d.parameterSchema(),d.outputSchema(),d.effectClass(),d.resourceLimits(),d.supportedContentFailures(),d.replayContract(),d.debugSupport(),d.outputRoles(),d.provenanceContract(),d.retryContract(),d.portGrants());}
            public Capability capability(){var c=original.capability();return new Capability(c.toolCode(),version,digest,c.supported(),c.unavailableReason(),c.inputKind(),c.contentTypes(),c.maximumInputBytes(),c.inputSchema(),c.parameterSchema(),c.requiresOutputSchema(),c.targetKinds());}
            public JsonNode execute(ToolDebugContext context,JsonNode input,JsonNode parameters,JsonNode execution){return original.execute(context,input,parameters,execution);}
        };
    }
    @Test void realOneSecondToolsUseIndependentRunAndToolBudgets() throws Exception {
        try(var compile=io.saasforge.expression.runtime.BoundedExpressionExecutor.compile(io.saasforge.expression.runtime.ExpressionExecutionLimits.compileDefaults());
            var evaluate=io.saasforge.expression.runtime.BoundedExpressionExecutor.evaluation(io.saasforge.expression.runtime.ExpressionExecutionLimits.evaluationDefaults())) {
            var provider=new io.saasforge.expression.aviator.provider.AviatorSafeV1Provider(new io.saasforge.expression.aviator.provider.AviatorSafeV1EvaluatorFactory(),
                    new io.saasforge.expression.aviator.safev1.SafeV1Parser(),new io.saasforge.expression.aviator.safev1.SafeV1TypeChecker(),new io.saasforge.expression.aviator.safev1.SafeV1CanonicalEmitter(),
                    new io.saasforge.expression.aviator.provider.AviatorSafeV1FunctionRegistry(),new io.saasforge.expression.application.ExpressionDigestService());
            var providers=io.saasforge.expression.registry.ExpressionEngineRegistry.from(List.of(provider));
            var cache=new io.saasforge.expression.adapter.cache.CaffeineExpressionPlanCache(io.saasforge.expression.adapter.cache.ExpressionCacheLimits.DEFAULTS);
            var metrics=mock(io.saasforge.expression.port.ExpressionMetrics.class);
            var compiler=new io.saasforge.expression.application.DefaultExpressionCompiler(providers,cache,compile,metrics);
            var evaluator=new io.saasforge.expression.application.DefaultExpressionEvaluator(providers,cache,new io.saasforge.expression.application.ExpressionContextSanitizer(),compile,evaluate,metrics);
            var resources=mock(io.saasforge.fileparsing.port.FileParseResourceAdmission.class);
            when(resources.tryAcquire(any(),any(),any())).thenAnswer(c->new io.saasforge.fileparsing.application.scheduling.FileParseResourcePermit(801L,802L,c.getArgument(0),"permit",c.getArgument(2),((Instant)c.getArgument(2)).plusSeconds(30)));
            var callsBridge=mock(io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls.class);var deadlines=new java.util.ArrayList<Instant>();
            when(callsBridge.executeAdmitted(any(),any())).thenAnswer(c->{deadlines.add(c.getArgument(0));return ((java.util.function.Supplier<?>)c.getArgument(1)).get();});
            var properties=new io.saasforge.fileparsing.config.FileParsingProperties();properties.setRequestTimeout(Duration.ofSeconds(60));
            var cpu=new io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy(false,Set.of(),"cpu:test",2,2,100,Duration.ofMinutes(1),Duration.ofSeconds(30));
            var transforms=io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry.builtins(JSON);
            var deps=new io.saasforge.fileparsing.adapter.tooldebug.BuiltinToolDebugOperations.Dependencies(new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry(List.of()),transforms,resources,cpu,callsBridge,
                    null,null,null,null,null,null,null,null,null,compiler,evaluator,providers,null,null,JSON,new io.saasforge.fileparsing.adapter.tooldebug.BuiltinToolDebugOperations.ExecutionPolicy(properties,null,null,clock));
            var catalog=new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry(List.of(new io.saasforge.fileparsing.adapter.toolflow.extract.CollectPagesTool(),
                    new io.saasforge.fileparsing.adapter.toolflow.extract.DocumentInspectPageTool(),new io.saasforge.fileparsing.adapter.toolflow.expression.ExpressionEvalTool()));
            useOperations(new ToolDebugOperationRegistry(io.saasforge.fileparsing.adapter.tooldebug.BuiltinToolDebugOperations.create(catalog,deps),catalog));
            var collect=catalog.require("candidate.collect-pages","1").descriptor();var collectSession=service.createSession(actor(),collect.code(),collect.version(),collect.implementationDigest());
            var collectCommand=command("real-collect",JSON.readTree("{\"candidates\":[{\"text\":\"first\"},{\"text\":\"second\"}]}"));
            org.assertj.core.api.Assertions.assertThatCode(()->service.submit(actor(),collectSession.id(),collectCommand)).doesNotThrowAnyException();
            var collected=service.submit(actor(),collectSession.id(),collectCommand);
            assertThat(Duration.between(collected.createdAt(),collected.deadline())).isGreaterThan(Duration.ofSeconds(1));worker.runById(collected.asyncJobId());
            assertThat(service.query(actor(),collected.id()).state()).isEqualTo(State.SUCCEEDED);assertThat(JSON.readTree(service.output(actor(),collected.id())).at("/extractedCandidate/pages/0/text").asString()).isEqualTo("first");
            var expression=catalog.require("expression.eval","1").descriptor();var expressionSession=service.createSession(actor(),expression.code(),expression.version(),expression.implementationDigest());
            var execution=JSON.readTree("{\"definition\":{\"providerCode\":\"AVIATOR\",\"providerContractVersion\":\"1\",\"dialectVersion\":\"SAFE_V1\",\"source\":\"input.amount > 3\"},\"resultType\":\"BOOLEAN\",\"inputSchema\":{\"type\":\"object\",\"properties\":{\"amount\":{\"type\":\"number\"}},\"required\":[\"amount\"],\"additionalProperties\":false}}");
            var beforeCounts=List.of("file_parse_tool_debug_run","async_job","file_parse_tool_debug_artifact","file_parse_tool_debug_file_staging","file_asset").stream()
                    .map(table->jdbc.queryForObject("select count(*) from "+table,Long.class)).toList();
            var badExecution=(tools.jackson.databind.node.ObjectNode)execution.deepCopy();
            ((tools.jackson.databind.node.ObjectNode)badExecution.path("definition")).put("source","amount > 10");
            assertThatThrownBy(()->service.submit(actor(),expressionSession.id(),new ToolDebugService.Submit("invalid-expression",null,JSON.readTree("{\"amount\":7}"),JSON.createObjectNode(),badExecution)))
                    .isInstanceOf(IllegalArgumentException.class).hasMessage("TOOL_DEBUG_EXPRESSION_DEFINITION_INVALID");
            assertThat(List.of("file_parse_tool_debug_run","async_job","file_parse_tool_debug_artifact","file_parse_tool_debug_file_staging","file_asset").stream()
                    .map(table->jdbc.queryForObject("select count(*) from "+table,Long.class)).toList()).isEqualTo(beforeCounts);
            var evaluated=service.submit(actor(),expressionSession.id(),new ToolDebugService.Submit("real-expression",null,JSON.readTree("{\"amount\":7}"),JSON.createObjectNode(),execution));
            assertThat(Duration.between(evaluated.createdAt(),evaluated.deadline())).isGreaterThan(Duration.ofSeconds(1));worker.runById(evaluated.asyncJobId());
            assertThat(service.query(actor(),evaluated.id()).state()).isEqualTo(State.SUCCEEDED);assertThat(JSON.readTree(service.output(actor(),evaluated.id())).path("value").booleanValue()).isTrue();
            var inspect=catalog.require("document.inspect-page","1").descriptor();var inspectSession=service.createSession(actor(),inspect.code(),inspect.version(),inspect.implementationDigest());
            var upload=service.upload(actor(),inspectSession.id(),"input.txt","text/plain","hello".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            var inspected=service.submit(actor(),inspectSession.id(),new ToolDebugService.Submit("real-inspect",upload.file().fileCode(),JSON.createObjectNode(),JSON.createObjectNode(),JSON.createObjectNode()));
            assertThat(Duration.between(inspected.createdAt(),inspected.deadline())).isGreaterThan(Duration.ofSeconds(1));worker.runById(inspected.asyncJobId());
            assertThat(service.query(actor(),inspected.id()).state()).isEqualTo(State.SUCCEEDED);assertThat(JSON.readTree(service.output(actor(),inspected.id())).path("nativeTextLength").intValue()).isEqualTo(5);
            assertThat(deadlines).contains(clock.instant().plusSeconds(1));
        }
    }
    @Test void timedOutPureToolFailsWithoutManufacturingNativeUnknown() throws Exception {
        var resources=mock(io.saasforge.fileparsing.port.FileParseResourceAdmission.class);
        when(resources.tryAcquire(any(),any(),any())).thenAnswer(c->new io.saasforge.fileparsing.application.scheduling.FileParseResourcePermit(801L,802L,c.getArgument(0),"permit",c.getArgument(2),((Instant)c.getArgument(2)).plusSeconds(30)));
        var settings=new io.saasforge.fileparsing.config.FileParsingProperties();settings.setRequestTimeout(Duration.ofSeconds(60));
        try(var bridge=new io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls(resources,mock(io.saasforge.fileparsing.port.FileParseRequestRepository.class),settings,clock,List.of())) {
            var cpu=new io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy(false,Set.of(),"cpu:test",2,2,100,Duration.ofMinutes(1),Duration.ofSeconds(30));
            var transforms=io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry.builtins(JSON);
            var deps=new io.saasforge.fileparsing.adapter.tooldebug.BuiltinToolDebugOperations.Dependencies(null,transforms,resources,cpu,bridge,null,null,null,null,null,null,null,null,null,null,null,null,null,null,JSON,
                    new io.saasforge.fileparsing.adapter.tooldebug.BuiltinToolDebugOperations.ExecutionPolicy(settings,null,null,clock));
            var tool=org.mockito.Mockito.spy(new io.saasforge.fileparsing.adapter.toolflow.extract.CollectPagesTool());
            org.mockito.Mockito.doAnswer(call->{Thread.sleep(3000);return call.callRealMethod();}).when(tool).execute(any(),any());
            var catalog=new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry(List.of(tool));
            useOperations(new ToolDebugOperationRegistry(io.saasforge.fileparsing.adapter.tooldebug.BuiltinToolDebugOperations.create(catalog,deps),catalog));
            var d=tool.descriptor();var session=service.createSession(actor(),d.code(),d.version(),d.implementationDigest());
            var run=service.submit(actor(),session.id(),command("pure-timeout",JSON.readTree("{\"candidates\":[{\"value\":1}]}")));
            worker.runById(run.asyncJobId());var actual=service.query(actor(),run.id());
            assertThat(actual.state()).isEqualTo(State.FAILED);assertThat(actual.errorCode()).isEqualTo("FILE_PARSE_RESOURCE_CALL_TIMEOUT");
            assertThat(actual.outputArtifactId()).isNull();assertThat(repository.nativeCalls(run.scope(),run.id())).isEmpty();assertThat(repository.hasUnresolvedNative(run.scope(),run.id())).isFalse();
            org.mockito.Mockito.verify(resources).release(any(),org.mockito.ArgumentMatchers.eq(false));
        }
    }
    @Test void expandedNumberBudgetRejectsBeforeAnyJobOrFileWrite(){
        var session=session("fixture.echo");for(String number:List.of("1e999999999","1e-999999999"))assertThatThrownBy(()->service.submit(actor(),session.id(),command("number",JSON.readTree("{\"n\":"+number+"}")))).isInstanceOf(IllegalArgumentException.class);
        assertThat(jdbc.queryForObject("select count(*) from async_job",Integer.class)).isZero();assertThat(jdbc.queryForObject("select count(*) from file_asset",Integer.class)).isZero();assertThat(calls).hasValue(0);
    }
    @Test void frozenTimeoutIsTheRealJobAndRunDeadline(){
        var session=session("fixture.echo");var parameters=JSON.createObjectNode().put("fixtureTimeoutMillis",1000);var run=service.submit(actor(),session.id(),new ToolDebugService.Submit("deadline",null,JSON.createObjectNode(),parameters,JSON.createObjectNode()));
        assertThat(Duration.between(run.createdAt(),run.deadline())).isEqualTo(Duration.ofSeconds(1));assertThat(jobs.findById(run.asyncJobId()).orElseThrow().timeoutAt()).isEqualTo(run.deadline());
    }
    @Test void frozenInputByteLimitRejectsBeforeCreatingJob(){
        var session=session("fixture.file");var input=service.upload(actor(),session.id(),"source.txt","text/plain","ten-bytes!".getBytes());var parameters=JSON.createObjectNode().put("fixtureTimeoutMillis",1000).put("fixtureMaxBytes",4);
        assertThatThrownBy(()->service.submit(actor(),session.id(),new ToolDebugService.Submit("budget",input.file().fileCode(),JSON.createObjectNode(),parameters,JSON.createObjectNode()))).isInstanceOf(IllegalArgumentException.class).hasMessage("TOOL_DEBUG_INPUT_BUDGET_EXCEEDED");assertThat(jdbc.queryForObject("select count(*) from async_job",Integer.class)).isZero();assertThat(calls).hasValue(0);
    }
    @Test void sameKeySameBodyConcurrentAdmissionProducesOneRealJob()throws Exception{
        var session=session("fixture.echo");var command=command("one",JSON.readTree("{\"n\":9007199254740993123456789.123456789}"));
        try(var threads=java.util.concurrent.Executors.newFixedThreadPool(2)){
            var one=threads.submit(()->service.submit(actor(),session.id(),command));var two=threads.submit(()->service.submit(actor(),session.id(),command));
            assertThat(one.get().id()).isEqualTo(two.get().id());
        }
        assertThat(jdbc.queryForObject("select count(*) from async_job",Integer.class)).isEqualTo(1);
        assertThatThrownBy(()->service.submit(actor(),session.id(),command("one",JSON.readTree("{\"n\":2}")))).isInstanceOf(IllegalStateException.class).hasMessage("TOOL_DEBUG_IDEMPOTENCY_CONFLICT");
    }
    @Test void acceptedPriorArtifactKeepsSourceAliveUntilConsumerReferencesRelease(){
        var first=session("fixture.echo");var source=service.submit(actor(),first.id(),command("source",JSON.createObjectNode()));worker.runById(source.asyncJobId());
        var sourceOutput=repository.artifact(source.scope(),service.query(actor(),source.id()).outputArtifactId()).orElseThrow();
        var next=session("fixture.file");var consumer=service.submit(actor(),next.id(),new ToolDebugService.Submit("reuse",null,JSON.createObjectNode(),JSON.createObjectNode(),JSON.createObjectNode(),sourceOutput.id()));worker.runById(consumer.asyncJobId());
        clock.now=clock.now.plus(Duration.ofDays(2));var context=cleanupContext();assertThat(retention.release(context,source.id())).isFalse();assertThat(retention.release(context,consumer.id())).isTrue();assertThat(retention.release(context,source.id())).isTrue();
    }
    @Test void reusedSourceReadRevocationStopsBeforeConsumerTool(){
        var first=session("fixture.echo");var source=service.submit(actor(),first.id(),command("source",JSON.createObjectNode()));worker.runById(source.asyncJobId());var output=repository.artifact(source.scope(),service.query(actor(),source.id()).outputArtifactId()).orElseThrow();
        var next=session("fixture.file");var consumer=service.submit(actor(),next.id(),new ToolDebugService.Submit("reuse",null,JSON.createObjectNode(),JSON.createObjectNode(),JSON.createObjectNode(),output.id()));readRevoked=true;worker.runById(consumer.asyncJobId());
        assertThat(repository.run(consumer.scope(),consumer.id(),false).orElseThrow().state()).isEqualTo(State.FAILED);assertThat(calls).hasValue(1);
    }
    @Test void unusedSessionUploadExpiresIndependentlyOfAnotherRetainedRun(){
        var session=session("fixture.file");var used=service.upload(actor(),session.id(),"used.txt","text/plain","used".getBytes());var unused=service.upload(actor(),session.id(),"unused.txt","text/plain","unused".getBytes());
        var run=service.submit(actor(),session.id(),new ToolDebugService.Submit("using",used.file().fileCode(),JSON.createObjectNode(),JSON.createObjectNode(),JSON.createObjectNode()));worker.runById(run.asyncJobId());clock.now=clock.now.plusSeconds(961);var context=cleanupContext();
        var before=repository.stagingByFile(7L,10L,unused.file().fileId()).orElseThrow();assertThat(cleanup.cleanup(context,before)).isTrue();assertThat(cleanup.cleanup(context,repository.stagingByFile(7L,10L,used.file().fileId()).orElseThrow())).isFalse();
    }
    @Test void sourceAndRunCannotCrossAnyOwnerDimension(){
        var session=session("fixture.file");var upload=service.upload(actor(),session.id(),"a.txt","text/plain","hello".getBytes());
        for(var other:List.of(actor(7,20,9),actor(8,10,9),actor(7,10,11))){
            assertThatThrownBy(()->service.upload(other,session.id(),"b.txt","text/plain","bad".getBytes())).isInstanceOf(SecurityException.class);
            assertThatThrownBy(()->service.submit(other,session.id(),new ToolDebugService.Submit("same",upload.file().fileCode(),JSON.createObjectNode(),JSON.createObjectNode(),JSON.createObjectNode()))).isInstanceOf(SecurityException.class);
        }
        assertThatThrownBy(()->nativeFiles.getByCode(actor(),upload.file().fileCode())).isInstanceOf(io.saasforge.file.application.FileAccessDeniedException.class);
        assertThat(jdbc.queryForObject("select count(*) from file_asset",Integer.class)).isEqualTo(1);
    }
    @Test void realJobExecutesLosslessInputAndUsesIndependentSystemFileFacts(){
        var session=session("fixture.echo");var input=JSON.readTree("{\"n\":9007199254740993123456789.123456789}");var run=service.submit(actor(),session.id(),command("exact",input));
        assertThat(worker.runById(run.asyncJobId())).isTrue();var actual=service.query(actor(),run.id());assertThat(actual.state()).isEqualTo(State.SUCCEEDED);assertThat(JSON.readTree(service.output(actor(),run.id()))).isEqualTo(input);
        assertThat(jdbc.queryForObject("select count(*) from file_asset where created_by_type='SYSTEM' and created_by_id is null",Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from file_binding where visibility='OWNER_API' and bound_by_type='SYSTEM' and bound_by_id is null and bound_execution_reference like 'async-job:%'",Integer.class)).isEqualTo(2);
        assertThat(jobs.findById(7L,10L,run.asyncJobId()).orElseThrow().requestedBy().actorId()).isEqualTo(9L);
        assertThat(repository.run(run.scope(),run.id(),false).orElseThrow().command().path("input")).isEqualTo(input);
    }
    @Test void foreignArtifactIdIsDeniedEvenInsideTheCallersOwnSession(){
        var first=session("fixture.echo");var source=service.submit(actor(),first.id(),command("source",JSON.createObjectNode()));worker.runById(source.asyncJobId());Long output=service.query(actor(),source.id()).outputArtifactId();
        for(var other:List.of(actor(7,20,9),actor(8,10,9),actor(7,10,11))){var own=service.createSession(other,"fixture.file","2","a".repeat(64));assertThatThrownBy(()->service.submit(other,own.id(),new ToolDebugService.Submit("foreign",null,JSON.createObjectNode(),JSON.createObjectNode(),JSON.createObjectNode(),output))).isInstanceOf(SecurityException.class);}
    }
    @Test void cancellationAfterToolWorkCannotPublishOutput(){
        behavior="cancel";var session=session("fixture.echo");var run=service.submit(actor(),session.id(),command("cancel",JSON.createObjectNode()));worker.runById(run.asyncJobId());var actual=service.query(actor(),run.id());assertThat(actual.state()).isEqualTo(State.FAILED);assertThat(actual.outputArtifactId()).isNull();assertThat(repository.artifacts(run.scope(),run.id(),0,100).stream().map(a->a.role())).doesNotContain("OUTPUT");
    }
    @Test void storageReturnAfterDeadlineCannotPublishOutput(){
        var writes=new AtomicInteger();doAnswer(c->{assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();var put=(io.saasforge.file.port.PutObjectRequest)c.getArgument(0);objects.put(put.objectKey(),put.inputStream().readAllBytes());if(writes.incrementAndGet()==2)clock.now=clock.now.plusSeconds(301);return null;}).when(storage).putObject(any());
        var session=session("fixture.echo");var run=service.submit(actor(),session.id(),command("late",JSON.createObjectNode()));worker.runById(run.asyncJobId());var actual=service.query(actor(),run.id());assertThat(actual.state()).isEqualTo(State.FAILED);assertThat(actual.outputArtifactId()).isNull();assertThat(repository.artifacts(run.scope(),run.id(),0,100).stream().map(a->a.role())).doesNotContain("OUTPUT");
    }
    @Test void expiredSessionAndForgedFileCodeFailBeforeExecution(){
        var session=session("fixture.file");assertThatThrownBy(()->service.submit(actor(),session.id(),new ToolDebugService.Submit("wrong","unknown",JSON.createObjectNode(),JSON.createObjectNode(),JSON.createObjectNode()))).isInstanceOf(SecurityException.class);
        clock.now=clock.now.plusSeconds(901);assertThatThrownBy(()->service.upload(actor(),session.id(),"a.txt","text/plain","x".getBytes())).isInstanceOf(IllegalStateException.class).hasMessage("TOOL_DEBUG_SESSION_EXPIRED");assertThat(calls).hasValue(0);
    }
    @Test void unknownRemainsTerminalAndNeverRedispatchesOrCleansUp(){
        behavior="unknown";var session=session("fixture.echo");var run=service.submit(actor(),session.id(),command("unknown",JSON.createObjectNode()));worker.runById(run.asyncJobId());assertThat(service.query(actor(),run.id()).state()).isEqualTo(State.UNKNOWN);assertThat(calls).hasValue(1);assertThat(worker.runById(run.asyncJobId())).isFalse();
        clock.now=clock.now.plus(Duration.ofDays(2));var context=cleanupContext();assertThat(retention.release(context,run.id())).isFalse();
        var staged=repository.stagedFiles(run.scope(),run.sessionId(),run.id()).getFirst();assertThat(cleanup.cleanup(context,staged)).isFalse();assertThat(objects).isNotEmpty();
    }
    @Test void returnedNativeFactRecoversLocalAcceptanceWithoutSecondDispatch(){
        behavior="returned-recover";var session=session("fixture.echo");var run=service.submit(actor(),session.id(),command("returned",JSON.createObjectNode()));worker.runById(run.asyncJobId());
        assertThat(service.query(actor(),run.id()).state()).isEqualTo(State.PENDING);clock.now=clock.now.plusSeconds(2);worker.runById(run.asyncJobId());
        assertThat(service.query(actor(),run.id()).state()).isEqualTo(State.SUCCEEDED);assertThat(dispatches).hasValue(1);assertThat(jobs.findById(run.asyncJobId()).orElseThrow().timeoutAt()).isEqualTo(run.deadline());
    }
    @Test void terminalJobConvergenceRefinesKnownNativeReturnWithoutDispatch(){
        behavior="terminal-refine";var session=session("fixture.echo");var run=service.submit(actor(),session.id(),command("crash",JSON.createObjectNode()));
        assertThatThrownBy(()->worker.runById(run.asyncJobId())).isInstanceOf(AssertionError.class);assertThat(repository.run(run.scope(),run.id(),false).orElseThrow().state()).isEqualTo(State.RUNNING);
        clock.now=clock.now.plusSeconds(301);worker.expireRunningJobs(100);var actual=service.query(actor(),run.id());assertThat(actual.state()).isEqualTo(State.FAILED);assertThat(repository.nativeCalls(run.scope(),run.id()).getFirst().state()).isEqualTo("RETURNED");assertThat(calls).hasValue(1);
    }
    @Test void revokedRecoveryAdmissionUsesKnownNativeProofWithoutPublishing(){
        behavior="confirm-recover";var session=session("fixture.echo");var run=service.submit(actor(),session.id(),command("revoked-recovery",JSON.createObjectNode()));worker.runById(run.asyncJobId());
        assertThat(repository.run(run.scope(),run.id(),false).orElseThrow().state()).isEqualTo(State.PENDING);assertThat(repository.hasUnresolvedNative(run.scope(),run.id())).isTrue();
        revoked=true;clock.now=clock.now.plusSeconds(2);worker.runById(run.asyncJobId());var actual=repository.run(run.scope(),run.id(),false).orElseThrow();
        assertThat(actual.state()).isEqualTo(State.FAILED);assertThat(actual.errorCode()).isEqualTo("TOOL_DEBUG_ACCESS_DENIED");assertThat(actual.outputArtifactId()).isNull();assertThat(calls).hasValue(1);assertThat(dispatches).hasValue(1);assertThat(reconciliations).hasValue(2);
        assertThat(repository.artifacts(run.scope(),run.id(),0,100).stream().map(a->a.role())).doesNotContain("OUTPUT");
    }
    @Test void revokedRecoveryAdmissionRetainsAnyOtherUnknownCall(){
        behavior="confirm-recover";var session=session("fixture.echo");var run=service.submit(actor(),session.id(),command("revoked-mixed",JSON.createObjectNode()));worker.runById(run.asyncJobId());
        firstContext.get().associateNative("other-call","TEST_NATIVE",1000L,"UNKNOWN",JSON.createObjectNode());revoked=true;clock.now=clock.now.plusSeconds(2);worker.runById(run.asyncJobId());
        var actual=repository.run(run.scope(),run.id(),false).orElseThrow();assertThat(actual.state()).isEqualTo(State.UNKNOWN);assertThat(actual.errorCode()).isEqualTo("TOOL_DEBUG_ACCESS_DENIED");assertThat(actual.outputArtifactId()).isNull();assertThat(calls).hasValue(1);assertThat(dispatches).hasValue(1);assertThat(reconciliations).hasValue(2);
    }
    @Test void staleAttemptCannotUseRejectedAdmissionToRefineOrMutateCurrentOwner(){
        behavior="confirm-recover";var session=session("fixture.echo");var run=service.submit(actor(),session.id(),command("stale-recovery",JSON.createObjectNode()));worker.runById(run.asyncJobId());int beforeProofs=reconciliations.get();
        clock.now=clock.now.plusSeconds(2);var newer=jobs.claimById(run.asyncJobId(),clock.instant()).orElseThrow();assertThat(newer.attempts()).isEqualTo(2);
        assertThatThrownBy(()->service.execute(firstClaim.get())).isInstanceOf(IllegalStateException.class).hasMessage("TOOL_DEBUG_JOB_FENCE_CHANGED");
        assertThat(repository.run(run.scope(),run.id(),false).orElseThrow().state()).isEqualTo(State.PENDING);assertThat(jobs.findById(run.asyncJobId()).orElseThrow().attempts()).isEqualTo(2);assertThat(reconciliations).hasValue(beforeProofs);assertThat(calls).hasValue(1);assertThat(dispatches).hasValue(1);
    }
    @Test void authoritativeReturnedProofCanRecoverPendingQuotaConfirmation(){
        behavior="confirm-recover";var session=session("fixture.echo");var run=service.submit(actor(),session.id(),command("confirmed",JSON.createObjectNode()));worker.runById(run.asyncJobId());
        assertThat(service.query(actor(),run.id()).state()).isEqualTo(State.PENDING);assertThat(repository.hasUnresolvedNative(run.scope(),run.id())).isTrue();clock.now=clock.now.plusSeconds(2);worker.runById(run.asyncJobId());
        assertThat(service.query(actor(),run.id()).state()).isEqualTo(State.SUCCEEDED);assertThat(dispatches).hasValue(1);
    }
    @Test void knownProofDoesNotEraseAnotherUnknownCall(){
        behavior="mixed-proof";var session=session("fixture.echo");var run=service.submit(actor(),session.id(),command("mixed",JSON.createObjectNode()));worker.runById(run.asyncJobId());
        assertThat(service.query(actor(),run.id()).state()).isEqualTo(State.UNKNOWN);assertThat(service.query(actor(),run.id()).localRecoveryAttempts()).isZero();assertThat(calls).hasValue(1);
    }
    @Test void localAcceptanceRecoveryHasIndependentBoundedBudget(){
        behavior="returned-always-fail";var session=session("fixture.echo");var run=service.submit(actor(),session.id(),command("bounded",JSON.createObjectNode()));
        for(int attempt=0;attempt<4;attempt++){worker.runById(run.asyncJobId());clock.now=clock.now.plusSeconds(2);}
        var actual=service.query(actor(),run.id());assertThat(actual.state()).isEqualTo(State.FAILED);assertThat(actual.localRecoveryAttempts()).isEqualTo(3);assertThat(dispatches).hasValue(1);assertThat(worker.runById(run.asyncJobId())).isFalse();
    }
    @Test void knownReturnedDoesNotAutomaticallyRetrySchemaFailures(){
        behavior="returned-schema";var session=session("fixture.echo");var run=service.submit(actor(),session.id(),command("schema",JSON.createObjectNode()));worker.runById(run.asyncJobId());
        assertThat(service.query(actor(),run.id()).state()).isEqualTo(State.FAILED);assertThat(service.query(actor(),run.id()).localRecoveryAttempts()).isZero();assertThat(calls).hasValue(1);
    }
    @Test void resourceWaitKeepsOriginalDeadlineAndReusesPreparedTestInput(){
        behavior="wait-once";var session=session("fixture.echo");var run=service.submit(actor(),session.id(),command("wait",JSON.createObjectNode()));worker.runById(run.asyncJobId());
        assertThat(service.query(actor(),run.id()).state()).isEqualTo(State.WAITING_RESOURCE);assertThat(jobs.findById(run.asyncJobId()).orElseThrow().timeoutAt()).isEqualTo(run.deadline());
        var first=repository.artifacts(run.scope(),run.id(),0,100).getFirst().id();clock.now=clock.now.plusSeconds(2);worker.runById(run.asyncJobId());
        assertThat(service.query(actor(),run.id()).state()).isEqualTo(State.SUCCEEDED);assertThat(repository.artifacts(run.scope(),run.id(),0,100).stream().filter(a->a.role().equals("TEST_INPUT")).map(a->a.id()).toList()).containsExactly(first);
    }
    @Test void permissionRevocationStopsBeforeToolAndStoresSafeFailure(){
        var session=session("fixture.echo");var run=service.submit(actor(),session.id(),command("revoked",JSON.createObjectNode()));revoked=true;worker.runById(run.asyncJobId());service.converge(jobs.findById(run.asyncJobId()).orElseThrow());assertThat(calls).hasValue(0);assertThat(repository.run(run.scope(),run.id(),false).orElseThrow().state()).isEqualTo(State.FAILED);
    }
    @Test void stagingCrashIsDurableAndHeldOrLateWritesAreReconciled(){
        var session=session("fixture.file");doAnswer(c->{var put=(io.saasforge.file.port.PutObjectRequest)c.getArgument(0);objects.put(put.objectKey(),put.inputStream().readAllBytes());throw new IllegalStateException("timeout");}).when(storage).putObject(any());
        assertThatThrownBy(()->service.upload(actor(),session.id(),"a.txt","text/plain","content".getBytes())).isInstanceOf(RuntimeException.class);
        var staged=repository.stagedFiles(new ToolDebugScope(7L,10L,9L),session.id(),null).getFirst();assertThat(staged.state()).isEqualTo(io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.FileState.UPLOADING);
        clock.now=clock.now.plusSeconds(961);var context=cleanupContext();heldFiles.add(staged.fileId());assertThat(cleanup.cleanup(context,staged)).isFalse();assertThat(objects).hasSize(1);
        heldFiles.clear();assertThat(cleanup.cleanup(context,staged)).isTrue();assertThat(objects).isEmpty();var key=jdbc.queryForObject("select object_key from file_asset where id=?",String.class,staged.fileId());objects.put(key,"late".getBytes());
        clock.now=clock.now.plusSeconds(3601);context=cleanupContext();assertThat(cleanup.cleanup(context,repository.staging(staged.scope(),staged.id(),false).orElseThrow())).isTrue();assertThat(objects).isEmpty();
    }
    @Test void unresolvedResourceOutcomeRetainsOwnerEvenWhenItsOwnAssociationIsKnown(){
        var session=session("fixture.echo");var run=service.submit(actor(),session.id(),command("resource-unknown",JSON.createObjectNode()));worker.runById(run.asyncJobId());
        unknownResource(run,999L);
        clock.now=clock.now.plus(Duration.ofDays(2));assertThat(retention.release(cleanupContext(),run.id())).isFalse();assertThat(service.query(actor(),run.id()).referencesReleasedAt()).isNull();
    }
    @Test void ordinaryTerminalRetentionReleasesFilesOnlyAfterJobAndHoldChecks(){
        var session=session("fixture.echo");var run=service.submit(actor(),session.id(),command("retained",JSON.createObjectNode()));worker.runById(run.asyncJobId());clock.now=clock.now.plus(Duration.ofDays(2));var context=cleanupContext();var staged=repository.stagedFiles(run.scope(),run.sessionId(),run.id()).getFirst();heldFiles.add(staged.fileId());assertThat(retention.release(context,run.id())).isFalse();heldFiles.clear();assertThat(retention.release(context,run.id())).isTrue();
        for(var file:repository.stagedFiles(run.scope(),run.sessionId(),run.id()))assertThat(cleanup.cleanup(context,file)).isTrue();assertThat(objects).isEmpty();assertThatThrownBy(()->service.output(actor(),run.id())).isInstanceOf(IllegalStateException.class);assertThat(repository.artifacts(run.scope(),run.id(),0,100)).hasSize(2);
    }
    private void unknownResource(io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.Run run,Long nativeId){
        jdbc.update("insert into file_parse_resource_pool_state(id,pool_scope,app_id,resource_key,policy_digest,window_started_at,window_admissions,execution_ref,version_no,policy_generation,window_ends_at) values(9001,'APP',10,'fixture',?, ?,1,'fixture-resource',0,1,?)","a".repeat(64),java.sql.Timestamp.from(clock.instant()),java.sql.Timestamp.from(clock.instant().plusSeconds(60)));
        jdbc.update("insert into file_parse_resource_lease(id,pool_id,tenant_id,source_app_id,request_id,owner_type,owner_id,async_job_id,call_identity,lease_token,deadline,lease_until,state,execution_ref,admitted_at,outcome_unknown,native_ref_kind,native_ref_id,native_slot,native_target_binding_digest) values(9002,9001,7,10,null,'TOOL_DEBUG_RUN',?,?, 'fixture-call',?, ?,?,'EXPIRED','fixture-resource',?,true,'TEST_NATIVE',?,'primary',?)",run.id(),run.asyncJobId(),java.util.UUID.randomUUID().toString(),java.sql.Timestamp.from(clock.instant().plusSeconds(300)),java.sql.Timestamp.from(clock.instant().plusSeconds(301)),java.sql.Timestamp.from(clock.instant()),nativeId,"a".repeat(64));
    }
    private io.saasforge.retention.core.RetentionCleanupContext cleanupContext(){var job=new AsyncJobService(jobs,ids::incrementAndGet,clock,AsyncJobTrigger.scheduled()).submit(new io.saasforge.asynctask.core.SubmitAsyncJobCommand(7L,10L,"data_retention_cleanup","DATA_RETENTION","test",Map.of(),1,"cleanup:"+ids.incrementAndGet(),io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED,0,Duration.ofMinutes(5)));jobs.claimById(job.jobId(),clock.instant()).orElseThrow();return new io.saasforge.retention.core.RetentionCleanupContext(7L,10L,job.jobId(),clock.instant(),clock.instant(),false,io.saasforge.retention.core.RetentionResourceScope.APP);}
    private io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.Session session(String code){return service.createSession(actor(),code,"2","a".repeat(64));}
    private ToolDebugService.Submit command(String key,JsonNode input){return new ToolDebugService.Submit(key,null,input,JSON.createObjectNode(),JSON.createObjectNode());}
    private ToolDebugOperation operation(String code,String inputKind){return new ToolDebugOperation(){
        @Override public FileParseToolDescriptor descriptor(){return new FileParseToolDescriptor(code,"2","a".repeat(64),Set.of(io.saasforge.fileparsing.core.stage.FileParseStageCode.CLEAN),Set.of(io.saasforge.fileparsing.core.stage.FileParseExecutionTarget.IN_PROCESS),JSON.readTree("{\"type\":\"object\"}"),JSON.readTree("{\"type\":\"object\"}"),JSON.readTree("{\"type\":\"object\"}"),FileParseToolDescriptor.EffectClass.PURE,FileParseToolDescriptor.ResourceLimits.defaults(),Set.of(),FileParseToolDescriptor.ReplayContract.PURE_RECOMPUTE,Set.of(),Set.of(),"independent-test-source",new FileParseToolDescriptor.RetryContract(Set.of(),1,false,false),Set.of());}
        @Override public Capability capability(){var d=descriptor();return new Capability(code,"2",d.implementationDigest(),true,null,inputKind,Set.of("text/plain","application/json"),1024,d.inputSchema(),d.parameterSchema(),false,Set.of());}
        @Override public JsonNode freeze(SecurityContext current,JsonNode input,JsonNode parameters,JsonNode execution){if(!parameters.has("fixtureTimeoutMillis"))return execution.deepCopy();var result=(tools.jackson.databind.node.ObjectNode)execution.deepCopy();result.set("_frozenLimits",JSON.createObjectNode().put("timeoutMillis",parameters.path("fixtureTimeoutMillis").longValue()).put("maximumInputBytes",parameters.path("fixtureMaxBytes").asLong(1024)).put("maximumArtifactBytes",parameters.path("fixtureMaxBytes").asLong(1024)).put("maximumPages",10).put("maximumPixels",1000));return result;}
        @Override public NativeReconciliation reconcileNative(ToolDebugContext context){reconciliations.incrementAndGet();if("terminal-refine".equals(behavior)){context.associateNative("crashed","TEST_NATIVE",999L,"RETURNED",JSON.createObjectNode());return new NativeReconciliation(Set.of("crashed"),Set.of("crashed"),null);}if("mixed-proof".equals(behavior))return new NativeReconciliation(Set.of("known"),Set.of("known"),null);if("confirm-recover".equals(behavior))return new NativeReconciliation(Set.of("confirmed"),Set.of("confirmed"),new org.springframework.dao.DataAccessResourceFailureException("controlled pending confirmation"));return NativeReconciliation.none();}
        @Override public JsonNode execute(ToolDebugContext context,JsonNode input,JsonNode parameters,JsonNode execution){assertThat(context.requester().sessionId()).isNull();assertThat(context.systemExecution().actor().actorId()).isNull();int count=calls.incrementAndGet();firstContext.compareAndSet(null,context);firstClaim.compareAndSet(null,jobs.findById(context.job().jobId()).orElseThrow());if("terminal-refine".equals(behavior)){context.associateNative("crashed","TEST_NATIVE",999L,"RESERVED",JSON.createObjectNode());throw new AssertionError("controlled process crash after authoritative native return");}if("mixed-proof".equals(behavior)){context.associateNative("known","TEST_NATIVE",998L,"RETURNED",JSON.createObjectNode());context.associateNative("uncertain","TEST_NATIVE",999L,"UNKNOWN",JSON.createObjectNode());throw new io.saasforge.file.application.FileStorageException("controlled",null);}if("confirm-recover".equals(behavior)){if(count==1){dispatches.incrementAndGet();context.associateNative("confirmed","TEST_NATIVE",999L,"RESERVED",JSON.createObjectNode());unknownResource(context.run(),999L);throw new org.springframework.dao.DataAccessResourceFailureException("controlled database confirmation loss");}context.associateNative("confirmed","TEST_NATIVE",999L,"RETURNED",JSON.createObjectNode());jdbc.update("update file_parse_resource_lease set outcome_unknown=false,state='RELEASED' where id=9002");}if("cancel".equals(behavior)){var actual=jobs.findById(context.job().jobId()).orElseThrow();long version=actual.versionNo();actual.requestCancellation(clock.instant());assertThat(jobs.updateIfVersionMatches(actual,version)).isTrue();}if(behavior.startsWith("returned-")){if(context.nativeCall("recovered").isEmpty()){dispatches.incrementAndGet();context.associateNative("recovered","TEST_NATIVE",999L,"RETURNED",JSON.createObjectNode());}if("returned-schema".equals(behavior))throw new IllegalArgumentException("TOOL_DEBUG_SCHEMA_INVALID");if(count==1||"returned-always-fail".equals(behavior))throw new io.saasforge.file.application.FileStorageException("controlled local storage unavailable",null);}if("wait-once".equals(behavior)&&count==1)throw new io.saasforge.fileparsing.application.scheduling.FileParseResourceWait(clock.instant().plusSeconds(1));if("unknown".equals(behavior)){context.associateNative("fixture-call","TEST_NATIVE",999L,"UNKNOWN",JSON.createObjectNode());throw new IllegalStateException("TOOL_DEBUG_NATIVE_UNKNOWN");}return input;}
    };}
    static SecurityContext actor(){return actor(7,10,9);}
    static SecurityContext actor(long tenant,long app,long requester){return new SecurityContext(new TenantContext(tenant,"t"+tenant,"BUSINESS","Tenant",0),new AppContext(app,"a"+app,"App",0),new SecurityActor(PrincipalType.SYS_USER,requester,"user","ADMIN"),Set.of(),Set.of(ToolDebugAuthorization.EXECUTE,ToolDebugAuthorization.READ,ToolDebugAuthorization.CATALOG),List.of(),null).withSessionId(123L);}
    static final class MutableClock extends Clock{volatile Instant now=Instant.parse("2026-11-06T00:00:00Z");@Override public ZoneId getZone(){return java.time.ZoneOffset.UTC;}@Override public Clock withZone(ZoneId zone){return this;}@Override public Instant instant(){return now;}}
}

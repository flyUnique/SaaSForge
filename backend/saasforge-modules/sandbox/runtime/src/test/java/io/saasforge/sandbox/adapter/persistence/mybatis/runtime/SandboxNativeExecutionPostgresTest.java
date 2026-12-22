package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.sandbox.application.execution.SandboxNativeExecutionCall;
import io.saasforge.sandbox.core.scope.SandboxResourceScopes;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxNativeExecutionRepository;
import io.saasforge.testsupport.PlatformSchemaFixture;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class SandboxNativeExecutionPostgresTest {
    @Container static final PostgreSQLContainer PG=new PostgreSQLContainer("postgres:16-alpine");
    static final Instant NOW=Instant.parse("2026-10-31T00:00:00Z");
    static final Instant DEADLINE=NOW.plusSeconds(60);
    static final String HASH="a".repeat(64);
    static final AtomicLong IDS=new AtomicLong(900000);
    static JdbcTemplate jdbc;
    static TransactionTemplate tx;
    JdbcSandboxNativeExecutionRepository repository;
    @BeforeAll static void initialize() throws Exception {
        var source=new DriverManagerDataSource(PG.getJdbcUrl(),PG.getUsername(),PG.getPassword());
        PlatformSchemaFixture.initialize(source);PlatformSchemaFixture.seedScope(source,10L,7L);PlatformSchemaFixture.seedScope(source,20L,7L);
        jdbc=new JdbcTemplate(source);tx=new TransactionTemplate(new DataSourceTransactionManager(source));
    }
    @BeforeEach void reset() {
        jdbc.execute("truncate sandbox_execution,async_job,sandbox_instance,sandbox_process,sandbox_operation,sandbox_operation_result,sandbox_workspace_artifact");
        jdbc.update("""
                insert into async_job(job_id,tenant_id,source_app_id,execution_scope,job_type,biz_type,biz_id,trigger_mode,status,max_attempts,attempts,next_run_at,timeout_at,created_at,updated_at,requested_by_type,requested_by_id)
                values (901,7,10,'APP','native-sandbox-test','TEST','fixture','THREAD','RUNNING',3,1,?,?,?,?,'SYSTEM',null)
                """,Timestamp.from(NOW),Timestamp.from(DEADLINE),Timestamp.from(NOW),Timestamp.from(NOW));
        repository=new JdbcSandboxNativeExecutionRepository(jdbc,tx,JsonContractSupport.strictMapper(),IDS::incrementAndGet,Clock.fixed(NOW,ZoneOffset.UTC));
    }
    SandboxNativeExecutionCall call(long app,String identity) {
        var target=new SandboxNativeExecutionCall.Target("TEST_EXECUTION","actual-owner","TEST_NATIVE","python",1,"small",1,"controlled",1,
                new SandboxResourceScopes(MetadataScope.APP,MetadataScope.APP,MetadataScope.APP),"sha256:"+HASH,"sha256:"+HASH,"sha256:"+HASH,processDigest(),Set.of("workspace/result.json"),1048576,1048576);
        return new SandboxNativeExecutionCall(new SandboxRuntimeScope(7L,app),identity,901L,1,AsyncJobRequester.system(),"async-job:901/attempt:1",
                "native-runner","registered-1",HASH,HASH,target,JsonContractSupport.strictMapper().readTree("{\"safe\":\"source coordinates\"}"),NOW,DEADLINE);
    }
    @Test void preparationHasARealScopedOwnedIdAndImmutableOriginalSource() {
        assertThat(jdbc.queryForObject("""
                select count(*) from pg_tables where schemaname='public' and tablename<>'flyway_schema_history'
                """, Long.class)).isEqualTo(PlatformSchemaFixture.CURRENT_PLATFORM_TABLE_COUNT);
        assertThat(jdbc.queryForObject("select count(*) from pg_constraint where contype='f'",Long.class)).isZero();
        var prepared=repository.prepare(call(10,"sandbox-native:one"));
        assertThat(prepared.firstPreparation()).isTrue();
        assertThat(repository.prepare(call(10,"sandbox-native:one")).fact().id()).isEqualTo(prepared.fact().id());
        assertThat(repository.prepare(call(10,"sandbox-native:one")).firstPreparation()).isFalse();
        assertThat(repository.find(new SandboxRuntimeScope(7L,20L),prepared.fact().id())).isEmpty();
        assertThatThrownBy(() -> repository.prepare(call(20,"sandbox-native:one"))).hasMessageContaining("SANDBOX_NATIVE_CALLER_NOT_CURRENT");
        assertThatThrownBy(() -> jdbc.update("update sandbox_execution set input_digest=? where id=?","b".repeat(64),prepared.fact().id()))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    @Test void anUnknownCompositeExecutionNeverGetsAnotherDispatchAfterCancellation() {
        var original=repository.prepare(call(10,"sandbox-native:uncertain")).fact();
        assertThat(repository.claim(original,HASH)).isTrue();assertThat(repository.claim(original,HASH)).isFalse();
        repository.unknown(original,"SANDBOX_NATIVE_RESPONSE_LOST");
        jdbc.update("update async_job set status='CANCELLED',attempts=2 where job_id=901");
        assertThat(repository.claim(original,HASH)).isFalse();
        assertThat(repository.find(original.call().scope(),original.id()).orElseThrow().state()).isEqualTo(SandboxNativeExecutionRepository.State.UNKNOWN);
        assertThatThrownBy(() -> jdbc.update("update sandbox_execution set state='RESERVED' where id=?",original.id()))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    @Test void aChangedPhysicalAttemptCannotDispatchTheReservedExecution() {
        var original=repository.prepare(call(10,"sandbox-native:reserved")).fact();
        jdbc.update("update async_job set attempts=2 where job_id=901");
        assertThat(repository.claim(original,HASH)).isFalse();
        assertThat(repository.find(original.call().scope(),original.id()).orElseThrow().state()).isEqualTo(SandboxNativeExecutionRepository.State.RESERVED);
    }
    @Test void aPreDispatchRejectionIsKnownButAnAlreadyDispatchedUnknownCannotUseThatPath() {
        var original=repository.prepare(call(10,"sandbox-native:pre-rejected")).fact();
        repository.knownFailure(original,"SANDBOX_NATIVE_PRE_DISPATCH_REJECTED");
        assertThat(repository.find(original.call().scope(),original.id()).orElseThrow().state()).isEqualTo(SandboxNativeExecutionRepository.State.KNOWN_FAILED);
        assertThat(repository.claim(original,HASH)).isFalse();
        var uncertain=repository.prepare(call(10,"sandbox-native:unknown-rejection")).fact();repository.claim(uncertain,HASH);repository.unknown(uncertain,"SANDBOX_NATIVE_RESPONSE_LOST");
        assertThatThrownBy(() -> repository.knownFailure(uncertain,"SANDBOX_NATIVE_PRE_DISPATCH_REJECTED")).hasMessageContaining("SANDBOX_NATIVE_ALREADY_DISPATCHED");
        assertThat(repository.find(uncertain.call().scope(),uncertain.id()).orElseThrow().state()).isEqualTo(SandboxNativeExecutionRepository.State.UNKNOWN);
    }

    @Test void aCrashAfterActualReadCompletionRecoversOnlyTheOriginalRawWithoutReexecutingAnything() {
        var original=repository.prepare(call(10,"sandbox-native:recover-raw")).fact();repository.claim(original,HASH);
        var actual=actualResult(original);repository.unknown(original,"SANDBOX_NATIVE_RESPONSE_LOST");
        jdbc.update("update async_job set status='CANCELLED',attempts=2 where job_id=901");
        long operations=jdbc.queryForObject("select count(*) from sandbox_operation",Long.class);
        var recovered=repository.findKnownResult(original).orElseThrow();
        assertThat(recovered.outputs().getFirst().bytes()).isEqualTo(actual.outputs().getFirst().bytes());
        assertThat(repository.find(original.call().scope(),original.id()).orElseThrow().state()).isEqualTo(SandboxNativeExecutionRepository.State.UNKNOWN);
        assertThat(jdbc.queryForObject("select count(*) from sandbox_operation",Long.class)).isEqualTo(operations);
        repository.returned(original,recovered);
        assertThat(repository.find(original.call().scope(),original.id()).orElseThrow().state()).isEqualTo(SandboxNativeExecutionRepository.State.RETURNED);
    }
    @Test void unresolvedOriginalReadNeverBecomesAKnownResultFromDeadlineOrCancellation() {
        var original=repository.prepare(call(10,"sandbox-native:recover-unknown")).fact();repository.claim(original,HASH);actualResult(original);
        repository.unknown(original,"SANDBOX_NATIVE_RESPONSE_LOST");
        jdbc.update("update sandbox_operation set status='UNKNOWN',provider_effect_phase='RECONCILING' where id=104");
        jdbc.update("update async_job set status='CANCELLED',attempts=2 where job_id=901");
        assertThat(repository.findKnownResult(original)).isEmpty();
        assertThat(repository.find(original.call().scope(),original.id()).orElseThrow().state()).isEqualTo(SandboxNativeExecutionRepository.State.UNKNOWN);
    }

    @Test void actualProviderDispatchRequiresTheOriginalNativeCallerAndDeadlineButCleanupRemainsAllowed() {
        var original=repository.prepare(call(10,"sandbox-native:worker-fence")).fact();repository.claim(original,HASH);actualResult(original);
        jdbc.update("delete from sandbox_operation_result where operation_id=104");
        jdbc.update("update sandbox_operation set status='IN_FLIGHT',provider_effect_phase='NOT_STARTED' where id=104");
        var guard=new JdbcSandboxNativeDispatchGuard(jdbc,tx,Clock.fixed(NOW,ZoneOffset.UTC));
        var phase=io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase.DATA_PLANE_PENDING;
        guard.requireDispatch(original.call().scope(),104L,phase);
        jdbc.update("update async_job set status='CANCELLED',attempts=2 where job_id=901");
        assertThatThrownBy(() -> guard.requireDispatch(original.call().scope(),104L,phase)).hasMessageContaining("SANDBOX_NATIVE_DISPATCH_REVOKED");
        var expired=new JdbcSandboxNativeDispatchGuard(jdbc,tx,Clock.fixed(DEADLINE,ZoneOffset.UTC));
        assertThatThrownBy(() -> expired.requireDispatch(original.call().scope(),104L,phase)).hasMessageContaining("SANDBOX_NATIVE_DISPATCH_REVOKED");
        guard.requireDispatch(original.call().scope(),104L,io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase.CLEANUP_PENDING);
        assertThat(repository.find(original.call().scope(),original.id()).orElseThrow().state()).isEqualTo(SandboxNativeExecutionRepository.State.DISPATCHED);
    }

    static io.saasforge.sandbox.application.execution.SandboxProcessSpec processSpec() {
        return new io.saasforge.sandbox.application.execution.SandboxProcessSpec("python3",java.util.List.of("runner.py"),
                new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath("workspace"),java.util.Map.of(),
                new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessLimits(1,1048576,1048576,java.time.Duration.ofSeconds(30)));
    }
    static String processDigest() {return io.saasforge.common.crypto.Sha256Digests.bytes(JsonContractSupport.canonicalJson(JsonContractSupport.strictMapper().valueToTree(processSpec())).getBytes(java.nio.charset.StandardCharsets.UTF_8));}
    @Test void anEchoedCompositeResultWithoutActualSandboxOperationsCannotBecomeKnown() {
        var original=repository.prepare(call(10,"sandbox-native:echo")).fact();repository.claim(original,HASH);
        var echoed=new io.saasforge.sandbox.application.execution.SandboxNativeExecutionResult(new io.saasforge.sandbox.application.execution.SandboxExecutionResult(
                io.saasforge.sandbox.application.execution.SandboxExecutionResult.Status.SUCCEEDED,100L,101L,103L,0,java.util.Map.of(),java.util.List.of(),java.util.Map.of(),null,false),java.util.List.of());
        assertThatThrownBy(() -> repository.returned(original,echoed)).hasMessageContaining("SANDBOX_NATIVE_RESULT_SOURCE");
        assertThat(repository.find(original.call().scope(),original.id()).orElseThrow().state()).isEqualTo(SandboxNativeExecutionRepository.State.DISPATCHED);
    }
    @Test void originalActualProcessAndReadResultsMayBeSavedAfterCancellationWithoutRevivingAnyCaller() {
        var original=repository.prepare(call(10,"sandbox-native:late-return")).fact();repository.claim(original,HASH);
        var result=actualResult(original);repository.unknown(original,"SANDBOX_NATIVE_RESPONSE_LOST");
        jdbc.update("update async_job set status='CANCELLED',attempts=2 where job_id=901");
        repository.returned(original,result);repository.returned(original,result);
        var saved=repository.find(original.call().scope(),original.id()).orElseThrow().result();
        assertThat(saved.outputs()).singleElement().satisfies(output -> assertThat(output.bytes()).isEqualTo(result.outputs().getFirst().bytes()));
        var json=JsonContractSupport.strictMapper();
        assertThat(JsonContractSupport.canonicalJson(json.readTree(json.writeValueAsString(saved))))
                .isEqualTo(JsonContractSupport.canonicalJson(json.readTree(json.writeValueAsString(result))));
        assertThat(jdbc.queryForObject("select status from async_job where job_id=901",String.class)).isEqualTo("CANCELLED");
        assertThat(repository.claim(original,HASH)).isFalse();
    }
    @Test void changedReturnedBodyOrMissingOwnedSourceIsRejectedBeforeTheNativeResultIsSaved() {
        var original=repository.prepare(call(10,"sandbox-native:body")).fact();repository.claim(original,HASH);var actual=actualResult(original);
        byte[] forged="forged".getBytes(java.nio.charset.StandardCharsets.UTF_8);var file=actual.outputs().getFirst();
        var changed=new io.saasforge.sandbox.application.execution.SandboxNativeExecutionResult(actual.execution(),java.util.List.of(
                new io.saasforge.sandbox.application.file.SandboxFileReadResult(file.sandboxId(),file.statOperationId(),file.readOperationIds(),file.path(),forged,forged.length,
                        "sha256:"+io.saasforge.common.crypto.Sha256Digests.bytes(forged))));
        assertThatThrownBy(() -> repository.returned(original,changed)).hasMessageContaining("SANDBOX_NATIVE_RESULT_SOURCE");
        assertThat(repository.find(original.call().scope(),original.id()).orElseThrow().state()).isEqualTo(SandboxNativeExecutionRepository.State.DISPATCHED);
        jdbc.update("delete from sandbox_operation_result where operation_id=104");
        assertThatThrownBy(() -> repository.returned(original,actual)).hasMessageContaining("SANDBOX_NATIVE_RESULT_SOURCE");
    }
    io.saasforge.sandbox.application.execution.SandboxNativeExecutionResult actualResult(SandboxNativeExecutionRepository.Fact original) {
        String tag="sha256:"+HASH;var now=Timestamp.from(NOW);var json=JsonContractSupport.strictMapper();
        jdbc.update("""
                insert into sandbox_instance(id,tenant_id,source_app_id,owner_type,owner_ref,template_code,template_version,template_digest,
                    profile_code,profile_version,profile_digest,provider_code,protocol_version,provider_route_digest,provider_session_version,status,fencing_token,expires_at,created_at,updated_at,version_no)
                values (100,7,10,'TEST_EXECUTION','actual-owner','python',1,?,'small',1,?,'controlled','v1',?,0,'TERMINATED',0,?,?,?,0)
                """,tag,tag,tag,now,now,now);
        jdbc.update("update sandbox_instance set provider_binding_format='json',provider_binding_payload='{}',provider_binding_digest=?,provider_binding_prepared_at=?,provider_scope_tag='fixture',provider_instance_reference='actual-instance' where id=100",tag,now);
        jdbc.update("insert into sandbox_process(id,tenant_id,source_app_id,sandbox_id,operation_id,provider_binding_digest,provider_process_id,status,exit_code,created_at,updated_at,version_no) values (101,7,10,100,102,?,'actual-process','EXITED',0,?,?,0)",tag,now,now);
        var instance=new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference("actual-instance");
        var path=new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath("workspace/result.json");var spec=processSpec();
        var start=new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessStartRequest(instance,101L,spec.executable(),spec.args(),spec.cwd(),spec.environmentLiterals(),spec.limits(),false);
        var wait=new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessWaitRequest(instance,101L,
                new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderProcessReference("actual-process"),java.time.Duration.ofSeconds(20));
        var read=new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileReadRequest(instance,path,0,65536);
        var stat=new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileStatRequest(instance,path);
        var requests=new io.saasforge.sandbox.application.SandboxProviderRequestCodec(json);
        String body="{\"actual\":\"sandbox-return\"}";byte[] bytes=body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String bodyDigest="sha256:"+io.saasforge.common.crypto.Sha256Digests.bytes(bytes);
        var processPayload=java.util.Map.<String,Object>of("logicalProcessId","101","providerProcessId","actual-process","status","EXITED","exitCode",0);
        var readPayload=java.util.Map.<String,Object>of("bytesBase64",java.util.Base64.getEncoder().encodeToString(bytes),"offset",0,"eof",true,"chunkDigest",bodyDigest);
        for(var entry:java.util.List.of(new Object[]{102L,"PROCESS_START",start,processPayload},new Object[]{103L,"PROCESS_WAIT",wait,processPayload},new Object[]{104L,"FILE_READ",read,readPayload},new Object[]{105L,"FILE_STAT",stat,java.util.Map.of()})) {
            long id=(Long)entry[0];String type=(String)entry[1];String raw=requests.encode(io.saasforge.sandbox.core.runtime.SandboxOperationType.valueOf(type),
                    (io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderRequest)entry[2]);
            String requestHash="sha256:"+io.saasforge.common.crypto.Sha256Digests.bytes(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            String nativeKey="native-sandbox:"+original.id();
            String purpose=type.equals("PROCESS_START")?":process-start":type.equals("PROCESS_WAIT")?":process-wait":
                    type.equals("FILE_STAT")?":output-read:workspace/result.json:file-stat:workspace/result.json":":output-read:workspace/result.json:file-read:workspace/result.json:0";
            jdbc.update("""
                    insert into sandbox_operation(id,tenant_id,source_app_id,sandbox_id,operation_type,status,idempotency_key,request_json,request_digest,fencing_token,created_at,updated_at,version_no,
                        provider_effect_phase,requested_by_type,request_execution_reference,request_reason)
                    values (?,7,10,100,?,'SUCCEEDED',?,?::jsonb,?,0,?,?,0,'COMPLETE','SYSTEM',?,'NATIVE_EXECUTION')
                    """,id,type,nativeKey+purpose,raw,requestHash,now,now,"sandbox-execution:"+original.id());
            var aggregate=io.saasforge.sandbox.core.runtime.SandboxOperation.pending(id,original.call().scope(),100L,
                    io.saasforge.sandbox.core.runtime.SandboxOperationType.valueOf(type),requestHash,nativeKey+purpose,NOW);
            io.saasforge.sandbox.provider.SandboxProviderResultPayload actualPayload=type.equals("FILE_READ")?
                    new io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileReadResult(bytes,0,true,bodyDigest):type.equals("FILE_STAT")?
                    new io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileStat(path,false,bytes.length,bodyDigest):
                    new io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderProcessView(101L,"actual-process","EXITED",0);
            var actualRecord=new io.saasforge.sandbox.application.SandboxOperationResultCodec(json).record(aggregate,actualPayload,NOW);
            String payload=actualRecord.payloadJson();
            jdbc.update("""
                    insert into sandbox_operation_result(id,tenant_id,source_app_id,sandbox_id,operation_id,process_id,operation_type,payload_kind,payload_digest,payload_json,created_at)
                    values (?,7,10,100,?,?,?, ?,?,?::jsonb,?)
                    """,id+1000,id,(type.equals("FILE_READ") || type.equals("FILE_STAT"))?null:101L,type,actualRecord.payloadKind(),
                    actualRecord.payloadDigest(),payload,now);
        }
        var execution=new io.saasforge.sandbox.application.execution.SandboxExecutionResult(io.saasforge.sandbox.application.execution.SandboxExecutionResult.Status.SUCCEEDED,
                100L,101L,103L,0,processPayload,java.util.List.of(),java.util.Map.of(),null,false);
        var output=new io.saasforge.sandbox.application.file.SandboxFileReadResult(100L,105L,java.util.List.of(104L),path,bytes,bytes.length,bodyDigest);
        return new io.saasforge.sandbox.application.execution.SandboxNativeExecutionResult(execution,java.util.List.of(output));
    }

}

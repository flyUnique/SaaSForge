package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.sandbox.application.execution.SandboxNativeExecutionResult;
import io.saasforge.sandbox.application.execution.SandboxNativeExecutionCall;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxNativeExecutionRepository;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

public final class JdbcSandboxNativeExecutionRepository implements SandboxNativeExecutionRepository {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ObjectMapper json=JsonContractSupport.strictMapper();
    private final Supplier<Long> ids;
    private final Clock clock;
    public JdbcSandboxNativeExecutionRepository(JdbcTemplate jdbc,TransactionTemplate transactions,ObjectMapper json,Supplier<Long> ids,Clock clock) {
        this.jdbc=Objects.requireNonNull(jdbc); this.transactions=Objects.requireNonNull(transactions); Objects.requireNonNull(json);
        this.ids=Objects.requireNonNull(ids); this.clock=Objects.requireNonNull(clock);
    }
    @Override public Preparation prepare(SandboxNativeExecutionCall call) {
        Objects.requireNonNull(call);
        return transactions.execute(status -> {
            var scope=call.scope();
            jdbc.queryForObject("select pg_advisory_xact_lock(hashtextextended(?,0))",Object.class,
                    "sandbox-native:"+scope.tenantId()+":"+scope.sourceAppId()+":"+call.callIdentity());
            var existing=jdbc.queryForList("select * from sandbox_execution where tenant_id=? and source_app_id=? and call_identity=? for update",
                    scope.tenantId(),scope.sourceAppId(),call.callIdentity());
            if(!existing.isEmpty()) {var saved=fact(existing.getFirst());require(saved.call().digest().equals(call.digest()),"SANDBOX_NATIVE_CALL_IMMUTABLE");return new Preparation(saved,false);}
            require(currentCaller(call),"SANDBOX_NATIVE_CALLER_NOT_CURRENT");
            Long id=ids.get();require(id!=null && id>0,"SANDBOX_NATIVE_ID_INVALID");var now=Timestamp.from(clock.instant());
            jdbc.update("""
                    insert into sandbox_execution(id,tenant_id,source_app_id,call_identity,job_id,job_attempt,target_code,target_version,input_digest,target_binding_digest,
                        call_snapshot,call_digest,producer_token,state,requested_by_type,requested_by_id,execution_reference,issued_at,deadline,created_at,updated_at)
                    values (?,?,?,?,?,?,?,?,?,?,?::jsonb,?,?,'RESERVED',?,?,?,?,?,?,?)
                    """,id,scope.tenantId(),scope.sourceAppId(),call.callIdentity(),call.jobId(),call.jobAttempt(),call.targetCode(),call.targetVersion(),call.inputDigest(),call.targetBindingDigest(),
                    canonical(call),call.digest(),UUID.randomUUID().toString(),call.requestedBy().actorType().name(),call.requestedBy().actorId(),call.executionReference(),
                    Timestamp.from(call.issuedAt()),Timestamp.from(call.deadline()),now,now);
            return new Preparation(find(scope,id).orElseThrow(),true);
        });
    }
    @Override public Optional<Fact> find(SandboxRuntimeScope scope,Long id) {
        Objects.requireNonNull(scope);require(id!=null && id>0,"SANDBOX_NATIVE_ID_INVALID");
        var rows=jdbc.queryForList("select * from sandbox_execution where tenant_id=? and source_app_id=? and id=?",scope.tenantId(),scope.sourceAppId(),id);
        return rows.isEmpty()?Optional.empty():Optional.of(fact(rows.getFirst()));
    }
    @Override public Optional<SandboxNativeExecutionResult> findKnownResult(Fact original) {
        var current=find(original.call().scope(),original.id()).orElseThrow(() -> new IllegalStateException("SANDBOX_NATIVE_SOURCE_MISSING"));
        require(current.call().digest().equals(original.call().digest()) && current.producerToken().equals(original.producerToken()),"SANDBOX_NATIVE_ORIGIN_DRIFT");
        if(current.state()==State.RETURNED)return Optional.of(current.result());
        if(current.state()!=State.DISPATCHED && current.state()!=State.UNKNOWN)return Optional.empty();
        return new SandboxNativeExecutionResultRecovery(jdbc).find(current);
    }
    @Override public boolean claim(Fact original,String digest) {
        require(digest!=null && digest.matches("[a-f0-9]{64}"),"SANDBOX_NATIVE_COMMAND_DIGEST_INVALID");
        return Boolean.TRUE.equals(transactions.execute(status -> {
            if(!currentCaller(original.call()))return false;
            var fact=locked(original);if(fact.state()!=State.RESERVED)return false;var scope=original.call().scope();
            return jdbc.update("update sandbox_execution set state='DISPATCHED',command_digest=?,updated_at=? where tenant_id=? and source_app_id=? and id=? and state='RESERVED'",
                    digest,Timestamp.from(clock.instant()),scope.tenantId(),scope.sourceAppId(),original.id())==1;
        }));
    }
    @Override public void unknown(Fact original,String code) {
        require(code!=null && code.matches("[A-Z][A-Z0-9_]{0,127}"),"SANDBOX_NATIVE_SAFE_CODE_REQUIRED");
        transactions.executeWithoutResult(status -> {
            var fact=locked(original);if(fact.state()==State.UNKNOWN || fact.state()==State.RETURNED || fact.state()==State.KNOWN_FAILED)return;
            require(fact.state()==State.DISPATCHED,"SANDBOX_NATIVE_NOT_DISPATCHED");var now=Timestamp.from(clock.instant());var scope=original.call().scope();
            jdbc.update("update sandbox_execution set state='UNKNOWN',unknown_code=?,unknown_at=?,updated_at=? where tenant_id=? and source_app_id=? and id=?",
                    code,now,now,scope.tenantId(),scope.sourceAppId(),original.id());
        });
    }
    /** Only a rejection before this source was ever dispatched may use this path. UNKNOWN needs actual original result proof. */
    @Override public void knownFailure(Fact original,String code) {
        require(code!=null && code.matches("[A-Z][A-Z0-9_]{0,127}"),"SANDBOX_NATIVE_SAFE_CODE_REQUIRED");
        transactions.executeWithoutResult(status -> {
            var current=locked(original);
            if(current.state()==State.KNOWN_FAILED) {require(code.equals(current.failureCode()),"SANDBOX_NATIVE_FAILURE_IMMUTABLE");return;}
            require(current.state()==State.RESERVED,"SANDBOX_NATIVE_ALREADY_DISPATCHED");
            var scope=original.call().scope();var now=Timestamp.from(clock.instant());
            jdbc.update("update sandbox_execution set state='KNOWN_FAILED',failure_code=?,completed_at=?,updated_at=? where tenant_id=? and source_app_id=? and id=?",
                    code,now,now,scope.tenantId(),scope.sourceAppId(),original.id());
        });
    }
    @Override public void returned(Fact original,SandboxNativeExecutionResult result) {
        Objects.requireNonNull(result);String raw=canonical(result);
        require(raw.getBytes(StandardCharsets.UTF_8).length<=2097152,"SANDBOX_NATIVE_RESULT_TOO_LARGE");
        String digest=Sha256Digests.bytes(raw.getBytes(StandardCharsets.UTF_8));
        transactions.executeWithoutResult(status -> {
            var current=locked(original);
            new SandboxNativeExecutionResultProof(jdbc).verify(current,result);
            if(current.state()==State.RETURNED) {require(digest.equals(current.resultDigest()),"SANDBOX_NATIVE_RESULT_IMMUTABLE");return;}
            require(current.state()==State.DISPATCHED || current.state()==State.UNKNOWN,"SANDBOX_NATIVE_NOT_DISPATCHED");
            var scope=original.call().scope();var now=Timestamp.from(clock.instant());
            jdbc.update("""
                    update sandbox_execution set state='RETURNED',result_snapshot=?::jsonb,result_digest=?,sandbox_id=?,process_id=?,operation_id=?,completed_at=?,updated_at=?
                    where tenant_id=? and source_app_id=? and id=?
                    """,raw,digest,result.execution().sandboxId(),result.execution().processId(),result.execution().operationId(),now,now,scope.tenantId(),scope.sourceAppId(),original.id());
        });
    }
    private Fact locked(Fact original) {
        var scope=original.call().scope();var rows=jdbc.queryForList("select * from sandbox_execution where tenant_id=? and source_app_id=? and id=? for update",scope.tenantId(),scope.sourceAppId(),original.id());
        require(rows.size()==1,"SANDBOX_NATIVE_SOURCE_MISSING");var fact=fact(rows.getFirst());
        require(fact.call().digest().equals(original.call().digest()) && fact.producerToken().equals(original.producerToken()),"SANDBOX_NATIVE_PRODUCER_CHANGED");return fact;
    }
    private boolean currentCaller(SandboxNativeExecutionCall call) {
        if(!call.deadline().isAfter(clock.instant()))return false;
        return !jdbc.queryForList("""
                select job_id from async_job where tenant_id=? and source_app_id=? and execution_scope='APP' and job_id=?
                    and status='RUNNING' and attempts=? and timeout_at>=? for update
                """,call.scope().tenantId(),call.scope().sourceAppId(),call.jobId(),call.jobAttempt(),Timestamp.from(call.deadline())).isEmpty();
    }
    private Fact fact(Map<String,Object> row) {
        var call=json.readValue(row.get("call_snapshot").toString(),SandboxNativeExecutionCall.class);var scope=call.scope();
        require(call.digest().equals(row.get("call_digest")) && scope.tenantId().equals(((Number)row.get("tenant_id")).longValue())
                && scope.sourceAppId().equals(((Number)row.get("source_app_id")).longValue()) && call.callIdentity().equals(row.get("call_identity"))
                && call.jobId().equals(((Number)row.get("job_id")).longValue()) && call.jobAttempt()==((Number)row.get("job_attempt")).intValue()
                && call.targetCode().equals(row.get("target_code")) && call.targetVersion().equals(row.get("target_version")) && call.inputDigest().equals(row.get("input_digest"))
                && call.targetBindingDigest().equals(row.get("target_binding_digest")) && call.executionReference().equals(row.get("execution_reference"))
                && call.requestedBy().actorType().name().equals(row.get("requested_by_type")) && Objects.equals(call.requestedBy().actorId(),row.get("requested_by_id"))
                && call.issuedAt().equals(((Timestamp)row.get("issued_at")).toInstant()) && call.deadline().equals(((Timestamp)row.get("deadline")).toInstant()),"SANDBOX_NATIVE_ORIGIN_CORRUPT");
        var result=row.get("result_snapshot")==null?null:json.readValue(row.get("result_snapshot").toString(),SandboxNativeExecutionResult.class);
        if(result!=null)require(Sha256Digests.bytes(canonical(result).getBytes(StandardCharsets.UTF_8)).equals(row.get("result_digest")),"SANDBOX_NATIVE_RESULT_CORRUPT");
        var fact=new Fact(((Number)row.get("id")).longValue(),call,(String)row.get("producer_token"),State.valueOf(row.get("state").toString()),(String)row.get("command_digest"),
                result,(String)row.get("result_digest"),(String)row.get("failure_code"),(String)row.get("unknown_code"));
        if(result!=null) {
            require(result.execution().sandboxId().equals(((Number)row.get("sandbox_id")).longValue()) && result.execution().processId().equals(((Number)row.get("process_id")).longValue())
                    && result.execution().operationId().equals(((Number)row.get("operation_id")).longValue()),"SANDBOX_NATIVE_RESULT_CORRUPT");
            new SandboxNativeExecutionResultProof(jdbc).verify(fact,result);
        }
        return fact;
    }
    private String canonical(Object value) {return JsonContractSupport.canonicalJson(json.readTree(json.writeValueAsString(value)));}
    private static void require(boolean value,String code) {if(!value)throw new IllegalStateException(code);}
}

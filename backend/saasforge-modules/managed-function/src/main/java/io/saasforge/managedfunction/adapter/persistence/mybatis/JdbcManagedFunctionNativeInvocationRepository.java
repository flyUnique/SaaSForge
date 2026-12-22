package io.saasforge.managedfunction.adapter.persistence.mybatis;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.managedfunction.domain.ManagedFunctionNativeCall;
import io.saasforge.managedfunction.port.ManagedFunctionNativeInvocationRepository;
import io.saasforge.security.ExecutionScope;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

public final class JdbcManagedFunctionNativeInvocationRepository implements ManagedFunctionNativeInvocationRepository {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ObjectMapper json=JsonContractSupport.strictMapper();
    private final Supplier<Long> ids;
    private final Clock clock;
    public JdbcManagedFunctionNativeInvocationRepository(JdbcTemplate jdbc,TransactionTemplate transactions,ObjectMapper json,Supplier<Long> ids,Clock clock) {
        this.jdbc=Objects.requireNonNull(jdbc); this.transactions=Objects.requireNonNull(transactions); Objects.requireNonNull(json);
        this.ids=Objects.requireNonNull(ids); this.clock=Objects.requireNonNull(clock);
    }
    @Override public Preparation prepare(ManagedFunctionNativeCall call) {
        Objects.requireNonNull(call);
        return transactions.execute(status -> {
            jdbc.queryForObject("select pg_advisory_xact_lock(hashtextextended(?,0))",Object.class,
                    "managed-function:"+call.tenantId()+":"+call.sourceAppId()+":"+call.callIdentity());
            var existing=jdbc.queryForList("select * from managed_function_invocation where tenant_id=? and source_app_id=? and call_identity=? for update",
                    call.tenantId(),call.sourceAppId(),call.callIdentity());
            if(!existing.isEmpty()) { var fact=fact(existing.getFirst()); require(fact.call().digest().equals(call.digest()),"FUNCTION_NATIVE_CALL_IMMUTABLE"); return new Preparation(fact,false); }
            require(currentCaller(call),"FUNCTION_NATIVE_CALLER_NOT_CURRENT");
            var now=Timestamp.from(clock.instant()); Long id=ids.get();
            jdbc.update("""
                    insert into managed_function_invocation(id,tenant_id,source_app_id,call_identity,job_id,job_attempt,function_code,input_digest,target_binding_digest,
                        call_snapshot,call_digest,producer_token,state,requested_by_type,requested_by_id,execution_reference,issued_at,deadline,created_at,updated_at)
                    values (?,?,?,?,?,?,?,?,?,?::jsonb,?,?,'RESERVED',?,?,?,?,?,?,?)
                    """,id,call.tenantId(),call.sourceAppId(),call.callIdentity(),call.jobId(),call.jobAttempt(),call.functionCode(),call.inputDigest(),call.targetBindingDigest(),
                    canonical(call),call.digest(),UUID.randomUUID().toString(),call.requestedBy().actorType().name(),call.requestedBy().actorId(),call.executionReference(),
                    Timestamp.from(call.issuedAt()),Timestamp.from(call.deadline()),now,now);
            return new Preparation(find(call.tenantId(),call.sourceAppId(),id).orElseThrow(),true);
        });
    }
    @Override public Optional<Fact> find(Long tenant,Long app,Long id) {
        ExecutionScope.APP.validate(tenant,app); require(id!=null && id>0,"FUNCTION_NATIVE_ID_INVALID");
        var rows=jdbc.queryForList("select * from managed_function_invocation where tenant_id=? and source_app_id=? and id=?",tenant,app,id);
        return rows.isEmpty()?Optional.empty():Optional.of(fact(rows.getFirst()));
    }
    @Override public boolean claim(Fact original) {
        return Boolean.TRUE.equals(transactions.execute(status -> {
            if(!currentCaller(original.call())) return false;
            var fact=locked(original); if(fact.state()!=State.RESERVED) return false;
            return jdbc.update("update managed_function_invocation set state='DISPATCHED',updated_at=? where tenant_id=? and source_app_id=? and id=? and state='RESERVED'",
                    Timestamp.from(clock.instant()),original.call().tenantId(),original.call().sourceAppId(),original.id())==1;
        }));
    }
    @Override public void returned(Fact original,JsonNode output,String runtimeRequestId) {
        Objects.requireNonNull(output); String raw=canonical(output); require(raw.getBytes(StandardCharsets.UTF_8).length<=1048576,"FUNCTION_NATIVE_RESULT_TOO_LARGE");
        String digest=Sha256Digests.bytes(raw.getBytes(StandardCharsets.UTF_8));
        require(runtimeRequestId==null || runtimeRequestId.length()<=256,"FUNCTION_NATIVE_RUNTIME_ID_INVALID");
        transactions.executeWithoutResult(status -> {
            var fact=locked(original);
            if(fact.state()==State.RETURNED) {
                // Inline response and protected callback may carry different transport receipt labels.
                // The immutable call and body identify the same result; retain the first actual receipt unchanged.
                require(digest.equals(fact.outputDigest()),"FUNCTION_NATIVE_RETURN_IMMUTABLE");
                return;
            }
            require(fact.state()==State.DISPATCHED || fact.state()==State.UNKNOWN,"FUNCTION_NATIVE_NOT_DISPATCHED");
            var now=Timestamp.from(clock.instant());
            jdbc.update("update managed_function_invocation set state='RETURNED',output_payload=?::jsonb,output_digest=?,runtime_request_id=?,completed_at=?,updated_at=? where tenant_id=? and source_app_id=? and id=?",
                    raw,digest,runtimeRequestId,now,now,original.call().tenantId(),original.call().sourceAppId(),original.id());
        });
    }
    @Override public void knownFailure(Fact original,String code,boolean retryable) {
        safe(code); transactions.executeWithoutResult(status -> {
            var fact=locked(original);
            if(fact.state()==State.KNOWN_FAILED) { require(code.equals(fact.failureCode()) && Objects.equals(retryable,fact.failureRetryable()),"FUNCTION_NATIVE_FAILURE_IMMUTABLE"); return; }
            require(fact.state()==State.RESERVED || fact.state()==State.DISPATCHED || fact.state()==State.UNKNOWN,"FUNCTION_NATIVE_TERMINAL");
            var now=Timestamp.from(clock.instant());
            jdbc.update("update managed_function_invocation set state='KNOWN_FAILED',failure_code=?,failure_retryable=?,completed_at=?,updated_at=? where tenant_id=? and source_app_id=? and id=?",
                    code,retryable,now,now,original.call().tenantId(),original.call().sourceAppId(),original.id());
        });
    }
    @Override public void unknown(Fact original,String code) {
        safe(code); transactions.executeWithoutResult(status -> {
            var fact=locked(original); if(fact.state()==State.UNKNOWN || fact.state()==State.RETURNED || fact.state()==State.KNOWN_FAILED) return;
            require(fact.state()==State.DISPATCHED,"FUNCTION_NATIVE_NOT_DISPATCHED"); var now=Timestamp.from(clock.instant());
            jdbc.update("update managed_function_invocation set state='UNKNOWN',unknown_code=?,unknown_at=?,updated_at=? where tenant_id=? and source_app_id=? and id=?",
                    code,now,now,original.call().tenantId(),original.call().sourceAppId(),original.id());
        });
    }
    private Fact locked(Fact original) {
        var call=original.call(); var rows=jdbc.queryForList("select * from managed_function_invocation where tenant_id=? and source_app_id=? and id=? for update",call.tenantId(),call.sourceAppId(),original.id());
        require(rows.size()==1,"FUNCTION_NATIVE_NOT_FOUND"); var fact=fact(rows.getFirst());
        require(fact.call().digest().equals(call.digest()) && fact.producerToken().equals(original.producerToken()),"FUNCTION_NATIVE_PRODUCER_CHANGED"); return fact;
    }
    private boolean currentCaller(ManagedFunctionNativeCall call) {
        if(!call.deadline().isAfter(clock.instant())) return false;
        return !jdbc.queryForList("""
                select job_id from async_job where tenant_id=? and source_app_id=? and execution_scope='APP' and job_id=?
                    and status='RUNNING' and attempts=? and timeout_at>=? for update
                """,call.tenantId(),call.sourceAppId(),call.jobId(),call.jobAttempt(),Timestamp.from(call.deadline())).isEmpty();
    }
    private Fact fact(Map<String,Object> row) {
        var call=json.readValue(row.get("call_snapshot").toString(),ManagedFunctionNativeCall.class);
        require(call.digest().equals(row.get("call_digest")) && call.tenantId().equals(((Number)row.get("tenant_id")).longValue())
                && call.sourceAppId().equals(((Number)row.get("source_app_id")).longValue()) && call.callIdentity().equals(row.get("call_identity"))
                && call.jobId().equals(((Number)row.get("job_id")).longValue()) && call.jobAttempt()==((Number)row.get("job_attempt")).intValue()
                && call.functionCode().equals(row.get("function_code")) && call.inputDigest().equals(row.get("input_digest"))
                && call.targetBindingDigest().equals(row.get("target_binding_digest")) && call.executionReference().equals(row.get("execution_reference"))
                && call.requestedBy().actorType().name().equals(row.get("requested_by_type")) && Objects.equals(call.requestedBy().actorId(),row.get("requested_by_id"))
                && call.issuedAt().equals(((Timestamp)row.get("issued_at")).toInstant()) && call.deadline().equals(((Timestamp)row.get("deadline")).toInstant()),"FUNCTION_NATIVE_ORIGIN_CORRUPT");
        JsonNode output=row.get("output_payload")==null?null:json.readTree(row.get("output_payload").toString()); String digest=(String)row.get("output_digest");
        if(output!=null) require(Sha256Digests.bytes(canonical(output).getBytes(StandardCharsets.UTF_8)).equals(digest),"FUNCTION_NATIVE_RESULT_CORRUPT");
        return new Fact(((Number)row.get("id")).longValue(),call,(String)row.get("producer_token"),State.valueOf(row.get("state").toString()),output,digest,
                (String)row.get("runtime_request_id"),(String)row.get("failure_code"),(Boolean)row.get("failure_retryable"),(String)row.get("unknown_code"));
    }
    private String canonical(Object value) { return JsonContractSupport.canonicalJson(json.valueToTree(value)); }
    private static void safe(String value) { require(value!=null && value.matches("[A-Z][A-Z0-9_]{0,127}"),"FUNCTION_NATIVE_SAFE_CODE_REQUIRED"); }
    private static void require(boolean condition,String code) { if(!condition) throw new IllegalStateException(code); }
}

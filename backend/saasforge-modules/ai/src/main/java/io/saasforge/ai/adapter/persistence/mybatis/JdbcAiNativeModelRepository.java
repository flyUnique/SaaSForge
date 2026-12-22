package io.saasforge.ai.adapter.persistence.mybatis;

import io.saasforge.ai.core.AiInvocationAttempt;
import io.saasforge.ai.core.AiInvocationAttemptStatus;
import io.saasforge.ai.core.AiInvocationPayloadContext;
import io.saasforge.ai.core.AiInvocationType;
import io.saasforge.ai.core.AiNativeModelCall;
import io.saasforge.ai.core.AiPayloadDigest;
import io.saasforge.ai.core.AiStoredPayload;
import io.saasforge.ai.port.AiInvocationDebugRepository;
import io.saasforge.ai.port.AiInvocationPayloadCodec;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.ai.port.AiNativeModelRepository;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.security.ExecutionScope;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Native phases on the AI-owned invocation. Old terminal invocation attempts are never replayed or rewritten. */
public final class JdbcAiNativeModelRepository implements AiNativeModelRepository {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final ObjectMapper json;
    private final Supplier<Long> ids;
    private final Clock clock;
    private final AiInvocationPayloadCodec payloads;
    private final AiInvocationDebugRepository attempts;
    private final Duration retention;
    public JdbcAiNativeModelRepository(JdbcTemplate jdbc,TransactionTemplate tx,ObjectMapper json,Supplier<Long> ids,Clock clock,
            AiInvocationPayloadCodec payloads,AiInvocationDebugRepository attempts,Duration retention) {
        this.jdbc=Objects.requireNonNull(jdbc);this.tx=Objects.requireNonNull(tx);this.json=Objects.requireNonNull(json);this.ids=Objects.requireNonNull(ids);
        this.clock=Objects.requireNonNull(clock);this.payloads=Objects.requireNonNull(payloads);this.attempts=Objects.requireNonNull(attempts);this.retention=Objects.requireNonNull(retention);
        require(!retention.isNegative() && !retention.isZero(),"AI_NATIVE_RETENTION_INVALID");
    }
    @Override public Preparation prepare(AiNativeModelCall call,AiModelRequest request) {
        call.validateRequest(request);
        return tx.execute(status -> {
            var existing=jdbc.queryForList("select * from ai_invocation where tenant_id=? and source_app_id=? and native_call_identity=?",call.tenantId(),call.sourceAppId(),call.callIdentity());
            if(!existing.isEmpty()) {var fact=fact(existing.getFirst());require(fact.call().equals(call),"AI_NATIVE_CALL_IMMUTABLE");return new Preparation(fact,false);}
            require(currentCaller(call),"AI_NATIVE_CALLER_NOT_CURRENT");
            String snapshot=call.canonicalSnapshot();require(snapshot.getBytes(StandardCharsets.UTF_8).length<=262144,"AI_NATIVE_CALL_TOO_LARGE");
            require(canonical(request).getBytes(StandardCharsets.UTF_8).length<=1048576,"AI_NATIVE_REQUEST_TOO_LARGE");
            Long id=ids.get();var encoded=payloads.encode(context(call,id,AiInvocationPayloadContext.Purpose.REQUEST),json.valueToTree(request));var now=Timestamp.from(clock.instant());
            int inserted=jdbc.update("""
                    insert into ai_invocation(id,tenant_id,source_app_id,invocation_type,biz_type,biz_id,provider_code,model_name,idempotency_key,status,attempt_count,
                        next_attempt_at,request_payload,request_digest,retention_expires_at,created_at,updated_at,expired_reclaim_allowed,
                        native_call_identity,native_call_snapshot,native_call_digest,native_state,native_producer_token,native_requested_by_type,native_requested_by_id)
                    values (?,?,?,'AGENT_MODEL_TURN','NATIVE_MODEL_TURN',?,?,?,?,'PENDING',0,?,?,?,?,?,?,false,?,?::jsonb,?,'RESERVED',?,?,?)
                    on conflict(tenant_id,source_app_id,native_call_identity) where native_call_identity is not null do nothing
                    """,id,call.tenantId(),call.sourceAppId(),call.callIdentity(),call.target().profile().providerCode(),call.target().profile().modelName(),"native:"+call.callIdentity(),
                    now,encoded.payload(),encoded.fingerprint().digest(),Timestamp.from(clock.instant().plus(retention)),now,now,call.callIdentity(),snapshot,call.digest(),UUID.randomUUID().toString(),
                    call.origin().requestedBy().actorType().name(),call.origin().requestedBy().actorId());
            var rows=jdbc.queryForList("select * from ai_invocation where tenant_id=? and source_app_id=? and native_call_identity=?",call.tenantId(),call.sourceAppId(),call.callIdentity());
            require(rows.size()==1,"AI_NATIVE_PREPARATION_MISSING");var saved=fact(rows.getFirst());require(saved.call().equals(call),"AI_NATIVE_CALL_IMMUTABLE");return new Preparation(saved,inserted==1);
        });
    }
    @Override public Optional<Fact> find(Long tenant,Long app,Long id) {
        ExecutionScope.APP.validate(tenant,app);require(id!=null && id>0,"AI_NATIVE_ID_INVALID");
        var rows=jdbc.queryForList("select * from ai_invocation where tenant_id=? and source_app_id=? and id=? and native_call_identity is not null",tenant,app,id);
        return rows.isEmpty()?Optional.empty():Optional.of(fact(rows.getFirst()));
    }
    @Override public boolean claim(Fact original) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            var row=locked(original);var fact=fact(row);if(fact.state()!=State.RESERVED || !currentCaller(fact.call()) || !"PENDING".equals(row.get("status")))return false;
            var call=fact.call();var now=clock.instant();
            jdbc.update("""
                    update ai_invocation set native_state='DISPATCHED',status='RUNNING',attempt_count=1,lease_expires_at=?,next_attempt_at=null,last_attempt_at=?,updated_at=?,version_no=version_no+1
                    where tenant_id=? and source_app_id=? and id=?
                    """,Timestamp.from(call.deadline()),Timestamp.from(now),Timestamp.from(now),call.tenantId(),call.sourceAppId(),fact.id());
            attempts.startAttempt(new AiInvocationAttempt(ids.get(),call.sourceAppId(),call.tenantId(),fact.id(),1,AiInvocationAttemptStatus.RUNNING,null,null,"{}",now,null,null));return true;
        }));
    }
    @Override public void returned(Fact original,AiModelResponse response) {
        Objects.requireNonNull(response);require(canonical(response).getBytes(StandardCharsets.UTF_8).length<=20971520,"AI_NATIVE_RESPONSE_TOO_LARGE");
        var stored=payloads.encode(context(original.call(),original.id(),AiInvocationPayloadContext.Purpose.RESPONSE),json.valueToTree(response));
        tx.executeWithoutResult(status -> {
            var row=locked(original);var current=fact(row);
            if(current.state()==State.RETURNED) {require(current.resultDigest().equals(stored.fingerprint().digest()),"AI_NATIVE_RETURN_IMMUTABLE");return;}
            require(current.state()==State.DISPATCHED || current.state()==State.UNKNOWN,"AI_NATIVE_NOT_DISPATCHED");
            var call=current.call();var now=clock.instant();
            jdbc.update("""
                    update ai_invocation set native_state='RETURNED',native_returned_payload=?,native_returned_digest=?,native_returned_at=?,updated_at=?,version_no=version_no+1
                    where tenant_id=? and source_app_id=? and id=?
                    """,stored.payload(),stored.fingerprint().digest(),Timestamp.from(now),Timestamp.from(now),call.tenantId(),call.sourceAppId(),current.id());
            if("RUNNING".equals(row.get("status"))) {
                jdbc.update("update ai_invocation set status='SUCCEEDED',lease_expires_at=null,completed_at=?,provider_request_id=?,provider_error_code=null where tenant_id=? and source_app_id=? and id=?",
                        Timestamp.from(now),response.providerRequestId(),call.tenantId(),call.sourceAppId(),current.id());
                finish(current,AiInvocationAttemptStatus.SUCCEEDED,response.providerRequestId(),null);
            }
        });
    }
    @Override public void knownFailure(Fact original,String code,boolean retryable) {
        safe(code);tx.executeWithoutResult(status -> {
            var row=locked(original);var current=fact(row);
            if(current.state()==State.KNOWN_FAILED) {require(code.equals(current.failureCode()) && retryable==current.failureRetryable(),"AI_NATIVE_FAILURE_IMMUTABLE");return;}
            require(current.state()==State.RESERVED || current.state()==State.DISPATCHED || current.state()==State.UNKNOWN,"AI_NATIVE_TERMINAL");
            var call=current.call();var now=Timestamp.from(clock.instant());
            jdbc.update("update ai_invocation set native_state='KNOWN_FAILED',native_failure_code=?,native_failure_retryable=?,updated_at=?,version_no=version_no+1 where tenant_id=? and source_app_id=? and id=?",
                    code,retryable,now,call.tenantId(),call.sourceAppId(),current.id());
            if("PENDING".equals(row.get("status")) || "RUNNING".equals(row.get("status"))) {
                jdbc.update("update ai_invocation set status='FAILED',lease_expires_at=null,next_attempt_at=null,completed_at=?,provider_error_code=? where tenant_id=? and source_app_id=? and id=?",
                        now,code,call.tenantId(),call.sourceAppId(),current.id());
                if("RUNNING".equals(row.get("status")))finish(current,retryable?AiInvocationAttemptStatus.RETRYABLE_FAILED:AiInvocationAttemptStatus.FAILED,null,code);
            }
        });
    }
    @Override public void unknown(Fact original,String code) {
        safe(code);tx.executeWithoutResult(status -> {
            var row=locked(original);var current=fact(row);if(current.state()==State.RETURNED || current.state()==State.KNOWN_FAILED || current.state()==State.UNKNOWN)return;
            require(current.state()==State.DISPATCHED,"AI_NATIVE_NOT_DISPATCHED");var call=current.call();var now=Timestamp.from(clock.instant());
            jdbc.update("update ai_invocation set native_state='UNKNOWN',native_unknown_at=?,native_unknown_code=?,updated_at=?,version_no=version_no+1 where tenant_id=? and source_app_id=? and id=?",
                    now,code,now,call.tenantId(),call.sourceAppId(),current.id());
            if("RUNNING".equals(row.get("status"))) {
                jdbc.update("update ai_invocation set status='FAILED',lease_expires_at=null,completed_at=?,provider_error_code=? where tenant_id=? and source_app_id=? and id=?",now,code,call.tenantId(),call.sourceAppId(),current.id());
                finish(current,AiInvocationAttemptStatus.OUTCOME_UNKNOWN,null,code);
            }
        });
    }
    private void finish(Fact fact,AiInvocationAttemptStatus outcome,String providerId,String code) {
        var call=fact.call();
        var running=jdbc.queryForObject("select count(*) from ai_invocation_attempt where source_app_id=? and tenant_id=? and invocation_id=? and attempt_no=1 and status='RUNNING'",Integer.class,call.sourceAppId(),call.tenantId(),fact.id());
        if(running!=null && running==1)attempts.finishAttempt(call.sourceAppId(),call.tenantId(),fact.id(),1,outcome,providerId,code,"{}",clock.instant());
    }
    private boolean currentCaller(AiNativeModelCall call) {
        return call.deadline().isAfter(clock.instant()) && Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from async_job where tenant_id=? and source_app_id=? and execution_scope='APP' and job_id=? and status='RUNNING' and attempts=? and timeout_at>=?)
                """,Boolean.class,call.tenantId(),call.sourceAppId(),call.origin().jobId(),call.origin().jobAttempt(),Timestamp.from(call.deadline())));
    }
    private Map<String,Object> locked(Fact original) {
        var call=original.call();var rows=jdbc.queryForList("select * from ai_invocation where tenant_id=? and source_app_id=? and id=? and native_call_identity is not null for update",call.tenantId(),call.sourceAppId(),original.id());
        require(rows.size()==1,"AI_NATIVE_NOT_FOUND");var current=fact(rows.getFirst());
        require(current.call().equals(call) && current.producerToken().equals(original.producerToken()),"AI_NATIVE_PRODUCER_CHANGED");return rows.getFirst();
    }
    private Fact fact(Map<String,Object> row) {
        var call=json.readValue(row.get("native_call_snapshot").toString(),AiNativeModelCall.class);Long id=((Number)row.get("id")).longValue();
        require(call.digest().equals(row.get("native_call_digest")) && call.tenantId().equals(((Number)row.get("tenant_id")).longValue())
                && call.sourceAppId().equals(((Number)row.get("source_app_id")).longValue()) && call.callIdentity().equals(row.get("native_call_identity"))
                && call.target().profile().providerCode().equals(row.get("provider_code")) && call.target().profile().modelName().equals(row.get("model_name"))
                && call.origin().requestedBy().actorType().name().equals(row.get("native_requested_by_type"))
                && Objects.equals(call.origin().requestedBy().actorId(),row.get("native_requested_by_id")),"AI_NATIVE_ORIGIN_CORRUPT");
        var request=json.treeToValue(payloads.decode(context(call,id,AiInvocationPayloadContext.Purpose.REQUEST),new AiStoredPayload((String)row.get("request_payload"),new AiPayloadDigest(row.get("request_digest").toString()))),AiModelRequest.class);
        call.validateRequest(request);
        var result=row.get("native_returned_payload")==null?null:json.treeToValue(payloads.decode(context(call,id,AiInvocationPayloadContext.Purpose.RESPONSE),new AiStoredPayload(row.get("native_returned_payload").toString(),new AiPayloadDigest(row.get("native_returned_digest").toString()))),AiModelResponse.class);
        return new Fact(id,call,request,row.get("native_producer_token").toString(),State.valueOf(row.get("native_state").toString()),result,(String)row.get("native_returned_digest"),
                (String)row.get("native_failure_code"),(Boolean)row.get("native_failure_retryable"),(String)row.get("native_unknown_code"));
    }
    private static AiInvocationPayloadContext context(AiNativeModelCall call,Long id,AiInvocationPayloadContext.Purpose purpose) {return new AiInvocationPayloadContext(call.sourceAppId(),call.tenantId(),id,AiInvocationType.AGENT_MODEL_TURN,purpose);}
    private String canonical(Object value) {return JsonContractSupport.canonicalJson(json.valueToTree(value));}
    private static void safe(String value) {require(value!=null && value.matches("[A-Z][A-Z0-9_]{0,127}"),"AI_NATIVE_SAFE_CODE_REQUIRED");}
    private static void require(boolean valid,String code) {if(!valid)throw new IllegalStateException(code);}
}

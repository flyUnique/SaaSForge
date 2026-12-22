package io.saasforge.ocr.adapter.persistence.mybatis;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.ocr.domain.OcrNativeRecognitionCall;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import io.saasforge.ocr.port.OcrRecognitionRepository;
import io.saasforge.security.ExecutionScope;
import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Native access to the existing OCR ledger. No second effect ledger or synthetic async task. */
public final class JdbcOcrNativeRecognitionRepository implements OcrNativeRecognitionRepository {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;
    private final Supplier<Long> ids;
    private final Clock clock;
    private final OcrRecognitionRepository recognitions;
    public JdbcOcrNativeRecognitionRepository(JdbcTemplate jdbc,TransactionTemplate transactions,ObjectMapper json,Supplier<Long> ids,
            Clock clock,OcrRecognitionRepository recognitions) {
        this.jdbc=Objects.requireNonNull(jdbc);this.transactions=Objects.requireNonNull(transactions);this.json=Objects.requireNonNull(json);
        this.ids=Objects.requireNonNull(ids);this.clock=Objects.requireNonNull(clock);this.recognitions=Objects.requireNonNull(recognitions);
    }
    @Override public Preparation prepare(OcrNativeRecognitionCall call) {
        Objects.requireNonNull(call);
        return transactions.execute(status -> {
            recognitions.lockSubmission(call.tenantId(),call.sourceAppId(),key(call));
            var existing=jdbc.queryForList("select * from ocr_recognition where tenant_id=? and source_app_id=? and native_call_identity=? for update",
                    call.tenantId(),call.sourceAppId(),call.callIdentity());
            if(!existing.isEmpty()) {
                var fact=fact(existing.getFirst());require(fact.call().equals(call),"OCR_NATIVE_CALL_IMMUTABLE");return new Preparation(fact,false);
            }
            require(currentCaller(call),"OCR_NATIVE_CALLER_NOT_CURRENT");
            String snapshot=canonical(call);require(snapshot.getBytes(StandardCharsets.UTF_8).length<=32768,"OCR_NATIVE_CALL_TOO_LARGE");
            Long id=ids.get();String token=UUID.randomUUID().toString();var now=Timestamp.from(clock.instant());
            jdbc.update("""
                    insert into ocr_recognition(id,tenant_id,source_app_id,file_code,recognition_type,provider_code,idempotency_key,execution_profile_payload,
                        created_at,updated_at,native_call_identity,native_call_snapshot,native_call_digest,native_state,native_producer_token,native_requested_by_type,native_requested_by_id)
                    values (?,?,?,?,?,?,?,?::jsonb,?,?,?,?::jsonb,?,'RESERVED',?,?,?)
                    """,id,call.tenantId(),call.sourceAppId(),call.source().fileCode(),call.target().recognitionType().name(),call.target().executionProfile().providerCode(),key(call),
                    canonical(call.target().executionProfile()),now,now,call.callIdentity(),snapshot,call.digest(),token,call.origin().requestedBy().actorType().name(),call.origin().requestedBy().actorId());
            return new Preparation(find(call.tenantId(),call.sourceAppId(),id).orElseThrow(),true);
        });
    }
    @Override public Optional<Fact> find(Long tenant,Long app,Long id) {
        ExecutionScope.APP.validate(tenant,app);require(id!=null && id>0,"OCR_NATIVE_ID_INVALID");
        var rows=jdbc.queryForList("select * from ocr_recognition where tenant_id=? and source_app_id=? and id=? and native_call_identity is not null",tenant,app,id);
        return rows.isEmpty()?Optional.empty():Optional.of(fact(rows.getFirst()));
    }
    @Override public boolean claim(Fact original) {
        return Boolean.TRUE.equals(transactions.execute(status -> {
            var current=locked(original);if(current.state()!=State.RESERVED || !currentCaller(current.call()))return false;
            return jdbc.update("update ocr_recognition set native_state='DISPATCHED',updated_at=? where tenant_id=? and source_app_id=? and id=? and native_state='RESERVED'",
                    Timestamp.from(clock.instant()),original.call().tenantId(),original.call().sourceAppId(),original.id())==1;
        }));
    }
    @Override public void returned(Fact original,OcrProviderResult result) {
        Objects.requireNonNull(result);String raw=canonical(result);require(raw.getBytes(StandardCharsets.UTF_8).length<=20*1024*1024,"OCR_NATIVE_RESULT_TOO_LARGE");
        String digest=Sha256Digests.bytes(raw.getBytes(StandardCharsets.UTF_8));var quality=quality(result);
        transactions.executeWithoutResult(status -> {
            var current=locked(original);
            if(current.state()==State.RETURNED) {require(digest.equals(current.resultDigest()),"OCR_NATIVE_RETURN_IMMUTABLE");return;}
            require(current.state()==State.DISPATCHED || current.state()==State.UNKNOWN,"OCR_NATIVE_NOT_DISPATCHED");
            var now=Timestamp.from(clock.instant());
            jdbc.update("""
                    update ocr_recognition set native_state='RETURNED',result_payload=?::jsonb,native_result_digest=?,native_quality_snapshot=?::jsonb,
                        result_summary_payload=?::jsonb,provider_request_id=?,completed_at=?,updated_at=? where tenant_id=? and source_app_id=? and id=?
                    """,raw,digest,canonical(quality),canonical(quality),result.providerRequestId(),now,now,original.call().tenantId(),original.call().sourceAppId(),original.id());
        });
    }
    @Override public void knownFailure(Fact original,String code,boolean retryable) {
        safe(code);transactions.executeWithoutResult(status -> {
            var current=locked(original);
            if(current.state()==State.KNOWN_FAILED) {require(code.equals(current.failureCode()) && retryable==current.failureRetryable(),"OCR_NATIVE_FAILURE_IMMUTABLE");return;}
            require(current.state()==State.RESERVED || current.state()==State.DISPATCHED || current.state()==State.UNKNOWN,"OCR_NATIVE_TERMINAL");
            var now=Timestamp.from(clock.instant());
            jdbc.update("update ocr_recognition set native_state='KNOWN_FAILED',provider_error_code=?,native_failure_retryable=?,completed_at=?,updated_at=? where tenant_id=? and source_app_id=? and id=?",
                    code,retryable,now,now,original.call().tenantId(),original.call().sourceAppId(),original.id());
        });
    }
    @Override public void unknown(Fact original,String code) {
        safe(code);transactions.executeWithoutResult(status -> {
            var current=locked(original);if(current.state()==State.RETURNED || current.state()==State.KNOWN_FAILED || current.state()==State.UNKNOWN)return;
            require(current.state()==State.DISPATCHED,"OCR_NATIVE_NOT_DISPATCHED");var now=Timestamp.from(clock.instant());
            jdbc.update("update ocr_recognition set native_state='UNKNOWN',native_unknown_at=?,native_unknown_code=?,updated_at=? where tenant_id=? and source_app_id=? and id=?",
                    now,code,now,original.call().tenantId(),original.call().sourceAppId(),original.id());
        });
    }
    private Fact locked(Fact original) {
        var call=original.call();ExecutionScope.APP.validate(call.tenantId(),call.sourceAppId());
        var rows=jdbc.queryForList("select * from ocr_recognition where tenant_id=? and source_app_id=? and id=? and native_call_identity is not null for update",call.tenantId(),call.sourceAppId(),original.id());
        require(rows.size()==1,"OCR_NATIVE_NOT_FOUND");var current=fact(rows.getFirst());
        require(current.call().equals(call) && current.producerToken().equals(original.producerToken()),"OCR_NATIVE_PRODUCER_CHANGED");return current;
    }
    private boolean currentCaller(OcrNativeRecognitionCall call) {
        // The owning caller additionally validates its own aggregate/lease fence before preparing this ledger fact.
        return call.deadline().isAfter(clock.instant()) && Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from async_job where tenant_id=? and source_app_id=? and execution_scope='APP' and job_id=?
                    and status='RUNNING' and attempts=? and timeout_at>=?)
                """,Boolean.class,call.tenantId(),call.sourceAppId(),call.origin().jobId(),call.origin().jobAttempt(),Timestamp.from(call.deadline())));
    }
    private Fact fact(Map<String,Object> row) {
        var call=json.readValue(row.get("native_call_snapshot").toString(),OcrNativeRecognitionCall.class);
        require(call.digest().equals(row.get("native_call_digest")) && call.tenantId().equals(((Number)row.get("tenant_id")).longValue())
                && call.sourceAppId().equals(((Number)row.get("source_app_id")).longValue()) && call.callIdentity().equals(row.get("native_call_identity"))
                && call.source().fileCode().equals(row.get("file_code")) && call.target().recognitionType().name().equals(row.get("recognition_type"))
                && call.target().executionProfile().providerCode().equals(row.get("provider_code")) && canonical(call.target().executionProfile()).equals(canonical(json.readTree(row.get("execution_profile_payload").toString())))
                && key(call).equals(row.get("idempotency_key")) && call.origin().requestedBy().actorType().name().equals(row.get("native_requested_by_type"))
                && Objects.equals(call.origin().requestedBy().actorId(),row.get("native_requested_by_id")),"OCR_NATIVE_ORIGIN_CORRUPT");
        var result=row.get("result_payload")==null?null:json.readValue(row.get("result_payload").toString(),OcrProviderResult.class);
        var quality=row.get("native_quality_snapshot")==null?null:json.readValue(row.get("native_quality_snapshot").toString(),Quality.class);
        String digest=(String)row.get("native_result_digest");
        if(result!=null)require(Sha256Digests.bytes(canonical(result).getBytes(StandardCharsets.UTF_8)).equals(digest)
                && canonical(quality(result)).equals(canonical(quality)),"OCR_NATIVE_RESULT_CORRUPT");
        return new Fact(((Number)row.get("id")).longValue(),call,(String)row.get("native_producer_token"),State.valueOf(row.get("native_state").toString()),result,digest,quality,
                (String)row.get("provider_error_code"),(Boolean)row.get("native_failure_retryable"),(String)row.get("native_unknown_code"));
    }
    private static Quality quality(OcrProviderResult result) {
        var values=new ArrayList<BigDecimal>();
        result.fields().forEach(value -> confidence(values,value.confidence()));result.textBlocks().forEach(value -> confidence(values,value.confidence()));
        BigDecimal mean=values.isEmpty()?null:values.stream().reduce(BigDecimal.ZERO,BigDecimal::add).divide(BigDecimal.valueOf(values.size()),MathContext.DECIMAL128);
        return new Quality(result.fields().size(),result.textBlocks().size(),result.tables().size(),result.warnings().size(),mean);
    }
    private static void confidence(ArrayList<BigDecimal> values,Double confidence) {
        if(confidence!=null) {require(Double.isFinite(confidence) && confidence>=0 && confidence<=1,"OCR_NATIVE_CONFIDENCE_INVALID");values.add(BigDecimal.valueOf(confidence));}
    }
    private String canonical(Object value) {return JsonContractSupport.canonicalJson(json.valueToTree(value));}
    private static String key(OcrNativeRecognitionCall call) {return "native:"+call.callIdentity();}
    private static void safe(String value) {require(value!=null && value.matches("[A-Z][A-Z0-9_]{0,127}"),"OCR_NATIVE_SAFE_CODE_REQUIRED");}
    private static void require(boolean value,String code) {if(!value)throw new IllegalStateException(code);}
}

package io.saasforge.fileparsing.adapter.persistence.mybatis.preprocess;

import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessResult;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessBudget;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessOutput;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPublicationContext;
import io.saasforge.fileparsing.core.toolflow.proof.PreparedNativeArtifact;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowArtifactAuthorityPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPreprocessRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessContext;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef;
import io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.sql.Timestamp;
import java.time.Instant;

/** Flow-origin access to the same native preprocess table; ordinary receipt guards are kept separate. */
public final class MybatisFileParseFlowPreprocessRepository implements FileParseFlowPreprocessRepository {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final ObjectMapper json;
    private final Supplier<Long> ids;
    private final Clock clock;
    private final FileParseFlowArtifactAuthorityPort authority;
    private final FileParsePreprocessUnitRepository outputs;
    public MybatisFileParseFlowPreprocessRepository(JdbcTemplate jdbc,TransactionTemplate transactions,ObjectMapper json,Supplier<Long> ids,Clock clock,
            FileParseFlowArtifactAuthorityPort authority,FileParsePreprocessUnitRepository outputs) {
        this.jdbc=Objects.requireNonNull(jdbc);this.tx=Objects.requireNonNull(transactions);this.json=Objects.requireNonNull(json);this.ids=Objects.requireNonNull(ids);
        this.clock=Objects.requireNonNull(clock);this.authority=Objects.requireNonNull(authority);this.outputs=Objects.requireNonNull(outputs);
    }
    @Override public Preparation prepare(FileParseFlowNodeLease lease,String identity,NativeCallPlan call,FileParsePreprocessPlan plan,FileParseFlowPreprocessBudget budget) {
        require(identity!=null && identity.matches("[A-Za-z0-9:._-]{1,200}") && plan.recipe().steps().size()==1,"FLOW_ATOMIC_PREPROCESS_PLAN_REQUIRED");
        var operation=plan.recipe().steps().getFirst().operation();
        require(call.nativeKind().equals("PREPROCESS_UNIT") && call.targetCode().equals(operation.code()) && call.targetVersion().equals(operation.version())
                && call.targetBindingDigest().equals(operation.digest()) && call.inputDigest().equals(lease.authority().inputDigest())
                && !call.deadline().isAfter(lease.authority().leaseUntil()),"FLOW_NATIVE_PREPROCESS_BINDING_INVALID");
        return authority.transact(lease,context -> {
            var scope=context.scope();var saved=jdbc.queryForList("select * from file_parse_preprocess_unit where tenant_id=? and source_app_id=? and request_id=? and native_call_identity=? for update",
                    scope.tenantId(),scope.sourceAppId(),scope.requestId(),identity);
            if(!saved.isEmpty()) {
                var fact=fact(scope,saved.getFirst());
                require(fact.producer().equals(lease.node()) && fact.producerAttemptId().equals(lease.attemptId()) && fact.callPlan().equals(call)
                        && fact.unit().plan().equals(plan) && fact.budget().equals(budget),"FLOW_NATIVE_PREPROCESS_PLAN_IMMUTABLE");return new Preparation(fact,false);
            }
            require(Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from file_parse_artifact where tenant_id=? and source_app_id=? and request_id=? and artifact_id=? and checksum_sha256=?)",
                    Boolean.class,scope.tenantId(),scope.sourceAppId(),scope.requestId(),plan.sourceArtifactId(),plan.inputDigest())),"FLOW_PREPROCESS_SOURCE_MISSING");
            Long id=ids.get();String token=UUID.randomUUID().toString();String encoded=canonical(plan);
            int inserted=jdbc.update("""
                    insert into file_parse_preprocess_unit(id,tenant_id,source_app_id,request_id,source_artifact_id,stage_receipt_id,page_index,
                        operation_kind,unit_code,recipe_code,recipe_version,recipe_digest,renderer_code,renderer_version,renderer_digest,batch_code,batch_digest,
                        plan_digest,plan_snapshot,input_digest,state,generation,attempt,lease_token,lease_until,requested_by_type,requested_by_id,execution_ref,created_at,
                        flow_run_id,flow_node_id,flow_attempt_id,native_call_identity,native_call_plan,native_call_plan_digest,native_maximum_owner_bytes,native_maximum_output_pixels)
                    select ?,q.tenant_id,q.source_app_id,q.id,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?::jsonb,?,'RUNNING',?,1,?,?,q.requested_by_type,q.requested_by_id,?,?,?,?,?,?,?::jsonb,?,?,?
                    from file_parse_request q where q.tenant_id=? and q.source_app_id=? and q.id=? and q.status='PROCESSING' and q.version_no=?
                    """,id,plan.sourceArtifactId(),context.receiptId(),plan.pageIndex(),operation.code(),plan.unitCode(),plan.recipe().code(),plan.recipe().version(),plan.recipe().digest(),
                    operation.code(),operation.version(),operation.digest(),"flow:"+identity,plan.digest(),plan.digest(),encoded,plan.inputDigest(),context.ownerGeneration(),token,at(lease.authority().leaseUntil()),
                    context.executionRef(),at(clock.instant()),lease.node().run().runId(),lease.node().nodeId(),lease.attemptId(),identity,canonical(call),call.digest(),budget.maximumOwnerBytes(),budget.maximumOutputPixels(),
                    scope.tenantId(),scope.sourceAppId(),scope.requestId(),context.ownerGeneration());
            require(inserted==1,"FLOW_NATIVE_PREPROCESS_OWNER_CHANGED");return new Preparation(find(scope,id).orElseThrow(),true);
        });
    }
    @Override public Optional<NativeFact> find(FileParseExecutionScope scope,Long id) {
        var row=row(scope,id,false);return row==null?Optional.empty():Optional.of(fact(scope,row));
    }
    @Override public Optional<NativeFact> findPublishedByArtifact(FileParseExecutionScope scope,Long artifactId) {
        Objects.requireNonNull(scope);io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.positiveId(artifactId);
        var rows=jdbc.queryForList("select * from file_parse_preprocess_unit where tenant_id=? and source_app_id=? and request_id=? and output_artifact_id=? and flow_run_id is not null and state='SUCCEEDED' limit 2",
                scope.tenantId(),scope.sourceAppId(),scope.requestId(),artifactId);
        require(rows.size()<=1,"FLOW_PUBLISHED_SOURCE_AMBIGUOUS");return rows.isEmpty()?Optional.empty():Optional.of(fact(scope,rows.getFirst()));
    }
    @Override public void reserveOutput(FileParseFlowNodeLease lease,Long id,FileParseFlowPreprocessOutput output) {
        authority.transact(lease,context -> {
            var row=required(context.scope(),id,true);var current=fact(context.scope(),row);producer(lease,current);
            require(current.unit().state()==FileParsePreprocessUnit.State.RUNNING,"FLOW_NATIVE_PREPROCESS_NOT_RUNNING");
            if(current.reservedOutput()!=null) {require(canonical(current.reservedOutput()).equals(canonical(output)),"FLOW_NATIVE_OUTPUT_IMMUTABLE");return null;}
            require(output.pixels()<=current.budget().maximumOutputPixels(),"FLOW_PREPROCESS_PIXEL_BUDGET");
            require(!output.contentType().startsWith("image/") || current.unit().plan().outputRole()==io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.ARCHIVE_MEMBER
                    || output.geometry()!=null,"FLOW_PREPROCESS_ACTUAL_GEOMETRY_REQUIRED");
            var totals=jdbc.queryForMap("""
                    select coalesce(sum(native_output_bytes),0) as bytes,min(native_maximum_owner_bytes) as maximum
                    from file_parse_preprocess_unit where tenant_id=? and source_app_id=? and request_id=? and flow_run_id is not null
                    """,context.scope().tenantId(),context.scope().sourceAppId(),context.scope().requestId());
            long maximum=Math.min(current.budget().maximumOwnerBytes(),number(totals,"maximum"));
            require(Math.addExact(number(totals,"bytes"),output.sizeBytes())<=maximum,"FLOW_PREPROCESS_OWNER_BYTE_BUDGET");
            jdbc.update("update file_parse_preprocess_unit set native_output_bytes=?,native_output_pixels=?,native_output_snapshot=?::jsonb where tenant_id=? and source_app_id=? and request_id=? and id=?",
                    output.sizeBytes(),output.pixels(),canonical(output),context.scope().tenantId(),context.scope().sourceAppId(),context.scope().requestId(),id);return null;
        });
    }
    @Override public void recordReturned(NativeFact producer,PreparedNativeArtifact artifact) {
        tx.executeWithoutResult(status -> {
            var scope=producer.unit().context().scope();var row=required(scope,producer.unit().id(),true);var current=fact(scope,row);
            require(sameProducer(producer,current),"FLOW_NATIVE_PREPROCESS_PRODUCER_CHANGED");
            if(current.returnedArtifact()!=null) {require(canonical(current.returnedArtifact()).equals(canonical(artifact)),"FLOW_NATIVE_RETURN_IMMUTABLE");return;}
            require(current.unit().state()==FileParsePreprocessUnit.State.RUNNING && Objects.equals(current.unit().leaseToken(),producer.unit().leaseToken()),"FLOW_NATIVE_PREPROCESS_TOKEN_CHANGED");
            validateReturned(current,artifact);
            jdbc.update("update file_parse_preprocess_unit set native_returned_artifact=?::jsonb,native_returned_at=? where tenant_id=? and source_app_id=? and request_id=? and id=?",
                    canonical(artifact),at(clock.instant()),scope.tenantId(),scope.sourceAppId(),scope.requestId(),current.unit().id());
        });
    }
    @Override public boolean failBeforeStore(NativeFact producer,FileParsePreprocessFailure failure) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            var scope=producer.unit().context().scope();var row=required(scope,producer.unit().id(),true);var current=fact(scope,row);
            if(!sameProducer(producer,current) || current.unit().state()!=FileParsePreprocessUnit.State.RUNNING || current.reservedOutput()!=null
                    || !Objects.equals(current.unit().leaseToken(),producer.unit().leaseToken()))return false;
            return jdbc.update("update file_parse_preprocess_unit set state='FAILED',lease_token=null,lease_until=null,safe_error_code=?,failure_kind=?,retryable=? where tenant_id=? and source_app_id=? and request_id=? and id=?",
                    failure.code(),failure.kind().name(),failure.retryable(),scope.tenantId(),scope.sourceAppId(),scope.requestId(),current.unit().id())==1;
        }));
    }
    @Override public FileParsePreprocessResult publish(FileParseFlowNodeLease lease,PreparedNativeArtifact artifact,
            BiFunction<FileParseFlowPublicationContext,NativeFact,FileParsePreprocessResult> publication) {
        return authority.transact(lease,context -> {
            var current=fact(context.scope(),required(context.scope(),artifact.nativeReference().id(),true));
            require(current.producer().equals(lease.node()) && current.returnedArtifact()!=null
                    && canonical(current.returnedArtifact()).equals(canonical(artifact)),"FLOW_NATIVE_RETURN_NOT_VERIFIED");
            if(!current.producerAttemptId().equals(lease.attemptId()))new io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowNativeReuseVerifier(jdbc,json)
                    .requireReuse(lease,current.producerAttemptId(),artifact.nativeReference(),current.callPlan(),current.callIdentity());
            if(current.unit().state()==FileParsePreprocessUnit.State.SUCCEEDED)return current.unit().result();
            require(current.unit().state()==FileParsePreprocessUnit.State.RUNNING,"FLOW_NATIVE_PUBLICATION_NOT_RUNNABLE");
            var result=Objects.requireNonNull(publication.apply(context,current));var published=result.artifact();
            require(result.unitId().equals(current.unit().id()) && result.planDigest().equals(current.unit().plan().digest())
                    && result.generation()==current.unit().context().generation() && result.attempt()==current.unit().attempt()
                    && published.tenantId().equals(context.scope().tenantId()) && published.sourceAppId().equals(context.scope().sourceAppId()) && published.requestId().equals(context.scope().requestId())
                    && published.fileCode().equals(artifact.fileCode()) && published.artifactRole()==artifact.outputRole() && published.contentType().equals(artifact.contentType())
                    && published.sizeBytes()==artifact.sizeBytes() && published.checksumSha256().equals(artifact.checksumSha256())
                    && Objects.equals(published.pageIndex(),artifact.pageIndex()) && Objects.equals(result.geometry(),artifact.geometry())
                    && Objects.equals(published.stageReceiptId(),context.receiptId()) && context.executionRef().equals(published.producedByRef()),"FLOW_NATIVE_PUBLISHED_RESULT_INVALID");
            var scope=context.scope();
            jdbc.update("""
                    update file_parse_preprocess_unit set state='SUCCEEDED',lease_token=null,lease_until=null,result_payload=?::jsonb,result_digest=?,output_artifact_id=?,
                        completed_at=?,native_published_by_flow_attempt_id=?,safe_error_code=null,failure_kind=null,retryable=false,next_run_at=null
                    where tenant_id=? and source_app_id=? and request_id=? and id=?
                    """,canonical(result),CanonicalJson.sha256Hex(json.valueToTree(result)),published.artifactId(),at(clock.instant()),lease.attemptId(),scope.tenantId(),scope.sourceAppId(),scope.requestId(),current.unit().id());
            jdbc.update("""
                    insert into file_parse_preprocess_unit_output(id,tenant_id,source_app_id,request_id,unit_id,artifact_id,role,output_order,checksum_sha256,execution_ref,created_at)
                    values (?,?,?,?,?,?,'PRIMARY',0,?,?,?)
                    """,ids.get(),scope.tenantId(),scope.sourceAppId(),scope.requestId(),current.unit().id(),published.artifactId(),published.checksumSha256(),current.unit().executionRef(),at(clock.instant()));
            outputs.verifyPublishedResult(scope,current.unit().plan(),result,current.unit().executionRef());return result;
        });
    }
    private NativeFact fact(FileParseExecutionScope scope,Map<String,Object> row) {
        var plan=json.readValue(row.get("plan_snapshot").toString(),FileParsePreprocessPlan.class);require(plan.digest().equals(row.get("plan_digest")),"FLOW_PREPROCESS_PLAN_CORRUPT");
        var result=row.get("result_payload")==null?null:json.readValue(row.get("result_payload").toString(),FileParsePreprocessResult.class);
        if(result!=null) {
            require(CanonicalJson.sha256Hex(json.valueToTree(result)).equals(row.get("result_digest")),"FLOW_PREPROCESS_RESULT_CORRUPT");
            outputs.verifyPublishedResult(scope,plan,result,row.get("execution_ref").toString());
        }
        var unit=new FileParsePreprocessUnit(number(row,"id"),new FileParsePreprocessContext(scope,number(row,"stage_receipt_id"),number(row,"generation")),plan,
                FileParsePreprocessUnit.State.valueOf(row.get("state").toString()),number(row,"attempt").intValue(),(String)row.get("lease_token"),instant(row,"lease_until"),
                row.get("execution_ref").toString(),result,(String)row.get("safe_error_code"),(Boolean)row.get("retryable"),
                row.get("failure_kind")==null?null:FileParsePreprocessFailure.Kind.valueOf(row.get("failure_kind").toString()),instant(row,"next_run_at"));
        var origin=new FlowNodeRef(new FileParseFlowRunRef(new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(scope.tenantId(),scope.sourceAppId()),number(row,"flow_run_id")),number(row,"flow_node_id"));
        var call=json.readValue(row.get("native_call_plan").toString(),NativeCallPlan.class);require(call.digest().equals(row.get("native_call_plan_digest")),"FLOW_NATIVE_CALL_PLAN_CORRUPT");
        var output=row.get("native_output_snapshot")==null?null:json.readValue(row.get("native_output_snapshot").toString(),FileParseFlowPreprocessOutput.class);
        if(output!=null)require(output.sizeBytes()==number(row,"native_output_bytes") && output.pixels()==number(row,"native_output_pixels"),"FLOW_NATIVE_OUTPUT_RESERVATION_CORRUPT");
        var returned=row.get("native_returned_artifact")==null?null:json.readValue(row.get("native_returned_artifact").toString(),PreparedNativeArtifact.class);
        var fact=new NativeFact(unit,origin,number(row,"flow_attempt_id"),row.get("native_call_identity").toString(),call,
                new FileParseFlowPreprocessBudget(number(row,"native_maximum_owner_bytes"),number(row,"native_maximum_output_pixels")),output,returned,number(row,"native_published_by_flow_attempt_id"));
        if(returned!=null)validateReturned(fact,returned);return fact;
    }
    private void validateReturned(NativeFact fact,PreparedNativeArtifact value) {
        var output=fact.reservedOutput();var plan=fact.unit().plan();
        require(output!=null && value.preparedBy().equals(fact.producer()) && value.preparedAttemptId().equals(fact.producerAttemptId())
                && value.nativeReference().kind().equals("PREPROCESS_UNIT") && value.nativeReference().id().equals(fact.unit().id())
                && value.nativeReference().slot().equals(fact.callPlan().slot()) && value.nativeReference().targetBindingDigest().equals(fact.callPlan().targetBindingDigest())
                && value.nativePlanDigest().equals(plan.digest()) && value.sourceArtifactId().equals(plan.sourceArtifactId()) && value.sourceDigest().equals(plan.inputDigest())
                && value.outputRole()==plan.outputRole() && Objects.equals(value.pageIndex(),plan.pageIndex()) && value.outputOrder()==plan.order()
                && value.contentType().equals(output.contentType()) && value.sizeBytes()==output.sizeBytes() && value.checksumSha256().equals(output.checksumSha256())
                && Objects.equals(value.geometry(),output.geometry()) && canonical(value.metadata()).equals(canonical(output.metadata())),"FLOW_NATIVE_RETURN_BINDING_INVALID");
    }
    private static void producer(FileParseFlowNodeLease lease,NativeFact fact) {
        require(fact.producer().equals(lease.node()) && fact.producerAttemptId().equals(lease.attemptId()),"FLOW_NATIVE_PREPROCESS_PRODUCER_CHANGED");
    }
    private static boolean sameProducer(NativeFact expected,NativeFact current) {
        return expected.unit().id().equals(current.unit().id()) && expected.unit().context().equals(current.unit().context())
                && expected.unit().plan().digest().equals(current.unit().plan().digest()) && expected.producer().equals(current.producer()) && expected.producerAttemptId().equals(current.producerAttemptId());
    }
    private Map<String,Object> required(FileParseExecutionScope scope,Long id,boolean lock) {var row=row(scope,id,lock);require(row!=null,"FLOW_NATIVE_PREPROCESS_NOT_FOUND");return row;}
    private Map<String,Object> row(FileParseExecutionScope scope,Long id,boolean lock) {
        var rows=jdbc.queryForList("select * from file_parse_preprocess_unit where tenant_id=? and source_app_id=? and request_id=? and id=? and flow_run_id is not null"+(lock?" for update":""),scope.tenantId(),scope.sourceAppId(),scope.requestId(),id);
        return rows.isEmpty()?null:rows.getFirst();
    }
    private String canonical(Object value) {return CanonicalJson.toCanonicalString(json.valueToTree(value));}
    private static Long number(Map<String,Object> row,String key) {var value=row.get(key);return value==null?null:((Number)value).longValue();}
    private static Instant instant(Map<String,Object> row,String key) {var value=row.get(key);return value==null?null:((Timestamp)value).toInstant();}
    private static Timestamp at(Instant value) {return Timestamp.from(value);}
    private static void require(boolean valid,String code) {if(!valid)throw new IllegalStateException(code);}
}

package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.runtime.AcceptedNodeResult;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowAttemptRepository;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowDefinitionIndex;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Optional;

import static io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport.at;
import static io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport.require;

public final class MybatisFileParseFlowAttemptRepository implements FileParseFlowAttemptRepository {
    private final FileParseFlowPersistenceSupport s;
    public MybatisFileParseFlowAttemptRepository(FileParseFlowPersistenceSupport support) { this.s=Objects.requireNonNull(support); }
    @Override public AcceptedNodeResult accept(FileParseFlowNodeLease lease,FileParseToolResult result) {
        return accept(lease,result,null,null);
    }
    @Override public AcceptedNodeResult acceptRetryable(FileParseFlowNodeLease lease,FileParseToolResult result,
            FileParseFlowPlan plan,FileParseToolDescriptor descriptor) {
        return accept(lease,result,Objects.requireNonNull(plan),Objects.requireNonNull(descriptor));
    }
    private AcceptedNodeResult accept(FileParseFlowNodeLease lease,FileParseToolResult result,FileParseFlowPlan plan,FileParseToolDescriptor descriptor) {
        return s.tx.execute(status -> {
            FileParseFlowRunEntity run;
            try {run=s.lock(lease.node().run());if(!s.live(run,lease.authority(),s.clock.instant()))return AcceptedNodeResult.rejected();}
            catch(IllegalArgumentException|IllegalStateException stale) {return AcceptedNodeResult.rejected();}
            var scope=lease.node().run().scope();s.row("file_parse_flow_node","id",lease.node().nodeId(),scope,true);
            var node=s.nodes.scoped(scope,lease.node().nodeId());
            s.row("file_parse_flow_attempt","id",lease.attemptId(),scope,true);var attempt=s.attempts.scoped(scope,lease.attemptId());
            if(!FileParseFlowLeaseVerifier.matches(lease,run,node,attempt))return AcceptedNodeResult.rejected();
            var effective=result;
            if(attempt.outcome.equals("RUNNING") && attempt.nativeRefId!=null && (result.failure()==null || result.failure().kind()!=FileParseToolResult.FailureKind.UNKNOWN)
                    && !nativeConfirmed(run,node,attempt,result.failure()==null))effective=new FileParseToolResult(null,java.util.List.of(),java.util.List.of(),
                        new FileParseToolResult.Failure(FileParseToolResult.FailureKind.UNKNOWN,"FLOW_NATIVE_EFFECT_UNCONFIRMED",java.util.Set.of(),java.util.List.of()));
            var payload=FileParseFlowContracts.json(s.json.valueToTree(effective),262144);String output=payload.toString();
            String digest=CanonicalJson.sha256Hex(effective.value()==null?payload:effective.value());
            if(!attempt.outcome.equals("RUNNING")) {
                return "SUCCEEDED".equals(attempt.outcome) && "SUCCEEDED".equals(node.state) && attempt.id.equals(node.acceptedAttemptId)
                        && attempt.outputDigest.equals(digest) && io.saasforge.common.json.JsonContractSupport.canonicalTree(s.json.readTree(attempt.outputPayload)).equals(payload)
                        ?new AcceptedNodeResult(true,attempt.id,digest,null,null):AcceptedNodeResult.rejected();
            }
            if(!"RUNNING".equals(node.state))return AcceptedNodeResult.rejected();
            // Tool-produced ownership/audit fields never override the trusted execution context.
            require(result.issues().stream().allMatch(issue -> Objects.equals(issue.tenantId(),run.tenantId) && Objects.equals(issue.sourceAppId(),run.sourceAppId)
                    && Objects.equals(issue.requestId(),run.productionRequestId) && Objects.equals(issue.stageReceiptId(),run.activeReceiptId)
                    && "SYSTEM".equals(issue.actorType()) && issue.actorId()==null && lease.executionRef().equals(issue.actorRef())),"Tool issue ownership or actor is invalid");
            require(node.reuseDecisionId==null || attempt.reusedFromAttemptId!=null,"FLOW_NATIVE_REUSE_REQUIRED");
            var failure=effective.failure();
            if(failure!=null && failure.kind()==FileParseToolResult.FailureKind.UNKNOWN) require(attempt.nativeRefId!=null,"UNKNOWN requires the real native call identity");
            boolean retry=retryAllowed(run,node,attempt,effective,plan,descriptor);
            var retryAt=retry?s.clock.instant().plusSeconds(1L<<attempt.attemptNo):null;
            if(retryAt!=null && !retryAt.isBefore(run.deadline)) {retry=false;retryAt=null;}
            s.reserve(s.converter.owner(run),run,new FileParseFlowRuntimeRecords.Budget(0,output.getBytes(StandardCharsets.UTF_8).length,0));
            String outcome=failure==null?"SUCCEEDED":failure.kind()==FileParseToolResult.FailureKind.UNKNOWN?"UNKNOWN":"KNOWN_FAILED";
            String state=failure==null?"SUCCEEDED":failure.kind()==FileParseToolResult.FailureKind.UNKNOWN?"BLOCKED_UNKNOWN":retry?"WAITING_RETRY":"FAILED";
            s.jdbc.update("""
                    update file_parse_flow_attempt set outcome=?,output_payload=?::jsonb,output_digest=?,error_type=?,error_code=?,completed_at=?
                    where tenant_id=? and source_app_id=? and id=? and outcome='RUNNING'
                    """,outcome,output,digest,failure==null?null:failure.kind().name(),failure==null?null:failure.code(),at(s.clock.instant()),run.tenantId,run.sourceAppId,attempt.id);
            s.jdbc.update("""
                    update file_parse_flow_node set state=?,accepted_attempt_id=?,result_digest=?,error_type=?,error_code=?,next_run_at=?,updated_at=?,version_no=version_no+1
                    where tenant_id=? and source_app_id=? and id=?
                    """,state,failure==null?attempt.id:null,digest,failure==null?null:failure.kind().name(),failure==null?null:failure.code(),retryAt==null?null:at(retryAt),at(s.clock.instant()),run.tenantId,run.sourceAppId,node.id);
            s.jdbc.update("update file_parse_flow_run set updated_at=?,version_no=version_no+1 where tenant_id=? and source_app_id=? and id=?",
                    at(s.clock.instant()),run.tenantId,run.sourceAppId,run.id);
            return new AcceptedNodeResult(true,attempt.id,digest,null,retryAt);
        });
    }
    private boolean nativeConfirmed(FileParseFlowRunEntity run,FileParseFlowNodeEntity node,FileParseFlowAttemptEntity attempt,boolean success) {
        var scope=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(run.tenantId,run.sourceAppId);
        var receipts=s.decisions.selectList(FileParseFlowPersistenceSupport.<FileParseFlowDecisionEntity>scope(scope)
                .eq("flow_run_id",run.id).eq("node_id",node.id).eq("attempt_id",attempt.id));
        var preparations=receipts.stream().filter(receipt -> receipt.decisionType.equals("NATIVE_PREPARATION")).toList();
        if(preparations.isEmpty())return false;
        return preparations.stream().allMatch(prepared -> {
            var evidence=s.converter.decision(prepared).evidence().json();
            var nativePlan=s.json.treeToValue(evidence.path("nativePlan"),io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan.class);
            return receipts.stream().filter(receipt -> receipt.decisionType.equals("NATIVE_CONFIRMATION")).anyMatch(confirmed -> {
                var confirmation=s.converter.decision(confirmed).evidence().json();String outcome=confirmation.path("outcome").asText();
                return (outcome.equals("KNOWN_RETURNED") || !success && outcome.equals("KNOWN_FAILED"))
                        && confirmation.path("nativeReference").equals(evidence.path("nativeReference"))
                        && confirmation.path("nativePlanDigest").asText().equals(nativePlan.digest())
                        && confirmation.path("callIdentity").equals(evidence.path("callIdentity"));
            });
        });
    }
    private boolean retryAllowed(FileParseFlowRunEntity run,FileParseFlowNodeEntity node,FileParseFlowAttemptEntity attempt,
            FileParseToolResult result,FileParseFlowPlan plan,FileParseToolDescriptor descriptor) {
        if(plan==null || result.failure()==null || result.failure().kind()!=FileParseToolResult.FailureKind.TEMPORARY)return false;
        var binding=s.json.readTree(run.planSnapshot);
        require(plan.digest().equals(run.planDigest) && plan.definition().digest().equals(binding.path("definitionDigest").asText())
                && s.json.valueToTree(plan.tools()).equals(binding.path("tools")),"FLOW_RETRY_PLAN_DRIFT");
        var definition=FileParseFlowDefinitionIndex.of(plan.definition().body()).get(node.nodePath);
        require(definition instanceof FileParseFlowNodeDefinition.Tool,"FLOW_RETRY_NOT_A_TOOL");
        var call=(FileParseFlowNodeDefinition.Tool)definition;
        String digest=FileParseFlowCompiler.descriptorDigest(descriptor);
        require(call.tool().code().equals(descriptor.code()) && call.tool().version().equals(descriptor.version())
                && digest.equals(attempt.toolDigest) && plan.tools().stream().anyMatch(dependency -> dependency.code().equals(descriptor.code())
                && dependency.version().equals(descriptor.version()) && dependency.implementationDigest().equals(descriptor.implementationDigest())
                && dependency.descriptorDigest().equals(digest)),"FLOW_RETRY_TOOL_DRIFT");
        if(!descriptor.retryContract().retryableFailures().contains(result.failure().kind())
                || attempt.attemptNo>=Math.min(call.retry().maxAttempts(),descriptor.retryContract().maximumAttempts()))return false;
        if(descriptor.effectClass()==FileParseToolDescriptor.EffectClass.PURE || descriptor.effectClass()==FileParseToolDescriptor.EffectClass.READ_ONLY_BUSINESS)return true;
        // Every dispatched native slot must have an immutable, explicit known failure. An exception or a quota expiry proves nothing.
        var scope=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(run.tenantId,run.sourceAppId);
        var receipts=s.decisions.selectList(FileParseFlowPersistenceSupport.<FileParseFlowDecisionEntity>scope(scope)
                .eq("flow_run_id",run.id).eq("node_id",node.id).eq("attempt_id",attempt.id));
        var preparations=receipts.stream().filter(value -> value.decisionType.equals("NATIVE_PREPARATION")).toList();
        if(preparations.isEmpty())return false;
        return preparations.stream().allMatch(prepared -> {
            var evidence=s.json.readTree(prepared.evidence);
            require(CanonicalJson.sha256Hex(evidence).equals(prepared.evidenceDigest),"FLOW_NATIVE_PREPARATION_CORRUPTED");
            var nativePlan=s.json.treeToValue(evidence.path("nativePlan"),io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan.class);
            return receipts.stream().filter(value -> value.decisionType.equals("NATIVE_CONFIRMATION")).anyMatch(confirmed -> {
                var confirmation=s.json.readTree(confirmed.evidence);
                require(CanonicalJson.sha256Hex(confirmation).equals(confirmed.evidenceDigest),"FLOW_NATIVE_CONFIRMATION_CORRUPTED");
                return "KNOWN_FAILED".equals(confirmation.path("outcome").asText())
                        && confirmation.path("nativeReference").equals(evidence.path("nativeReference"))
                        && confirmation.path("nativePlanDigest").asText().equals(nativePlan.digest())
                        && confirmation.path("callIdentity").equals(evidence.path("callIdentity"))
                        && confirmation.path("failure").path("kind").asText().equals("TEMPORARY");
            });
        });
    }
    @Override public Optional<FileParseFlowRuntimeRecords.AttemptSnapshot> find(FileParseFlowRunRef run,Long id) {
        var value=s.attempts.scoped(run.scope(),id);return value==null || !value.flowRunId.equals(run.runId())?Optional.empty():Optional.of(s.converter.attempt(value));
    }
}

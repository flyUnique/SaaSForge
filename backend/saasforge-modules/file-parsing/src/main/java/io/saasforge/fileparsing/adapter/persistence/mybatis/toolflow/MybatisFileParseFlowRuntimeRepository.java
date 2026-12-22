package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowExpressionResult;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowCoordinationExpiredException;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeIdentity;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeState;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowDecision;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowDelta;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowManifestPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNodeSchedulingPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowQualityEvidencePort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRuntimeRepository;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport.at;
import static io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport.require;

/** Control writes, native job insertion and cumulative budget reservations share one owning transaction. */
public final class MybatisFileParseFlowRuntimeRepository implements FileParseFlowRuntimeRepository {
    private final FileParseFlowPersistenceSupport s;
    private final FileParseFlowNodeSchedulingPort scheduling;
    private final FileParseFlowManifestPort manifests;
    private final FileParseFlowQualityEvidencePort quality;
    private final MybatisFileParseFlowNodeRepository nodes;
    private final MybatisFileParseFlowDecisionRepository decisions;
    public MybatisFileParseFlowRuntimeRepository(FileParseFlowPersistenceSupport support,FileParseFlowNodeSchedulingPort scheduling,
            FileParseFlowManifestPort manifests,FileParseFlowQualityEvidencePort quality) {
        this.s=Objects.requireNonNull(support);this.scheduling=Objects.requireNonNull(scheduling);this.manifests=Objects.requireNonNull(manifests);this.quality=Objects.requireNonNull(quality);
        nodes=new MybatisFileParseFlowNodeRepository(s);decisions=new MybatisFileParseFlowDecisionRepository(s);
    }
    private FileParseFlowRunEntity coordinator(FileParseFlowRunRef ref,FlowExecutionAuthority authority) {
        var run=s.lock(ref);
        require(authority.parentJobId().equals(authority.childJobId()) && s.currentWindow(run,authority,s.clock.instant()),"FLOW_COORDINATOR_STALE");
        if(!authority.leaseUntil().isAfter(s.clock.instant())) {
            require(s.currentWindow(run,authority,s.clock.instant()),"FLOW_COORDINATOR_STALE");
            throw new FileParseFlowCoordinationExpiredException(ref,authority);
        }
        return run;
    }
    private FileParseFlowNodeEntity node(FileParseFlowRunRef ref,String key) {
        var found=s.nodes.selectList(FileParseFlowPersistenceSupport.<FileParseFlowNodeEntity>scope(ref.scope()).eq("flow_run_id",ref.runId()).eq("instance_key",key));
        if(found.size()!=1)throw new IllegalArgumentException("flow node not found");return found.getFirst();
    }
    @Override public Loaded load(FileParseFlowRunRef ref,FlowExecutionAuthority authority) { return read(ref,authority,true); }
    @Override public Loaded loadForChild(FileParseFlowRunRef ref,FlowExecutionAuthority authority) { return read(ref,authority,false); }
    private Loaded read(FileParseFlowRunRef ref,FlowExecutionAuthority authority,boolean coordinating) {
        return s.tx.execute(status -> {
            var run=coordinating?coordinator(ref,authority):s.lock(ref);
            if(!coordinating)require(s.live(run,authority,s.clock.instant()),"FLOW_CHILD_STALE");
            return new FileParseFlowFactReader(s,quality).read(s.converter.run(run));
        });
    }
    @Override public void waitBeforeClaim(FlowNodeRef ref,FlowExecutionAuthority authority,java.time.Instant next,String reason) {
        s.tx.executeWithoutResult(status -> {
            var run=s.lock(ref.run());require(s.live(run,authority,s.clock.instant()),"FLOW_CHILD_STALE");var n=s.nodes.scoped(ref.run().scope(),ref.nodeId());
            require(n!=null && n.flowRunId.equals(run.id) && Objects.equals(n.currentJobId,authority.childJobId()) && List.of("READY","PENDING","WAITING_RESOURCE","WAITING_RETRY").contains(n.state)
                    && next.isAfter(s.clock.instant()) && next.isBefore(run.deadline),"FLOW_RESOURCE_WAIT_STALE");
            s.jdbc.update("update file_parse_flow_node set state='WAITING_RESOURCE',next_run_at=?,error_code=?,updated_at=?,version_no=version_no+1 where tenant_id=? and source_app_id=? and id=?",at(next),reason,at(s.clock.instant()),run.tenantId,run.sourceAppId,n.id);
            s.jdbc.update("update file_parse_flow_run set updated_at=?,version_no=version_no+1 where tenant_id=? and source_app_id=? and id=?",at(s.clock.instant()),run.tenantId,run.sourceAppId,run.id);
        });
    }
    @Override public void failNodePreparation(FlowNodeRef ref,FlowExecutionAuthority authority,String safeCode) {
        s.tx.executeWithoutResult(status -> {
            var run=s.lock(ref.run());require(s.live(run,authority,s.clock.instant()),"FLOW_CHILD_STALE");var n=s.nodes.scoped(ref.run().scope(),ref.nodeId());
            require(n!=null && n.flowRunId.equals(run.id) && Objects.equals(n.currentJobId,authority.childJobId()) && List.of("READY","PENDING","WAITING_RESOURCE","WAITING_RETRY").contains(n.state),"FLOW_PREPARATION_FAILURE_STALE");
            var failure=new FileParseToolResult.Failure(FileParseToolResult.FailureKind.HARD,safeCode,Set.of(),List.of());
            decisions.append(new FlowDecision(ref,run.generation,FileParseFlowRuntimeRecords.DecisionType.JOIN,"failure",null,null,run.inputDigest,run.planDigest,
                    s.json.valueToTree(Map.of("kind","PREPARATION","failure",failure,"qualityRejected",false,"failureSummary",FileParseFlowRuntimeRecords.FailureSummary.of(failure,false))),null,null,null,"async-job:"+authority.childJobId()));
            s.jdbc.update("update file_parse_flow_node set state='FAILED',error_type='HARD',error_code=?,next_run_at=null,updated_at=?,version_no=version_no+1 where tenant_id=? and source_app_id=? and id=?",safeCode,at(s.clock.instant()),run.tenantId,run.sourceAppId,n.id);
        });
    }
    @Override public boolean commit(FileParseFlowRunRef ref,FlowExecutionAuthority authority,long expectedVersion,FlowDelta delta) {
        return Boolean.TRUE.equals(s.tx.execute(status -> {
            var run=coordinator(ref,authority);if(run.versionNo!=expectedVersion)return false;
            if(List.of("FAILED","CANCELLED","SUCCEEDED","BLOCKED_UNKNOWN").contains(run.state))return delta.actionCount()==0;
            for(var a:delta.activations()) {
                Long parent=a.parentInstanceKey()==null?null:node(ref,a.parentInstanceKey()).id;
                var saved=nodes.activate(ref,a.nodePath(),a.instanceKey(),parent,a.itemKey(),a.itemOrder(),a.kind(),null,"async-job:"+authority.childJobId());
                if(a.kind()==io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.Kind.TOOL) {
                    if(a.executable()) {
                        Long job=scheduling.ensureNodeJob(s.converter.run(s.runs.scoped(ref.scope(),run.id)),saved);
                        require(s.jobCurrent(ref.scope(),job,null,run.deadline,s.clock.instant(),false),"scheduled node Job is not current");
                        s.jdbc.update("update file_parse_flow_node set state='READY',current_job_id=?,updated_at=?,version_no=version_no+1 where tenant_id=? and source_app_id=? and id=?",job,at(s.clock.instant()),run.tenantId,run.sourceAppId,saved.id());
                    } else s.jdbc.update("update file_parse_flow_node set state='PENDING',updated_at=?,version_no=version_no+1 where tenant_id=? and source_app_id=? and id=?",at(s.clock.instant()),run.tenantId,run.sourceAppId,saved.id());
                }
            }
            for(var d:delta.decisions())decisions.append(new FlowDecision(new FlowNodeRef(ref,node(ref,d.nodeInstanceKey()).id),run.generation,d.type(),d.slot(),null,d.selectedCode(),d.inputDigest(),d.ruleDigest(),d.evidence(),null,null,null,"async-job:"+authority.childJobId()));
            for(var c:delta.completions()) {
                var target=node(ref,c.nodeInstanceKey());require(!List.of("SUCCEEDED","FAILED","CANCELLED","NOT_SELECTED").contains(target.state),"control completion cannot rewrite a terminal node");
                require(!target.kind.equals("TOOL") || c.state()==FileParseFlowNodeState.CANCELLED,"control reducer cannot fabricate Tool success/failure");
                if(c.state()==FileParseFlowNodeState.CANCELLED)require(!List.of("RUNNING","WAITING_CALLBACK").contains(target.state),"started work cannot be cancelled as unstarted");
                s.jdbc.update("update file_parse_flow_node set state=?,result_digest=?,error_type=?,error_code=?,next_run_at=null,updated_at=?,version_no=version_no+1 where tenant_id=? and source_app_id=? and id=?",
                        c.state().name(),c.output()==null?null:CanonicalJson.sha256Hex(c.output().json()),c.failure()==null?null:c.failure().kind().name(),c.failure()==null?null:c.failure().code(),at(s.clock.instant()),run.tenantId,run.sourceAppId,target.id);
            }
            boolean scheduled=false;
            for(var target:s.nodes.selectList(FileParseFlowPersistenceSupport.<FileParseFlowNodeEntity>scope(ref.scope()).eq("flow_run_id",run.id)
                    .eq("kind","TOOL").eq("state","READY").isNull("current_job_id"))) {
                Long job=scheduling.ensureNodeJob(s.converter.run(s.runs.scoped(ref.scope(),run.id)),s.converter.node(target));
                require(s.jobCurrent(ref.scope(),job,null,run.deadline,s.clock.instant(),false),"reopened node Job is not current");
                s.jdbc.update("update file_parse_flow_node set current_job_id=?,updated_at=?,version_no=version_no+1 where tenant_id=? and source_app_id=? and id=? and current_job_id is null",
                        job,at(s.clock.instant()),run.tenantId,run.sourceAppId,target.id);scheduled=true;
            }
            String next=switch(delta.status()) {case COMPLETE -> "SUCCEEDED";case FAILED -> "FAILED";case BLOCKED_UNKNOWN -> "BLOCKED_UNKNOWN";default -> "WAITING";};
            if(scheduled || delta.actionCount()>0 || !next.equals(run.state))s.jdbc.update("update file_parse_flow_run set state=?,result_digest=?,safe_error_code=?,wait_reason=?,updated_at=?,version_no=version_no+1 where tenant_id=? and source_app_id=? and id=?",
                    next,delta.output()==null?null:CanonicalJson.sha256Hex(delta.output().json()),delta.failure()==null?(delta.qualityRejected()?"FLOW_QUALITY_REJECTED":null):delta.failure().code(),delta.waitReason(),at(s.clock.instant()),run.tenantId,run.sourceAppId,run.id);
            // Node Job insertion is in this transaction: a spent tick must roll back every proposed activation.
            coordinator(ref,authority);
            return true;
        }));
    }
    @Override public Optional<EvaluationReservation> reserveEvaluation(FileParseFlowRunRef ref,FlowExecutionAuthority authority,FlowDelta.Evaluation evaluation) {
        return s.tx.execute(status -> {
            var run=coordinator(ref,authority);require(List.of("RUNNING","WAITING").contains(run.state),"terminal flow cannot evaluate");var n=node(ref,evaluation.nodeInstanceKey());
            if(!evalDecisions(ref,n.id,run.generation,evaluation.key()).isEmpty())return Optional.empty();
            var reservations=s.decisions.selectList(FileParseFlowPersistenceSupport.<FileParseFlowDecisionEntity>scope(ref.scope()).eq("node_id",n.id).eq("flow_generation",run.generation).eq("decision_type","EXPRESSION_EVAL").likeRight("decision_slot",evaluation.key()+"/reservation/"));
            s.reserve(s.converter.owner(run),run,new FileParseFlowRuntimeRecords.Budget(0,0,1));
            var saved=decisions.append(new FlowDecision(new FlowNodeRef(ref,n.id),run.generation,FileParseFlowRuntimeRecords.DecisionType.EXPRESSION_EVAL,evaluation.key()+"/reservation/"+(reservations.size()+1),null,null,evaluation.inputDigest(),evaluation.plan().bindingDigest(),
                    s.json.valueToTree(Map.of("kind","RESERVATION","evaluationKey",evaluation.key(),"expressionSlot",evaluation.slot())),null,null,null,"async-job:"+authority.childJobId()));
            return Optional.of(new EvaluationReservation(saved.id(),evaluation.key()));
        });
    }
    private List<FileParseFlowDecisionEntity> evalDecisions(FileParseFlowRunRef ref,Long node,long generation,String slot) {
        return s.decisions.selectList(FileParseFlowPersistenceSupport.<FileParseFlowDecisionEntity>scope(ref.scope()).eq("node_id",node).eq("flow_generation",generation).eq("decision_type","EXPRESSION_EVAL").eq("decision_slot",slot));
    }
    @Override public boolean acceptEvaluation(FileParseFlowRunRef ref,FlowExecutionAuthority authority,EvaluationReservation reservation,FlowDelta.Evaluation evaluation,FileParseFlowExpressionResult result) {
        return Boolean.TRUE.equals(s.tx.execute(status -> {
            var run=coordinator(ref,authority);if(!List.of("RUNNING","WAITING").contains(run.state))return false;var n=node(ref,evaluation.nodeInstanceKey());
            var reserved=s.decisions.scoped(ref.scope(),reservation.id());require(reserved!=null && reserved.flowRunId.equals(run.id) && reserved.nodeId.equals(n.id) && reserved.flowGeneration.equals(run.generation)
                    && reserved.inputDigest.equals(evaluation.inputDigest()) && reserved.ruleDigest.equals(evaluation.plan().bindingDigest()) && reservation.evaluationKey().equals(evaluation.key()),"evaluation reservation mismatch");
            require(result.inputDigest().equals(evaluation.inputDigest()) && result.bindingDigest().equals(evaluation.plan().bindingDigest())
                    && result.resultType()==evaluation.plan().expression().resultType(),"evaluation result differs from its native plan");
            if(!evalDecisions(ref,n.id,run.generation,evaluation.key()).isEmpty())return false;
            decisions.append(new FlowDecision(new FlowNodeRef(ref,n.id),run.generation,FileParseFlowRuntimeRecords.DecisionType.EXPRESSION_EVAL,evaluation.key(),null,null,evaluation.inputDigest(),evaluation.plan().bindingDigest(),
                    s.json.valueToTree(Map.of("kind","RESULT","reservationId",reservation.id(),"expressionSlot",evaluation.slot(),"result",result)),null,null,null,"async-job:"+authority.childJobId()));return true;
        }));
    }
    @Override public void failEvaluation(FileParseFlowRunRef ref,FlowExecutionAuthority authority,EvaluationReservation reservation,String safeCode) {
        s.tx.executeWithoutResult(status -> {
            var run=coordinator(ref,authority);var reserved=s.decisions.scoped(ref.scope(),reservation.id());require(reserved!=null && reserved.flowRunId.equals(run.id) && reserved.flowGeneration.equals(run.generation),"evaluation reservation is stale");
            var failure=new FileParseToolResult.Failure(FileParseToolResult.FailureKind.HARD,safeCode,Set.of(),List.of());
            decisions.append(new FlowDecision(new FlowNodeRef(ref,reserved.nodeId),run.generation,FileParseFlowRuntimeRecords.DecisionType.JOIN,"failure",null,null,reserved.inputDigest,reserved.ruleDigest,
                    s.json.valueToTree(Map.of("failure",failure,"qualityRejected",false,"failureSummary",FileParseFlowRuntimeRecords.FailureSummary.of(failure,false),"reservationId",reservation.id())),null,null,null,"async-job:"+authority.childJobId()));
            s.jdbc.update("update file_parse_flow_node set state='FAILED',error_type='HARD',error_code=?,updated_at=?,version_no=version_no+1 where tenant_id=? and source_app_id=? and id=?",safeCode,at(s.clock.instant()),run.tenantId,run.sourceAppId,reserved.nodeId);
            s.jdbc.update("update file_parse_flow_run set state='FAILED',safe_error_code=?,updated_at=?,version_no=version_no+1 where tenant_id=? and source_app_id=? and id=?",safeCode,at(s.clock.instant()),run.tenantId,run.sourceAppId,run.id);
        });
    }
    @Override public void freezeManifest(FileParseFlowRunRef ref,FlowExecutionAuthority authority,FlowDelta.ManifestRequest request) {
        s.tx.executeWithoutResult(status -> {
            var run=coordinator(ref,authority);require(List.of("RUNNING","WAITING").contains(run.state),"terminal flow cannot expand");var n=node(ref,request.nodeInstanceKey());
            require(n.kind.equals("FOREACH"),"only FOREACH can freeze a manifest");
            var accepted=manifests.resolve(s.converter.run(run),s.converter.node(n),request.value());new MybatisFileParseFlowItemRepository(s).freeze(new FlowNodeRef(ref,n.id),accepted);
        });
    }
}

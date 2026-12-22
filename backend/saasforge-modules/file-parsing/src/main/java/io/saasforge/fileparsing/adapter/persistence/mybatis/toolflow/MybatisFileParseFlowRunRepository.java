package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowExecutionWindow;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowInputSnapshot;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.List;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowDecision;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeIdentity;

import static io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport.require;

public final class MybatisFileParseFlowRunRepository implements FileParseFlowRunRepository {
    private final FileParseFlowPersistenceSupport s;
    public MybatisFileParseFlowRunRepository(FileParseFlowPersistenceSupport support) { this.s=Objects.requireNonNull(support); }
    @Override public Optional<FileParseFlowRuntimeRecords.FlowRunSnapshot> findOwned(FileParseFlowOwner owner) {
        var rows=s.runs.selectList(FileParseFlowPersistenceSupport.<FileParseFlowRunEntity>scope(owner.scope())
                .eq("owner_kind",owner.kind().name()).eq("owner_id",owner.ownerId())
                .eq("owning_stage_code",owner.owningStage().name()).eq("flow_slot",owner.slot()));
        require(rows.size()<=1,"FLOW_OWNER_SLOT_AMBIGUOUS");
        if(rows.isEmpty())return Optional.empty();
        var saved=s.converter.run(rows.getFirst());require(saved.owner().equals(owner),"FLOW_OWNER_SLOT_MISMATCH");
        return Optional.of(saved);
    }
    @Override public List<FileParseFlowRuntimeRecords.FlowRunSnapshot> debugCase(
            io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope scope,Long debugRunId,Long runCaseId,long afterId,int limit) {
        FileParseFlowContracts.positiveId(debugRunId);FileParseFlowContracts.positiveId(runCaseId);
        if(afterId<0 || limit<1 || limit>500)throw new IllegalArgumentException("FLOW_DEBUG_HISTORY_PAGE_INVALID");
        return s.runs.selectList(FileParseFlowPersistenceSupport.<FileParseFlowRunEntity>scope(scope).eq("owner_kind","DEBUG_CASE")
                .eq("debug_run_id",debugRunId).eq("run_case_id",runCaseId).gt("id",afterId).orderByAsc("id").last("limit "+limit))
                .stream().map(s.converter::run).toList();
    }
    @Override public FileParseFlowRuntimeRecords.FlowRunSnapshot freeze(FileParseFlowOwner owner,FileParseFlowPlan plan,
            FileParseFlowInputSnapshot input,FileParseFlowExecutionWindow window) {
        require(plan.targetBindings().values().stream().allMatch(binding -> owner.scope().sourceAppId().equals(binding.consumerAppId())),"FLOW_TARGET_BINDING_SCOPE_MISMATCH");
        return s.tx.execute(status -> {
            var facts=s.lockOwner(owner);s.requireWindow(owner,facts,window);
            require(plan.stageCode()==owner.toolStage(),"flow plan belongs to another stage");
            var definition=input.definition();
            if(definition.kind()==FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE) {
                var versions=s.jdbc.queryForList("select id from file_parse_profile_version where app_id=? and id=? and status in ('PUBLISHED','RETIRED') and published_at is not null",owner.scope().sourceAppId(),definition.profileVersionId());
                require(versions.size()==1 && (facts.profileVersionId()==null || facts.profileVersionId().equals(definition.profileVersionId())),"flow published definition is not owned by this execution");
            } else {
                require(owner.kind()==FileParseFlowOwner.Kind.DEBUG_CASE
                        && definition.debugSnapshotDigest().equals(CanonicalJson.sha256Hex(s.json.readTree(Objects.toString(facts.rootRow().get("frozen_definition"))))),"debug definition is not the frozen Run snapshot");
            }
            var existing=s.runs.selectList(FileParseFlowPersistenceSupport.<FileParseFlowRunEntity>scope(owner.scope())
                    .eq("owner_kind",owner.kind().name()).eq("owner_id",owner.ownerId()).eq("owning_stage_code",owner.owningStage().name()).eq("flow_slot",owner.slot()));
            if(!existing.isEmpty()) {
                var saved=s.converter.run(existing.getFirst());
                require(saved.owner().equals(owner) && saved.planDigest().equals(plan.digest()) && saved.inputDigest().equals(input.digest())
                        && saved.definition().equals(input.definition()) && saved.inputPayload().json().equals(input.input().json()),"first flow plan/input/owner cannot be replaced");
                require(saved.ownerGeneration()==window.ownerGeneration() && saved.parentJobId().equals(window.parentJobId())
                        && Objects.equals(saved.activeReceiptId(),window.activeReceiptId()) && saved.executionWindowNo()==window.number()
                        && saved.deadline().equals(window.deadline()),"flow recovery requires explicit window adoption");
                return saved;
            }
            plan.inputSchema().validateValue(input.input().json());
            var v=new FileParseFlowRunEntity();v.id=s.ids.get();v.tenantId=owner.scope().tenantId();v.sourceAppId=owner.scope().sourceAppId();
            v.ownerKind=owner.kind().name();v.ownerId=owner.ownerId();v.owningStageCode=owner.owningStage().name();v.toolStageCode=owner.toolStage().name();v.flowSlot=owner.slot();
            if(owner instanceof FileParseFlowOwner.StageOwner stage) {v.productionRequestId=stage.requestId();v.projectionGroupId=stage.projectionGroupId();v.purpose="STAGE";}
            else if(owner instanceof FileParseFlowOwner.UnitOwner unit) {v.productionRequestId=unit.requestId();v.unitId=unit.unitId();v.originalRootUnitId=unit.originalRootUnitId();v.purpose=unit.purpose().name();v.repairRoundCode=unit.repairRoundCode();v.repairSourceDigest=unit.repairSourceDigest();}
            else {var debug=(FileParseFlowOwner.DebugOwner)owner;v.debugRunId=debug.runId();v.runCaseId=debug.runCaseId();v.debugSide=debug.side().name();v.debugRootCode=debug.rootCode();v.debugSidePlanDigest=debug.sidePlanDigest();v.purpose=debug.purpose().name();v.repairRoundCode=debug.repairRoundCode();v.repairSourceDigest=debug.repairSourceDigest();}
            v.definitionKind=definition.kind().name();v.profileVersionId=definition.profileVersionId();v.debugSnapshotRef=definition.debugSnapshotRef();v.debugSnapshotDigest=definition.debugSnapshotDigest();
            v.planDigest=plan.digest();v.inputDigest=input.digest();
            // Exact static definition/expressions stay in Profile/Debug metadata; no whole graph copy per page/root.
            var binding=new java.util.LinkedHashMap<String,Object>(Map.of("compilerVersion",plan.compilerVersion(),"definitionDigest",plan.definition().digest(),"limits",plan.limits(),"tools",plan.tools(),"inputSchema",plan.inputSchema()));
            binding.put("targetBindings",plan.targetReferences());
            if(window.supervisionGeneration()!=null) binding.put("initialSupervision",Map.of("generation",window.supervisionGeneration(),"attempt",window.supervisionAttempt()));
            v.planSnapshot=FileParseFlowContracts.json(s.json.valueToTree(binding),262144).toString();
            v.inputPayload=input.input().json().toString();v.state="RUNNING";v.generation=1L;v.ownerGeneration=window.ownerGeneration();v.parentJobId=window.parentJobId();v.activeReceiptId=window.activeReceiptId();v.executionWindowNo=window.number();v.deadline=window.deadline();
            v.dynamicNodeCount=0;v.persistedBytes=0L;v.expressionEvaluationCount=0;v.requestedByType=facts.requester().actorType();v.requestedById=facts.requester().actorId();v.requestedByRef=facts.requester().executionReference();
            v.executionRef=window.executionRef();v.createdAt=s.clock.instant();v.updatedAt=v.createdAt;v.versionNo=0L;
            s.runs.insert(v);
            s.reserve(owner,v,new FileParseFlowRuntimeRecords.Budget(0,v.planSnapshot.getBytes(StandardCharsets.UTF_8).length+v.inputPayload.getBytes(StandardCharsets.UTF_8).length,0));
            return s.converter.run(s.runs.scoped(owner.scope(),v.id));
        });
    }
    @Override public Optional<FileParseFlowRuntimeRecords.FlowRunSnapshot> find(FileParseFlowRunRef run) { return Optional.ofNullable(s.runs.scoped(run.scope(),run.runId())).map(s.converter::run); }
    @Override public FileParseFlowExecutionWindow currentWindow(FileParseFlowRunRef ref) {
        var run=s.runs.scoped(ref.scope(),ref.runId());require(run!=null,"FLOW_RUN_MISSING");
        var supervision=s.supervisionSnapshot(run);
        return new FileParseFlowExecutionWindow(run.ownerGeneration,run.parentJobId,run.activeReceiptId,run.executionWindowNo,run.deadline,
                supervision.isMissingNode()?null:supervision.path("generation").asLong(),supervision.isMissingNode()?null:supervision.path("attempt").asInt(),run.executionRef);
    }
    @Override public FileParseFlowRuntimeRecords.FlowRunSnapshot adoptWindow(FileParseFlowRunRef ref,FileParseFlowPlan plan,FileParseFlowExecutionWindow window) {
        return s.tx.execute(status -> {
            var run=s.lock(ref);var owner=s.converter.owner(run);var facts=s.lockOwner(owner);s.requireWindow(owner,facts,window);
            var binding=s.json.readTree(run.planSnapshot);
            require(owner.kind()!=FileParseFlowOwner.Kind.DEBUG_CASE && !run.state.equals("CANCELLED"),"FLOW_WINDOW_OWNER_NOT_RECOVERABLE");
            require(run.planDigest.equals(plan.digest()) && plan.definition().digest().equals(binding.path("definitionDigest").asText())
                    && s.json.valueToTree(plan.tools()).equals(binding.path("tools")),"FLOW_WINDOW_PLAN_DRIFT");
            if(run.executionWindowNo==window.number()) {
                require(currentWindow(ref).equals(window),"FLOW_WINDOW_IMMUTABLE");return s.converter.run(run);
            }
            require(window.number()==run.executionWindowNo+1 && window.ownerGeneration()>run.ownerGeneration,"FLOW_WINDOW_REQUIRES_AUTHORIZED_OWNER_GENERATION");
            long previousGeneration=run.generation;int previousWindow=run.executionWindowNo;
            var previous=s.decisions.selectList(FileParseFlowPersistenceSupport.<FileParseFlowDecisionEntity>scope(ref.scope())
                    .eq("flow_run_id",run.id).eq("flow_generation",previousGeneration).orderByAsc("id"));
            s.jdbc.update("""
                    update file_parse_flow_run set state='RUNNING',generation=generation+1,owner_generation=?,parent_job_id=?,active_receipt_id=?,
                        execution_window_no=?,deadline=?,execution_ref=?,result_digest=null,safe_error_code=null,wait_reason=null,updated_at=?,version_no=version_no+1
                    where tenant_id=? and source_app_id=? and id=?
                    """,window.ownerGeneration(),window.parentJobId(),window.activeReceiptId(),window.number(),FileParseFlowPersistenceSupport.at(window.deadline()),window.executionRef(),
                    FileParseFlowPersistenceSupport.at(s.clock.instant()),run.tenantId,run.sourceAppId,run.id);
            run=s.runs.scoped(ref.scope(),ref.runId());
            var nodeRepository=new MybatisFileParseFlowNodeRepository(s);var decisionRepository=new MybatisFileParseFlowDecisionRepository(s);
            var root=s.nodes.selectList(FileParseFlowPersistenceSupport.<FileParseFlowNodeEntity>scope(ref.scope()).eq("flow_run_id",run.id).eq("node_path","body").isNull("parent_node_id"));
            Long anchor=root.isEmpty()?nodeRepository.activate(ref,"body",FileParseFlowNodeIdentity.key(plan.digest(),"body",Map.of()),null,null,null,
                    plan.definition().body().kind(),null,window.executionRef()).id():root.getFirst().id;
            var evidence=new java.util.LinkedHashMap<String,Object>();evidence.put("kind","WINDOW_ADOPT");evidence.put("window",window);
            evidence.put("previousFlowGeneration",previousGeneration);evidence.put("previousExecutionWindowNo",previousWindow);
            if(window.supervisionGeneration()!=null)evidence.put("supervision",Map.of("generation",window.supervisionGeneration(),"attempt",window.supervisionAttempt()));
            decisionRepository.append(new FlowDecision(new FlowNodeRef(ref,anchor),run.generation,FileParseFlowRuntimeRecords.DecisionType.EXECUTION_WINDOW,"window/"+window.number(),
                    null,null,run.inputDigest,run.planDigest,s.json.valueToTree(evidence),null,null,null,window.executionRef()));
            for(var node:s.nodes.selectList(FileParseFlowPersistenceSupport.<FileParseFlowNodeEntity>scope(ref.scope()).eq("flow_run_id",run.id).orderByAsc("id"))) {
                if(node.acceptedAttemptId!=null)decisionRepository.append(new FlowDecision(new FlowNodeRef(ref,node.id),run.generation,FileParseFlowRuntimeRecords.DecisionType.REUSE,
                        "window/"+window.number(),null,null,run.inputDigest,run.planDigest,s.json.valueToTree(Map.of("kind","WINDOW_ACCEPTED_OUTPUT","outputDigest",node.resultDigest)),
                        node.acceptedAttemptId,null,null,window.executionRef()));
                if(List.of("SUCCEEDED","NOT_SELECTED","CANCELLED","BLOCKED_UNKNOWN").contains(node.state))continue;
                if(node.kind.equals("TOOL")) {
                    var active=s.attempts.selectList(FileParseFlowPersistenceSupport.<FileParseFlowAttemptEntity>scope(ref.scope()).eq("node_id",node.id).eq("outcome","RUNNING"));
                    for(var attempt:active) {
                        boolean unknown=attempt.nativeRefId!=null;
                        s.jdbc.update("""
                                update file_parse_flow_attempt set outcome=?,error_type=?,error_code=?,completed_at=?
                                where tenant_id=? and source_app_id=? and id=? and outcome='RUNNING'
                                """,unknown?"UNKNOWN":"KNOWN_FAILED",unknown?"UNKNOWN":"TEMPORARY",unknown?"FLOW_NATIVE_EFFECT_UNCONFIRMED":"FLOW_WINDOW_REVOKED",
                                FileParseFlowPersistenceSupport.at(s.clock.instant()),run.tenantId,run.sourceAppId,attempt.id);
                        if(unknown)node.state="BLOCKED_UNKNOWN";
                    }
                    if(!node.state.equals("BLOCKED_UNKNOWN") && (node.currentAttempt>=3 || node.state.equals("FAILED") && !"TEMPORARY".equals(node.errorType)))continue;
                }
                s.jdbc.update("""
                        update file_parse_flow_node set state=?,activation_no=activation_no+1,current_job_id=null,next_run_at=null,
                            result_digest=null,error_type=?,error_code=?,updated_at=?,version_no=version_no+1 where tenant_id=? and source_app_id=? and id=?
                        """,node.state.equals("BLOCKED_UNKNOWN")?"BLOCKED_UNKNOWN":"READY",node.state.equals("BLOCKED_UNKNOWN")?"UNKNOWN":null,
                        node.state.equals("BLOCKED_UNKNOWN")?"FLOW_NATIVE_EFFECT_UNCONFIRMED":null,FileParseFlowPersistenceSupport.at(s.clock.instant()),run.tenantId,run.sourceAppId,node.id);
            }
            for(var decision:previous) {
                if(List.of("NATIVE_PREPARATION","NATIVE_CONFIRMATION","REUSE","EXECUTION_WINDOW").contains(decision.decisionType))continue;
                var node=s.nodes.scoped(ref.scope(),decision.nodeId);
                if(decision.decisionType.equals("JOIN") && !node.state.equals("SUCCEEDED"))continue;
                var original=s.converter.decision(decision);
                decisionRepository.append(new FlowDecision(new FlowNodeRef(ref,node.id),run.generation,original.type(),original.slot(),null,original.selectedCode(),
                        original.inputDigest(),original.ruleDigest(),original.evidence().json(),original.attemptId(),original.id(),original.recognitionPathDigest(),window.executionRef()));
            }
            boolean unknown=s.jdbc.queryForObject("select exists(select 1 from file_parse_flow_node where tenant_id=? and source_app_id=? and flow_run_id=? and state='BLOCKED_UNKNOWN')",Boolean.class,run.tenantId,run.sourceAppId,run.id);
            if(unknown)s.jdbc.update("update file_parse_flow_run set state='BLOCKED_UNKNOWN',wait_reason='FLOW_NATIVE_EFFECT_UNCONFIRMED' where tenant_id=? and source_app_id=? and id=?",run.tenantId,run.sourceAppId,run.id);
            return s.converter.run(s.runs.scoped(ref.scope(),ref.runId()));
        });
    }
    @Override public FileParseFlowRuntimeRecords.Budget reserve(FileParseFlowOwner owner,FileParseFlowRuntimeRecords.Budget delta) {
        return s.tx.execute(status -> {
            s.lockOwner(owner);
            var candidates=s.runs.selectList(FileParseFlowPersistenceSupport.<FileParseFlowRunEntity>scope(owner.scope())
                    .eq("owner_kind",owner.kind().name()).eq("owner_id",owner.ownerId()).eq("owning_stage_code",owner.owningStage().name()).eq("flow_slot",owner.slot()));
            if(candidates.isEmpty()) throw new IllegalArgumentException("flow owner is not frozen");
            var target=s.lock(new FileParseFlowRunRef(owner.scope(),candidates.getFirst().id));
            require(!java.util.List.of("SUCCEEDED","FAILED","CANCELLED").contains(target.state),"terminal flow cannot reserve budget");
            s.row("file_parse_flow_run","id",target.id,owner.scope(),true);
            return s.reserve(owner,target,delta);
        });
    }
}

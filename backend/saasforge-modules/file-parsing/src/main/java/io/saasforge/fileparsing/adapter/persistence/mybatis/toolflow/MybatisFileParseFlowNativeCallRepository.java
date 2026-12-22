package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowCallIdentity;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowDefinitionIndex;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowDecision;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeCallRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.NativeCallOperation;
import tools.jackson.databind.JsonNode;
import java.util.LinkedHashMap;
import java.util.Objects;
import static io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport.at;
import static io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport.require;

/** Native rows, reference binding and preparation evidence commit before dispatch; this is no effect ledger. */
public final class MybatisFileParseFlowNativeCallRepository implements FileParseFlowNativeCallRepository {
    private final FileParseFlowPersistenceSupport s;
    private final FileParseFlowPlanResolver plans;
    private final FileParseToolRegistry tools;
    private final MybatisFileParseFlowDecisionRepository decisions;
    private final MybatisFileParseFlowDependencyRepository dependencies;
    public MybatisFileParseFlowNativeCallRepository(FileParseFlowPersistenceSupport s,FileParseFlowPlanResolver plans,FileParseToolRegistry tools) {
        this.s=Objects.requireNonNull(s);this.plans=Objects.requireNonNull(plans);this.tools=Objects.requireNonNull(tools);
        decisions=new MybatisFileParseFlowDecisionRepository(s);dependencies=new MybatisFileParseFlowDependencyRepository(s);
    }
    @Override public Reservation reserve(FileParseFlowNodeLease lease,NativeCallPlan plan,NativeCallOperation operation) {
        require(operation.nativeKind().equals(plan.nativeKind()),"FLOW_NATIVE_KIND_MISMATCH");
        var scope=lease.node().run().scope();
        var run=s.runs.scoped(scope,lease.node().run().runId());
        var node=s.nodes.scoped(scope,lease.node().nodeId());var attempt=s.attempts.scoped(scope,lease.attemptId());
        require(FileParseFlowLeaseVerifier.matches(lease,run,node,attempt),"FLOW_STALE_AUTHORITY");
        var existing=preparation(lease,plan);
        if (existing!=null) {
            // Inspection is safe after cancellation/expiry. It never grants another dispatch or accepts a node result.
            var saved=read(existing);
            require(sameCoordinates(saved.nativePlan(),plan),"FLOW_NATIVE_PLAN_IMMUTABLE");
            operation.verify(saved.reference(),saved.callIdentity(),saved.nativePlan());
            return saved;
        }
        // Resolving/rehydrating the frozen plan happens outside the short owner transaction.
        var binding=descriptor(run,node,lease,operation);
        var prior=prior(lease,plan,operation);
        return s.tx.execute(status -> {
            var locked=FileParseFlowLeaseVerifier.lockCurrent(s,lease);
            require("RUNNING".equals(locked.node().state) && "RUNNING".equals(locked.attempt().outcome),"FLOW_NATIVE_ATTEMPT_NOT_RUNNING");
            require(locked.run().planDigest.equals(run.planDigest) && binding.equals(lease.authority().toolDigest()),"FLOW_TOOL_BINDING_DRIFT");
            var raced=preparation(lease,plan);
            if (raced!=null) {
                var saved=read(raced);require(sameCoordinates(saved.nativePlan(),plan),"FLOW_NATIVE_PLAN_IMMUTABLE");
                operation.verify(saved.reference(),saved.callIdentity(),saved.nativePlan());return saved;
            }
            if(prior!=null)return reuse(lease,locked,prior,binding);
            String identity=FileParseFlowCallIdentity.of(s.converter.owner(locked.run()),lease,plan);
            var prepared=Objects.requireNonNull(operation.prepare(identity,plan));var reference=prepared.reference();
            require(reference.kind().equals(plan.nativeKind()) && reference.slot().equals(plan.slot())
                    && reference.targetBindingDigest().equals(plan.targetBindingDigest()) && reference.use()==FileParseFlowRuntimeRecords.NativeUse.DISPATCH,
                    "FLOW_NATIVE_REFERENCE_INVALID");
            operation.verify(reference,identity,plan);
            if (locked.attempt().nativeRefId==null) {
                s.jdbc.update("""
                        update file_parse_flow_attempt set native_ref_kind=?,native_ref_id=?,native_use=?,native_slot=?,target_binding_digest=?
                        where tenant_id=? and source_app_id=? and id=? and outcome='RUNNING' and native_ref_id is null
                        """,reference.kind(),reference.id(),reference.use().name(),reference.slot(),reference.targetBindingDigest(),scope.tenantId(),scope.sourceAppId(),lease.attemptId());
            }
            var evidence=s.json.valueToTree(java.util.Map.of("nativePlan",plan,"nativeReference",reference,"callIdentity",identity,"toolDigest",binding));
            decisions.append(new FlowDecision(lease.node(),lease.authority().flowGeneration(),FileParseFlowRuntimeRecords.DecisionType.NATIVE_PREPARATION,slot(lease,plan),
                    lease.attemptId(),null,plan.inputDigest(),plan.targetBindingDigest(),evidence,null,null,null,lease.executionRef()));
            dependencies.bind(new FileParseFlowRuntimeRecords.DependencySnapshot(s.ids.get(),scope,locked.run().id,lease.attemptId(),reference.kind(),reference.id(),
                    "NATIVE_CALL",plan.digest(),s.clock.instant(),lease.executionRef()));
            touch(locked.run());
            return new Reservation(reference,plan,identity,prepared.dispatchGranted());
        });
    }

    private record Prior(FileParseFlowDecisionEntity receipt,Reservation reservation) { }
    private Prior prior(FileParseFlowNodeLease lease,NativeCallPlan requested,NativeCallOperation operation) {
        var receipts=s.decisions.selectList(FileParseFlowPersistenceSupport.<FileParseFlowDecisionEntity>scope(lease.node().run().scope())
                .eq("flow_run_id",lease.node().run().runId()).eq("node_id",lease.node().nodeId()).ne("attempt_id",lease.attemptId())
                .eq("decision_type","NATIVE_PREPARATION").orderByDesc("id"));
        Prior reusable=null;
        for(var receipt:receipts) {
            var saved=read(receipt);
            if(!saved.nativePlan().slot().equals(requested.slot()))continue;
            var original=s.attempts.scoped(lease.node().run().scope(),receipt.attemptId);
            require(original!=null && original.nodeId.equals(lease.node().nodeId()) && original.attemptNo<lease.attemptNo()
                    && original.inputDigest.equals(lease.authority().inputDigest()) && original.toolDigest.equals(lease.authority().toolDigest()),"FLOW_NATIVE_REUSE_INPUT_DRIFT");
            var old=saved.nativePlan();
            require(old.nativeKind().equals(requested.nativeKind()) && old.targetCode().equals(requested.targetCode())
                    && old.targetVersion().equals(requested.targetVersion()) && old.targetBindingDigest().equals(requested.targetBindingDigest())
                    && old.inputDigest().equals(requested.inputDigest()),"FLOW_NATIVE_REUSE_TARGET_DRIFT");
            operation.verify(saved.reference(),saved.callIdentity(),old);
            NativeCallOutcome outcome;
            try {outcome=operation.lookup(saved.reference(),old);}
            catch(RuntimeException unavailable) {outcome=new NativeCallOutcome.Unknown(saved.reference(),"NATIVE_SOURCE_UNAVAILABLE");}
            require(outcome.reference().equals(saved.reference()),"FLOW_NATIVE_OUTCOME_REFERENCE_INVALID");
            if(outcome instanceof NativeCallOutcome.Unknown)return new Prior(receipt,saved);
            if(outcome instanceof NativeCallOutcome.KnownReturned) {
                if(reusable==null)reusable=new Prior(receipt,saved);
            } else {
                var failure=((NativeCallOutcome.KnownFailure)outcome).failure();
                require(failure.kind()==io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.FailureKind.TEMPORARY
                        && "KNOWN_FAILED".equals(original.outcome) && "TEMPORARY".equals(original.errorType),"FLOW_NATIVE_FAILURE_NOT_RETRYABLE");
            }
        }
        return reusable;
    }

    private Reservation reuse(FileParseFlowNodeLease lease,FileParseFlowLeaseVerifier.Locked locked,Prior prior,String binding) {
        var original=s.attempts.scoped(lease.node().run().scope(),prior.receipt().attemptId);
        require(original!=null && original.attemptNo<lease.attemptNo() && original.inputDigest.equals(lease.authority().inputDigest())
                && original.toolDigest.equals(binding),"FLOW_NATIVE_REUSE_STALE");
        var saved=prior.reservation();var source=saved.reference();
        var reference=new NativeReference(source.kind(),source.id(),FileParseFlowRuntimeRecords.NativeUse.REUSE,source.slot(),source.targetBindingDigest());
        var scope=lease.node().run().scope();
        if(locked.attempt().nativeRefId==null)s.jdbc.update("""
                update file_parse_flow_attempt set native_ref_kind=?,native_ref_id=?,native_use='REUSE',native_slot=?,target_binding_digest=?,reused_from_attempt_id=?
                where tenant_id=? and source_app_id=? and id=? and outcome='RUNNING' and native_ref_id is null
                """,reference.kind(),reference.id(),reference.slot(),reference.targetBindingDigest(),original.id,scope.tenantId(),scope.sourceAppId(),lease.attemptId());
        var evidence=s.json.valueToTree(java.util.Map.of("nativePlan",saved.nativePlan(),"nativeReference",reference,"callIdentity",saved.callIdentity(),"toolDigest",binding));
        var preparation=decisions.append(new FlowDecision(lease.node(),lease.authority().flowGeneration(),FileParseFlowRuntimeRecords.DecisionType.NATIVE_PREPARATION,
                slot(lease,saved.nativePlan()),lease.attemptId(),null,saved.nativePlan().inputDigest(),reference.targetBindingDigest(),evidence,null,null,null,lease.executionRef()));
        decisions.append(new FlowDecision(lease.node(),lease.authority().flowGeneration(),FileParseFlowRuntimeRecords.DecisionType.REUSE,
                slot(lease,saved.nativePlan()),lease.attemptId(),null,lease.authority().inputDigest(),binding,
                s.json.valueToTree(java.util.Map.of("nativePlanDigest",saved.nativePlan().digest(),"nativeReference",reference,"preparationDecisionId",preparation.id().toString())),
                original.id,prior.receipt().id,null,lease.executionRef()));
        dependencies.bind(new FileParseFlowRuntimeRecords.DependencySnapshot(s.ids.get(),scope,locked.run().id,lease.attemptId(),reference.kind(),reference.id(),
                "NATIVE_CALL",saved.nativePlan().digest(),s.clock.instant(),lease.executionRef()));
        touch(locked.run());
        return new Reservation(reference,saved.nativePlan(),saved.callIdentity(),false);
    }

    @Override public void observe(FileParseFlowNodeLease lease,Reservation reservation,NativeCallOutcome outcome) {
        require(reservation.reference().equals(outcome.reference()),"FLOW_NATIVE_OUTCOME_REFERENCE_INVALID");
        var evidence=new LinkedHashMap<String,Object>();
        evidence.put("nativeReference",outcome.reference());evidence.put("nativePlanDigest",reservation.nativePlan().digest());evidence.put("callIdentity",reservation.callIdentity());
        switch (outcome) {
            case NativeCallOutcome.KnownReturned returned -> {evidence.put("outcome","KNOWN_RETURNED");evidence.put("resultDigest",CanonicalJson.sha256Hex(returned.value()));io.saasforge.fileparsing.core.toolflow.nativecall.FileParseNativeQualityReceipt.attach(evidence,returned);}
            case NativeCallOutcome.KnownFailure failed -> {evidence.put("outcome","KNOWN_FAILED");evidence.put("failure",failed.failure());}
            case NativeCallOutcome.Unknown unknown -> {evidence.put("outcome","UNKNOWN");evidence.put("safeCode",unknown.safeCode());}
        }
        JsonNode payload=s.json.valueToTree(evidence);String digest=CanonicalJson.sha256Hex(payload);
        s.tx.executeWithoutResult(status -> {
            FileParseFlowLeaseVerifier.Locked locked;
            try {locked=FileParseFlowLeaseVerifier.lockCurrent(s,lease);}
            catch (IllegalArgumentException|IllegalStateException stale) {return;}
            if (!"RUNNING".equals(locked.node().state) || !"RUNNING".equals(locked.attempt().outcome))return;
            var prepared=preparation(lease,reservation.nativePlan());require(prepared!=null,"FLOW_NATIVE_PREPARATION_MISSING");
            var saved=read(prepared);require(saved.reference().equals(reservation.reference()) && saved.callIdentity().equals(reservation.callIdentity()),"FLOW_NATIVE_PREPARATION_DRIFT");
            decisions.append(new FlowDecision(lease.node(),lease.authority().flowGeneration(),FileParseFlowRuntimeRecords.DecisionType.NATIVE_CONFIRMATION,
                    slot(lease,reservation.nativePlan())+"/"+digest,lease.attemptId(),null,reservation.nativePlan().inputDigest(),reservation.nativePlan().targetBindingDigest(),payload,null,null,null,lease.executionRef()));
            touch(locked.run());
        });
    }

    private String descriptor(FileParseFlowRunEntity run,FileParseFlowNodeEntity node,FileParseFlowNodeLease lease,NativeCallOperation operation) {
        var plan=plans.resolve(s.converter.run(run)).plan(); require(plan.digest().equals(run.planDigest),"FLOW_PLAN_DRIFT");
        var definition=FileParseFlowDefinitionIndex.of(plan.definition().body()).get(node.nodePath);
        require(definition instanceof FileParseFlowNodeDefinition.Tool,"FLOW_NODE_NOT_A_TOOL");
        var call=(FileParseFlowNodeDefinition.Tool)definition;var descriptor=tools.require(call.tool().code(),call.tool().version()).descriptor();
        String digest=FileParseFlowCompiler.descriptorDigest(descriptor);
        require(descriptor.effectClass()!=FileParseToolDescriptor.EffectClass.PURE && descriptor.portGrants().contains(operation.requiredGrant())
                && descriptor.allowedStages().contains(s.converter.owner(run).toolStage()) && digest.equals(lease.authority().toolDigest())
                && plan.tools().stream().anyMatch(dep -> dep.code().equals(descriptor.code()) && dep.version().equals(descriptor.version())
                    && dep.implementationDigest().equals(descriptor.implementationDigest()) && dep.descriptorDigest().equals(digest)),"FLOW_NATIVE_PORT_NOT_GRANTED");
        return digest;
    }
    private FileParseFlowDecisionEntity preparation(FileParseFlowNodeLease lease,NativeCallPlan plan) {
        var values=s.decisions.selectList(FileParseFlowPersistenceSupport.<FileParseFlowDecisionEntity>scope(lease.node().run().scope())
                .eq("flow_run_id",lease.node().run().runId()).eq("node_id",lease.node().nodeId()).eq("attempt_id",lease.attemptId())
                .eq("flow_generation",lease.authority().flowGeneration()).eq("decision_type","NATIVE_PREPARATION").eq("decision_slot",slot(lease,plan)));
        require(values.size()<=1,"FLOW_NATIVE_PREPARATION_COLLISION");return values.isEmpty()?null:values.getFirst();
    }
    private Reservation read(FileParseFlowDecisionEntity value) {
        var json=s.json.readTree(value.evidence);
        require(CanonicalJson.sha256Hex(json).equals(value.evidenceDigest),"FLOW_NATIVE_PREPARATION_CORRUPTED");
        return new Reservation(s.json.treeToValue(json.path("nativeReference"),NativeReference.class),s.json.treeToValue(json.path("nativePlan"),NativeCallPlan.class),json.path("callIdentity").asText(),false);
    }
    private static String slot(FileParseFlowNodeLease lease,NativeCallPlan plan) { return "native/"+lease.attemptId()+"/"+plan.purpose()+"/"+plan.ordinal(); }
    private static boolean sameCoordinates(NativeCallPlan original,NativeCallPlan requested) {
        return original.nativeKind().equals(requested.nativeKind()) && original.targetCode().equals(requested.targetCode())
                && original.targetVersion().equals(requested.targetVersion()) && original.targetBindingDigest().equals(requested.targetBindingDigest())
                && original.inputDigest().equals(requested.inputDigest()) && original.purpose().equals(requested.purpose()) && original.ordinal()==requested.ordinal();
    }
    private void touch(FileParseFlowRunEntity run) {
        s.jdbc.update("update file_parse_flow_run set updated_at=?,version_no=version_no+1 where tenant_id=? and source_app_id=? and id=?",at(s.clock.instant()),run.tenantId,run.sourceAppId,run.id);
    }
}

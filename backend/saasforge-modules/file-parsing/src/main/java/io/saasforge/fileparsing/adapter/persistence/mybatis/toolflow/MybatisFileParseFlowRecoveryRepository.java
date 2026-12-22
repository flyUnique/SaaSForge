package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowDefinitionIndex;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowDecision;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import tools.jackson.databind.JsonNode;
import static io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport.at;
import static io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport.require;

public final class MybatisFileParseFlowRecoveryRepository implements FileParseFlowRecoveryRepository {
    private final FileParseFlowPersistenceSupport s;
    public MybatisFileParseFlowRecoveryRepository(FileParseFlowPersistenceSupport support) {s=Objects.requireNonNull(support);}
    @Override public List<Candidate> nativeCallsForRequest(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope scope,Long requestId,long afterAttemptId,int limit) {
        FileParseFlowPersistenceSupport.page(0,limit);io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.positiveId(requestId);
        require(afterAttemptId>=0,"FLOW_NATIVE_CURSOR_INVALID");
        // Inactive owners are intentionally readable here. This can confirm effects but cannot grant output acceptance.
        var ids=s.jdbc.queryForList("""
                select a.id from file_parse_flow_attempt a
                join file_parse_flow_run r on r.tenant_id=a.tenant_id and r.source_app_id=a.source_app_id and r.id=a.flow_run_id
                where a.tenant_id=? and a.source_app_id=? and r.production_request_id=? and a.id>? and a.native_ref_id is not null
                    and (a.outcome in ('RUNNING','UNKNOWN') or exists(
                        select 1 from file_parse_resource_lease l join file_parse_flow_dependency d
                            on d.tenant_id=l.tenant_id and d.source_app_id=l.source_app_id
                                and d.reference_kind=l.native_ref_kind and d.reference_id=l.native_ref_id
                        where l.tenant_id=a.tenant_id and l.source_app_id=a.source_app_id and l.owner_type='REQUEST'
                            and l.owner_id=r.production_request_id and l.request_id=r.production_request_id and l.outcome_unknown
                            and d.attempt_id=a.id and d.reference_role='NATIVE_CALL'))
                order by a.id limit ?
                """,Long.class,scope.tenantId(),scope.sourceAppId(),requestId,afterAttemptId,limit);
        var result=new ArrayList<Candidate>();
        for(var id:ids) {
            var attempt=s.attempts.scoped(scope,id);require(attempt!=null,"FLOW_NATIVE_SOURCE_DISAPPEARED");
            var run=s.runs.scoped(scope,attempt.flowRunId);var node=s.nodes.scoped(scope,attempt.nodeId);
            require(run!=null && node!=null && node.flowRunId.equals(run.id) && requestId.equals(run.productionRequestId),"FLOW_NATIVE_SOURCE_SCOPE_INVALID");
            result.add(new Candidate(s.converter.run(run),s.converter.node(node),s.converter.attempt(attempt),preparations(new FileParseFlowRunRef(scope,run.id),attempt)));
        }
        return List.copyOf(result);
    }
    @Override public List<Candidate> nativeCallsForFlow(FileParseFlowRunRef ref,long afterAttemptId,int limit) {
        FileParseFlowPersistenceSupport.page(0,limit);require(afterAttemptId>=0,"FLOW_NATIVE_CURSOR_INVALID");
        var scope=ref.scope();
        var ids=s.jdbc.queryForList("""
                select a.id from file_parse_flow_attempt a where a.tenant_id=? and a.source_app_id=? and a.flow_run_id=? and a.id>?
                    and (a.native_ref_id is not null or exists(select 1 from file_parse_flow_decision d
                        where d.tenant_id=a.tenant_id and d.source_app_id=a.source_app_id and d.flow_run_id=a.flow_run_id
                            and d.attempt_id=a.id and d.decision_type='NATIVE_PREPARATION')) order by a.id limit ?
                """,Long.class,scope.tenantId(),scope.sourceAppId(),ref.runId(),afterAttemptId,limit);
        var result=new ArrayList<Candidate>();
        for(var id:ids) {
            var attempt=s.attempts.scoped(scope,id);var run=s.runs.scoped(scope,ref.runId());
            require(attempt!=null&&run!=null&&attempt.flowRunId.equals(run.id),"FLOW_NATIVE_SOURCE_DISAPPEARED");
            var node=s.nodes.scoped(scope,attempt.nodeId);require(node!=null&&node.flowRunId.equals(run.id),"FLOW_NATIVE_SOURCE_SCOPE_INVALID");
            result.add(new Candidate(s.converter.run(run),s.converter.node(node),s.converter.attempt(attempt),preparations(ref,attempt)));
        }
        return List.copyOf(result);
    }
    private List<NativePreparation> preparations(FileParseFlowRunRef ref,FileParseFlowAttemptEntity attempt) {
        var result=new ArrayList<NativePreparation>();
        for(var receipt:s.decisions.selectList(FileParseFlowPersistenceSupport.<FileParseFlowDecisionEntity>scope(ref.scope())
                .eq("flow_run_id",ref.runId()).eq("node_id",attempt.nodeId).eq("attempt_id",attempt.id).eq("decision_type","NATIVE_PREPARATION").orderByAsc("id"))) {
            var evidence=s.converter.decision(receipt).evidence().json();
            require(evidence.path("toolDigest").asText().equals(attempt.toolDigest),"FLOW_RECOVERY_NATIVE_TOOL_DRIFT");
            result.add(new NativePreparation(receipt.id,s.json.treeToValue(evidence.path("nativePlan"),NativeCallPlan.class),
                    s.json.treeToValue(evidence.path("nativeReference"),FileParseFlowRuntimeRecords.NativeReference.class),evidence.path("callIdentity").asText()));
        }
        return List.copyOf(result);
    }
    @Override public List<Candidate> candidates(FileParseFlowRunRef ref,FlowExecutionAuthority authority) {
        return s.tx.execute(status -> {
            FileParseFlowRunEntity run;
            try {run=s.lock(ref);if(!List.of("RUNNING","WAITING","BLOCKED_UNKNOWN").contains(run.state) || !s.current(run,authority,s.clock.instant()))return List.of();}
            catch(IllegalArgumentException|IllegalStateException stale) {return List.of();}
            var ids=s.jdbc.queryForList("""
                    select n.id from file_parse_flow_node n
                    join file_parse_flow_attempt a on a.tenant_id=n.tenant_id and a.source_app_id=n.source_app_id
                        and a.flow_run_id=n.flow_run_id and a.node_id=n.id and a.attempt_no=n.current_attempt
                    left join async_job j on j.tenant_id=a.tenant_id and j.source_app_id=a.source_app_id and j.job_id=a.job_id
                    where n.tenant_id=? and n.source_app_id=? and n.flow_run_id=? and n.kind='TOOL'
                        and (n.state='BLOCKED_UNKNOWN' or (n.state='RUNNING' and
                            (j.job_id is null or j.status in ('SUCCEEDED','FAILED','CANCELLED','TIMEOUT') or j.attempts<>a.job_attempt)))
                    order by n.id limit 100
                    """,Long.class,ref.scope().tenantId(),ref.scope().sourceAppId(),ref.runId());
            var result=new ArrayList<Candidate>();
            for(var id:ids) {
                var node=s.nodes.scoped(ref.scope(),id);
                if(!authority.childJobId().equals(run.parentJobId) && !authority.childJobId().equals(node.currentJobId))continue;
                var attempts=s.attempts.selectList(FileParseFlowPersistenceSupport.<FileParseFlowAttemptEntity>scope(ref.scope())
                        .eq("flow_run_id",run.id).eq("node_id",id).eq("attempt_no",node.currentAttempt));
                require(attempts.size()==1,"FLOW_RECOVERY_ATTEMPT_MISSING");var attempt=attempts.getFirst();
                result.add(new Candidate(s.converter.run(run),s.converter.node(node),s.converter.attempt(attempt),preparations(ref,attempt)));
            }
            return List.copyOf(result);
        });
    }
    @Override public boolean recover(Candidate candidate,FlowExecutionAuthority authority,FileParseFlowPlan plan,FileParseToolDescriptor descriptor,
            Map<Long,NativeCallOutcome> outcomes) {
        require(outcomes.keySet().equals(candidate.preparations().stream().map(NativePreparation::decisionId).collect(java.util.stream.Collectors.toSet())),"FLOW_RECOVERY_NATIVE_FACTS_INCOMPLETE");
        // Bound/canonical metadata before entering the owner transaction; native response bodies remain in their own ledger.
        var evidence=new LinkedHashMap<Long,JsonNode>();
        for(var prepared:candidate.preparations()) {
            var outcome=Objects.requireNonNull(outcomes.get(prepared.decisionId()));require(outcome.reference().equals(prepared.reference()),"FLOW_RECOVERY_REFERENCE_DRIFT");
            var facts=new LinkedHashMap<String,Object>();facts.put("nativeReference",prepared.reference());facts.put("nativePlanDigest",prepared.plan().digest());facts.put("callIdentity",prepared.callIdentity());
            switch(outcome) {
                case NativeCallOutcome.KnownReturned returned -> {facts.put("outcome","KNOWN_RETURNED");facts.put("resultDigest",CanonicalJson.sha256Hex(returned.value()));io.saasforge.fileparsing.core.toolflow.nativecall.FileParseNativeQualityReceipt.attach(facts,returned);}
                case NativeCallOutcome.KnownFailure failed -> {facts.put("outcome","KNOWN_FAILED");facts.put("failure",failed.failure());}
                case NativeCallOutcome.Unknown unknown -> {facts.put("outcome","UNKNOWN");facts.put("safeCode",unknown.safeCode());}
            }
            evidence.put(prepared.decisionId(),s.json.valueToTree(facts));
        }
        return Boolean.TRUE.equals(s.tx.execute(status -> {
            var ref=new FileParseFlowRunRef(candidate.run().owner().scope(),candidate.run().id());FileParseFlowRunEntity run;
            try {run=s.lock(ref);if(!List.of("RUNNING","WAITING","BLOCKED_UNKNOWN").contains(run.state) || !s.current(run,authority,s.clock.instant()))return false;}
            catch(IllegalArgumentException|IllegalStateException stale) {return false;}
            s.row("file_parse_flow_node","id",candidate.node().id(),ref.scope(),true);var node=s.nodes.scoped(ref.scope(),candidate.node().id());
            if(node==null || !node.flowRunId.equals(run.id) || node.versionNo!=candidate.node().versionNo()
                    || node.currentAttempt!=candidate.attempt().attemptNo() || !List.of("RUNNING","BLOCKED_UNKNOWN").contains(node.state))return false;
            if(!authority.childJobId().equals(run.parentJobId) && !authority.childJobId().equals(node.currentJobId))return false;
            var attempt=s.attempts.scoped(ref.scope(),candidate.attempt().id());
            require(attempt!=null && attempt.nodeId.equals(node.id) && attempt.inputDigest.equals(candidate.attempt().inputDigest())
                    && attempt.toolDigest.equals(FileParseFlowCompiler.descriptorDigest(descriptor)),"FLOW_RECOVERY_ATTEMPT_DRIFT");
            var binding=s.json.readTree(run.planSnapshot);
            require(run.planDigest.equals(plan.digest()) && plan.definition().digest().equals(binding.path("definitionDigest").asText())
                    && s.json.valueToTree(plan.tools()).equals(binding.path("tools")),"FLOW_RECOVERY_PLAN_DRIFT");
            var call=(FileParseFlowNodeDefinition.Tool)FileParseFlowDefinitionIndex.of(plan.definition().body()).get(node.nodePath);
            require(call.tool().code().equals(descriptor.code()) && call.tool().version().equals(descriptor.version()),"FLOW_RECOVERY_TOOL_DRIFT");
            var job=s.jdbc.queryForList("select status,attempts from async_job where tenant_id=? and source_app_id=? and job_id=?",run.tenantId,run.sourceAppId,attempt.jobId);
            if(node.state.equals("RUNNING") && job.size()==1 && ((Number)job.getFirst().get("attempts")).intValue()==attempt.jobAttempt
                    && !List.of("SUCCEEDED","FAILED","CANCELLED","TIMEOUT").contains(job.getFirst().get("status")))return false;
            boolean unknown=attempt.nativeRefId!=null && (candidate.preparations().isEmpty() || outcomes.values().stream().anyMatch(value -> value instanceof NativeCallOutcome.Unknown));
            boolean returned=!outcomes.isEmpty() && outcomes.values().stream().allMatch(value -> value instanceof NativeCallOutcome.KnownReturned);
            boolean hard=outcomes.values().stream().anyMatch(value -> value instanceof NativeCallOutcome.KnownFailure failure && failure.failure().kind()==FileParseToolResult.FailureKind.HARD);
            if(unknown) {
                if(node.state.equals("BLOCKED_UNKNOWN") && attempt.outcome.equals("UNKNOWN") && run.state.equals("BLOCKED_UNKNOWN"))return false;
                if(attempt.outcome.equals("RUNNING"))finish(attempt,"UNKNOWN","UNKNOWN","FLOW_NATIVE_EFFECT_UNCONFIRMED");
                if(!node.state.equals("BLOCKED_UNKNOWN"))s.jdbc.update("update file_parse_flow_node set state='BLOCKED_UNKNOWN',next_run_at=null,error_type='UNKNOWN',error_code='FLOW_NATIVE_EFFECT_UNCONFIRMED',updated_at=?,version_no=version_no+1 where tenant_id=? and source_app_id=? and id=?",
                        at(s.clock.instant()),run.tenantId,run.sourceAppId,node.id);
                s.jdbc.update("update file_parse_flow_run set state='BLOCKED_UNKNOWN',wait_reason='FLOW_NATIVE_EFFECT_UNCONFIRMED',updated_at=?,version_no=version_no+1 where tenant_id=? and source_app_id=? and id=?",
                        at(s.clock.instant()),run.tenantId,run.sourceAppId,run.id);return false;
            }
            boolean retry=node.currentAttempt<3 && (returned || !hard && descriptor.retryContract().retryableFailures().contains(FileParseToolResult.FailureKind.TEMPORARY)
                    && node.currentAttempt<Math.min(call.retry().maxAttempts(),descriptor.retryContract().maximumAttempts()));
            if(attempt.outcome.equals("RUNNING"))finish(attempt,"KNOWN_FAILED",hard?"HARD":"TEMPORARY",hard?"FLOW_NATIVE_KNOWN_FAILURE":returned?"FLOW_ACCEPTANCE_LOST":"FLOW_WORKER_LOST");
            s.jdbc.update("update file_parse_flow_run set state='RUNNING' where tenant_id=? and source_app_id=? and id=?",run.tenantId,run.sourceAppId,run.id);
            var decisions=new MybatisFileParseFlowDecisionRepository(s);var nodeRef=new FlowNodeRef(ref,node.id);
            for(var prepared:candidate.preparations()) {
                var metadata=evidence.get(prepared.decisionId());
                decisions.append(new FlowDecision(nodeRef,run.generation,FileParseFlowRuntimeRecords.DecisionType.NATIVE_CONFIRMATION,
                        "recovery/"+prepared.decisionId()+"/"+CanonicalJson.sha256Hex(metadata),null,null,prepared.plan().inputDigest(),prepared.plan().targetBindingDigest(),metadata,
                        attempt.id,prepared.decisionId(),null,"async-job:"+authority.childJobId()+"/attempt:"+authority.childJobAttempt()));
            }
            Long reuse=null;
            if(returned && retry)reuse=decisions.append(new FlowDecision(nodeRef,run.generation,FileParseFlowRuntimeRecords.DecisionType.REUSE,"recovery/"+attempt.id,null,null,
                    attempt.inputDigest,attempt.toolDigest,s.json.valueToTree(Map.of("kind","NATIVE_ACCEPTANCE_RECOVERY","originalAttemptId",attempt.id.toString())),
                    attempt.id,candidate.preparations().getFirst().decisionId(),null,"async-job:"+authority.childJobId()+"/attempt:"+authority.childJobAttempt())).id();
            boolean sameWorker=authority.childJobId().equals(node.currentJobId) && job.size()==1 && "RUNNING".equals(job.getFirst().get("status"));
            s.jdbc.update("""
                    update file_parse_flow_node set state=?,current_job_id=?,activation_no=activation_no+?,reuse_decision_id=?,next_run_at=null,
                        error_type=?,error_code=?,updated_at=?,version_no=version_no+1 where tenant_id=? and source_app_id=? and id=?
                    """,retry?"READY":"FAILED",sameWorker?node.currentJobId:null,sameWorker?0:1,reuse,retry?null:hard?"HARD":"TEMPORARY",retry?null:"FLOW_RECOVERY_ATTEMPTS_EXHAUSTED",
                    at(s.clock.instant()),run.tenantId,run.sourceAppId,node.id);
            boolean stillUnknown=s.jdbc.queryForObject("select exists(select 1 from file_parse_flow_node where tenant_id=? and source_app_id=? and flow_run_id=? and state='BLOCKED_UNKNOWN')",Boolean.class,run.tenantId,run.sourceAppId,run.id);
            s.jdbc.update("update file_parse_flow_run set state=?,wait_reason=?,updated_at=?,version_no=version_no+1 where tenant_id=? and source_app_id=? and id=?",
                    stillUnknown?"BLOCKED_UNKNOWN":"RUNNING",stillUnknown?"FLOW_NATIVE_EFFECT_UNCONFIRMED":null,at(s.clock.instant()),run.tenantId,run.sourceAppId,run.id);
            return retry;
        }));
    }
    private void finish(FileParseFlowAttemptEntity attempt,String outcome,String errorType,String code) {
        var failure=new FileParseToolResult.Failure(FileParseToolResult.FailureKind.valueOf(errorType),code,java.util.Set.of(),List.of());
        var payload=s.json.valueToTree(new FileParseToolResult(null,List.of(),List.of(),failure));String encoded=payload.toString();
        var scope=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(attempt.tenantId,attempt.sourceAppId);
        var run=s.runs.scoped(scope,attempt.flowRunId);
        s.reserve(s.converter.owner(run),run,new FileParseFlowRuntimeRecords.Budget(0,encoded.getBytes(java.nio.charset.StandardCharsets.UTF_8).length,0));
        s.jdbc.update("update file_parse_flow_attempt set outcome=?,output_payload=?::jsonb,output_digest=?,error_type=?,error_code=?,completed_at=? where tenant_id=? and source_app_id=? and id=? and outcome='RUNNING'",
                outcome,encoded,CanonicalJson.sha256Hex(payload),errorType,code,at(s.clock.instant()),attempt.tenantId,attempt.sourceAppId,attempt.id);
    }
}

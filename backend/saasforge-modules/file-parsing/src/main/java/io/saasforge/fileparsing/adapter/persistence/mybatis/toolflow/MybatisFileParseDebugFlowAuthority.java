package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowOwner;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseDebugFlowAuthorityPort;
import java.util.Objects;
import java.util.function.Function;
import static io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport.require;

/** Dedicated child lease acceptance; the synchronous Debug owner remains unchanged. */
public final class MybatisFileParseDebugFlowAuthority implements FileParseDebugFlowAuthorityPort {
    private final FileParseFlowPersistenceSupport s;
    private final FileParseDebugRepository debug;
    public MybatisFileParseDebugFlowAuthority(FileParseFlowPersistenceSupport support, FileParseDebugRepository debug) {
        this.s=Objects.requireNonNull(support); this.debug=Objects.requireNonNull(debug);
    }
    @Override public io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowPreclaim requirePreclaim(
            io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef ref,io.saasforge.asynctask.core.AsyncJob captured) {
        var scope=ref.run().scope();
        require(captured.executionScope()==io.saasforge.security.ExecutionScope.APP && scope.tenantId().equals(captured.tenantId())
                && scope.sourceAppId().equals(captured.sourceAppId()) && captured.status()==io.saasforge.asynctask.core.AsyncJobStatus.RUNNING
                && captured.attempts()>0 && captured.cancellationRequestedAt()==null
                && io.saasforge.fileparsing.adapter.asynctask.FileParseFlowNodeAsyncJobHandler.JOB_TYPE.equals(captured.jobType())
                && "FILE_PARSE_FLOW_NODE".equals(captured.bizType()) && ref.nodeId().toString().equals(captured.bizId()),"DEBUG_FLOW_PRECLAIM_STALE");
        var payload=io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeJobPayload.parse(captured.payload());
        require(payload.flowRunId().equals(ref.run().runId()) && payload.nodeId().equals(ref.nodeId()),"DEBUG_FLOW_PRECLAIM_STALE");
        return s.tx.execute(status -> {
            var run=s.lock(ref.run());
            var owner=s.converter.owner(run); require(owner instanceof FileParseFlowOwner.DebugOwner,"DEBUG_FLOW_OWNER_REQUIRED");
            s.row("file_parse_flow_node","id",ref.nodeId(),scope,true);
            var node=s.nodes.scoped(scope,ref.nodeId());
            require(node!=null && node.flowRunId.equals(run.id) && node.kind.equals("TOOL") && captured.jobId().equals(node.currentJobId)
                    && java.util.List.of("READY","WAITING_RESOURCE","WAITING_RETRY").contains(node.state),"DEBUG_FLOW_PRECLAIM_STALE");
            var supervision=s.supervisionSnapshot(run);
            var authority=new io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority(run.ownerGeneration,run.generation,
                    run.parentJobId,run.executionWindowNo,run.deadline,captured.jobId(),captured.attempts(),
                    supervision.path("generation").asLong(-1),supervision.path("attempt").asInt(-1),run.inputDigest,run.planDigest,run.deadline);
            require(s.live(run,authority,s.clock.instant()) && run.deadline.equals(captured.timeoutAt()),"DEBUG_FLOW_PRECLAIM_STALE");
            var job=s.jdbc.queryForMap("select job_type,biz_type,biz_id,payload from async_job where tenant_id=? and source_app_id=? and job_id=?",
                    scope.tenantId(),scope.sourceAppId(),captured.jobId());
            require(captured.jobType().equals(job.get("job_type")) && captured.bizType().equals(job.get("biz_type")) && captured.bizId().equals(job.get("biz_id"))
                    && payload.equals(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeJobPayload.parse(
                            s.json.convertValue(s.json.readTree(job.get("payload").toString()),new tools.jackson.core.type.TypeReference<java.util.Map<String,Object>>() {}))),
                    "DEBUG_FLOW_PRECLAIM_STALE");
            var debugOwner=(FileParseFlowOwner.DebugOwner)owner;
            var debugScope=new FileParseDebugRecords.Scope(scope.tenantId(),scope.sourceAppId());
            var actualRun=debug.findRun(debugScope,debugOwner.runId()).orElseThrow();
            var item=debug.pageRunCases(debugScope,debugOwner.runId(),0,100).stream().filter(value -> value.runCaseId().equals(debugOwner.runCaseId())).findFirst().orElseThrow();
            return new io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowPreclaim(s.converter.run(run),s.converter.node(node),actualRun,item,
                    captured.jobId(),captured.attempts(),"async-job:"+captured.jobId()+"/attempt:"+captured.attempts());
        });
    }
    @Override public VerifiedDebugFlowOwner requireAttempt(FileParseDebugRecords.Scope scope,Long attemptId) {
        var flowScope=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(scope.tenantId(),scope.sourceAppId());
        var fact=s.attempts.scoped(flowScope,attemptId);
        require(fact!=null && "DEBUG_CASE".equals(fact.ownerKind),"DEBUG_FLOW_ATTEMPT_UNAVAILABLE");
        var run=s.runs.scoped(flowScope,fact.flowRunId); require(run!=null,"DEBUG_FLOW_RUN_UNAVAILABLE");
        var supervision=s.supervisionSnapshot(run);
        var a=new io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority(fact.ownerGeneration,fact.flowGeneration,
                fact.parentJobId,fact.executionWindowNo,fact.deadline,fact.jobId,fact.jobAttempt,
                supervision.path("generation").asLong(-1),supervision.path("attempt").asInt(-1),fact.inputDigest,fact.toolDigest,fact.leaseUntil);
        return requireCurrent(new FileParseFlowNodeLease(new io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef(
                new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef(flowScope,fact.flowRunId),fact.nodeId),
                fact.id,fact.attemptNo,a,fact.leaseToken,fact.executionRef));
    }
    @Override public <T> T transactFile(FileParseFlowNodeLease lease,
            io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference reference,
            java.util.function.BiFunction<VerifiedDebugFlowOwner,io.saasforge.fileparsing.core.debug.FileParseDebugStaging,T> publication) {
        Objects.requireNonNull(publication);
        return transact(lease,current -> {
            require("DEBUG_STAGING".equals(reference.kind()),"DEBUG_FLOW_NATIVE_FILE_REFERENCE_REQUIRED");
            var preparation=preparation(lease,reference,false);
            var plan=preparation.plan();
            var files=new io.saasforge.fileparsing.adapter.persistence.mybatis.debug.PostgresFileParseDebugStagingRepository(s.jdbc);
            var before=files.find(current.debugRun().scope(),reference.id()).orElseThrow();
            var fact=files.find(current.debugRun().scope(),before.fileCode(),true).orElseThrow();
            io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeFileCall.verifySnapshot(fact,reference,plan,
                    preparation.callIdentity(),current.flowRun().id(),lease.node().nodeId(),lease.authority().inputDigest());
            require(current.owner().equals(io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeFileCall.snapshotOwner(fact))
                    && current.debugRun().runId().equals(fact.runId()) && current.runCase().runCaseId().equals(fact.runCaseId())
                    && fact.sourceRequestIds().size()==1,"DEBUG_FLOW_NATIVE_FILE_OWNER_DRIFT");
            return publication.apply(current,fact);
        });
    }
    @Override public void requireKnownNativeSource(FileParseFlowNodeLease lease,
            io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference reference) {
        transact(lease,current -> {
            require(java.util.Set.of("OCR_RECOGNITION","AI_INVOCATION").contains(reference.kind()),"DEBUG_FLOW_RAW_NATIVE_RETURN_REQUIRED");
            var preparation=preparation(lease,reference,true); var scope=lease.node().run().scope();
            var confirmations=s.decisions.selectList(FileParseFlowPersistenceSupport.<FileParseFlowDecisionEntity>scope(scope)
                    .eq("flow_run_id",lease.node().run().runId()).eq("node_id",lease.node().nodeId()).eq("attempt_id",lease.attemptId())
                    .eq("flow_generation",lease.authority().flowGeneration()).eq("decision_type","NATIVE_CONFIRMATION"));
            boolean known=confirmations.stream().anyMatch(row -> {
                var proof=s.json.readTree(row.evidence);
                require(io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(proof).equals(row.evidenceDigest),"DEBUG_FLOW_NATIVE_SOURCE_CONFIRMATION_DRIFT");
                return proof.path("outcome").asString().equals("KNOWN_RETURNED")
                        && preparation.reference().equals(s.json.treeToValue(proof.path("nativeReference"),io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference.class))
                        && preparation.plan().digest().equals(proof.path("nativePlanDigest").asString())
                        && preparation.callIdentity().equals(proof.path("callIdentity").asString());
            });
            require(known,"DEBUG_FLOW_RAW_NATIVE_RETURN_REQUIRED"); return null;
        });
    }
    private io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository.NativePreparation preparation(FileParseFlowNodeLease lease,
            io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference reference,boolean originalUse) {
        var scope=lease.node().run().scope();
        var ids=s.jdbc.queryForList("""
                select id from file_parse_flow_decision where tenant_id=? and source_app_id=? and flow_run_id=?
                    and node_id=? and attempt_id=? and flow_generation=? and decision_type='NATIVE_PREPARATION'
                    and evidence->'nativeReference'->>'kind'=? and evidence->'nativeReference'->>'id'=? limit 2
                """,Long.class,scope.tenantId(),scope.sourceAppId(),lease.node().run().runId(),lease.node().nodeId(),lease.attemptId(),
                lease.authority().flowGeneration(),reference.kind(),reference.id().toString());
        require(ids.size()==1,"DEBUG_FLOW_NATIVE_FILE_PREPARATION_REQUIRED");
        var decision=s.decisions.scoped(scope,ids.getFirst()); var evidence=s.json.readTree(decision.evidence);
        require(io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(evidence).equals(decision.evidenceDigest)
                && sameReference(reference,s.json.treeToValue(evidence.path("nativeReference"),io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference.class),originalUse),
                "DEBUG_FLOW_NATIVE_FILE_PREPARATION_DRIFT");
        var plan=s.json.treeToValue(evidence.path("nativePlan"),io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan.class);
        return new io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository.NativePreparation(
                decision.id,plan,s.json.treeToValue(evidence.path("nativeReference"),io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference.class),evidence.path("callIdentity").asString());
    }
    private static boolean sameReference(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference expected,
            io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference actual, boolean originalUse) {
        return expected.kind().equals(actual.kind()) && expected.id().equals(actual.id()) && expected.slot().equals(actual.slot())
                && expected.targetBindingDigest().equals(actual.targetBindingDigest()) && (originalUse || expected.use()==actual.use());
    }
    @Override public <T> T transact(FileParseFlowNodeLease lease, Function<VerifiedDebugFlowOwner,T> action) {
        Objects.requireNonNull(action);
        return s.tx.execute(status -> {
            var current=FileParseFlowLeaseVerifier.lockCurrent(s,lease);
            require("RUNNING".equals(current.node().state) && "RUNNING".equals(current.attempt().outcome),"DEBUG_FLOW_CHILD_INACTIVE");
            var flow=s.converter.run(current.run());
            require(flow.owner() instanceof FileParseFlowOwner.DebugOwner,"DEBUG_FLOW_OWNER_REQUIRED");
            var owner=(FileParseFlowOwner.DebugOwner)flow.owner();
            var scope=new FileParseDebugRecords.Scope(owner.scope().tenantId(),owner.scope().sourceAppId());
            var run=debug.findRun(scope,owner.runId()).orElseThrow();
            var item=debug.pageRunCases(scope,owner.runId(),0,100).stream().filter(value -> value.runCaseId().equals(owner.runCaseId())).findFirst().orElseThrow();
            return action.apply(new VerifiedDebugFlowOwner(lease,flow,run,item));
        });
    }
}

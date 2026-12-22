package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowDecision;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowDecisionRepository;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import static io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport.require;

public final class MybatisFileParseFlowDecisionRepository implements FileParseFlowDecisionRepository {
    private final FileParseFlowPersistenceSupport s;
    public MybatisFileParseFlowDecisionRepository(FileParseFlowPersistenceSupport support) { this.s=Objects.requireNonNull(support); }
    @Override public FileParseFlowRuntimeRecords.DecisionSnapshot append(FlowDecision value) {
        return s.tx.execute(status -> {
            var ref=value.node().run();var run=s.lock(ref);
            require(run.generation==value.flowGeneration() && List.of("RUNNING","WAITING").contains(run.state),"decision generation is stale");
            var node=s.nodes.scoped(ref.scope(),value.node().nodeId());require(node!=null && node.flowRunId.equals(run.id),"decision node belongs to another flow");
            boolean retained=value.type()==FileParseFlowRuntimeRecords.DecisionType.REUSE && "DEBUG_RETAINED_FILE".equals(value.evidence().path("kind").asString());
            if(retained)requireRetainedSource(run,value);
            for(Long id:java.util.stream.Stream.of(value.attemptId(),retained?null:value.originalAttemptId()).filter(Objects::nonNull).toList()) {
                var attempt=s.attempts.scoped(ref.scope(),id);require(attempt!=null && attempt.flowRunId.equals(run.id) && attempt.nodeId.equals(node.id),"decision attempt belongs to another node");
                if(id.equals(value.attemptId()))require(attempt.flowGeneration==value.flowGeneration(),"decision attempt generation is stale");
            }
            if(value.reuseSourceDecisionId()!=null && !retained) {var source=s.decisions.scoped(ref.scope(),value.reuseSourceDecisionId());require(source!=null && source.flowRunId.equals(run.id) && source.nodeId.equals(node.id),"reuse source belongs to another node");}
            var existing=s.decisions.selectList(FileParseFlowPersistenceSupport.<FileParseFlowDecisionEntity>scope(ref.scope()).eq("node_id",node.id)
                    .eq("flow_generation",value.flowGeneration()).eq("decision_type",value.type().name()).eq("decision_slot",value.slot()));
            String digest=CanonicalJson.sha256Hex(value.evidence());
            if(!existing.isEmpty()) {
                var saved=existing.getFirst();require(saved.flowRunId.equals(run.id) && Objects.equals(saved.attemptId,value.attemptId()) && Objects.equals(saved.selectedCode,value.selectedCode())
                        && saved.inputDigest.equals(value.inputDigest()) && saved.ruleDigest.equals(value.ruleDigest()) && saved.evidenceDigest.equals(digest)
                        && io.saasforge.common.json.JsonContractSupport.canonicalTree(s.json.readTree(saved.evidence)).equals(value.evidence()) && Objects.equals(saved.originalAttemptId,value.originalAttemptId())
                        && Objects.equals(saved.reuseSourceDecisionId,value.reuseSourceDecisionId()) && Objects.equals(saved.recognitionPathDigest,value.recognitionPathDigest()),"immutable decision content differs");
                return s.converter.decision(saved);
            }
            var v=new FileParseFlowDecisionEntity();v.id=s.ids.get();v.tenantId=ref.scope().tenantId();v.sourceAppId=ref.scope().sourceAppId();v.flowRunId=run.id;v.nodeId=node.id;v.attemptId=value.attemptId();
            v.flowGeneration=value.flowGeneration();v.decisionType=value.type().name();v.decisionSlot=value.slot();v.selectedCode=value.selectedCode();v.inputDigest=value.inputDigest();v.ruleDigest=value.ruleDigest();
            v.evidenceDigest=digest;v.evidence=value.evidence().toString();v.originalAttemptId=value.originalAttemptId();v.reuseSourceDecisionId=value.reuseSourceDecisionId();v.recognitionPathDigest=value.recognitionPathDigest();
            v.occurredAt=s.clock.instant();v.executionRef=value.executionRef();s.converter.decision(v);
            s.reserve(s.converter.owner(run),run,new FileParseFlowRuntimeRecords.Budget(0,v.evidence.getBytes(StandardCharsets.UTF_8).length,0));
            s.decisions.insert(v);return s.converter.decision(v);
        });
    }
    private void requireRetainedSource(FileParseFlowRunEntity row,FlowDecision value) {
        require(s.converter.owner(row) instanceof io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.DebugOwner,"cross-owner reuse is Debug-only");
        var owner=(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.DebugOwner)s.converter.owner(row);
        var evidence=io.saasforge.common.json.JsonContractSupport.readContract(value.evidence(),
                io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileReuse.Evidence.class);
        var file=evidence.file();var original=s.attempts.scoped(owner.scope(),value.originalAttemptId());
        var prepared=s.decisions.scoped(owner.scope(),value.reuseSourceDecisionId());
        require(original!=null && prepared!=null && original.id.equals(evidence.sourceAttemptId()) && original.id.equals(file.flowAttemptId())
                && original.flowRunId.equals(evidence.sourceFlowRunId()) && original.nodeId.equals(evidence.sourceNodeId())
                && prepared.id.equals(evidence.sourcePreparationId()) && prepared.attemptId.equals(original.id)
                && prepared.flowRunId.equals(original.flowRunId) && prepared.nodeId.equals(original.nodeId)
                && "NATIVE_PREPARATION".equals(prepared.decisionType),"retained native preparation is unrelated");
        var oldFlow=s.runs.scoped(owner.scope(),original.flowRunId);
        require(oldFlow!=null && s.converter.owner(oldFlow) instanceof io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.DebugOwner,"retained source is not Debug-owned");
        var oldOwner=(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.DebugOwner)s.converter.owner(oldFlow);
        require(oldOwner.runId().equals(file.runId()) && oldOwner.runCaseId().equals(file.runCaseId()) && !oldOwner.runId().equals(owner.runId())
                && oldOwner.side()==owner.side() && oldOwner.rootCode().equals(owner.rootCode()) && oldOwner.sidePlanDigest().equals(owner.sidePlanDigest())
                && oldFlow.planDigest.equals(file.callDigest()),"retained owner slot differs");
        var debug=new io.saasforge.fileparsing.adapter.persistence.mybatis.debug.PostgresFileParseDebugRepository(s.jdbc,s.tx,s.json);
        var scope=new io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope(owner.scope().tenantId(),owner.scope().sourceAppId());
        var run=debug.findRun(scope,owner.runId()).orElseThrow();
        require(io.saasforge.fileparsing.application.debug.FileParseDebugResumeChain.read(debug,scope,run.runId()).stream().skip(1)
                .anyMatch(ancestor -> ancestor.runId().equals(file.runId())),"retained source is outside the approved resume chain");
        var currentCase=debug.pageRunCases(scope,run.runId(),0,100).stream().filter(item -> item.runCaseId().equals(owner.runCaseId())).findFirst().orElseThrow();
        var oldCase=debug.pageRunCases(scope,file.runId(),0,100).stream().filter(item -> item.runCaseId().equals(file.runCaseId())).findFirst().orElseThrow();
        var pins=debug.pinnedDependencies(scope,io.saasforge.fileparsing.core.debug.FileParseDebugRecords.OwnerType.RUN,run.runId());
        require(currentCase.caseOrder()==oldCase.caseOrder() && currentCase.revisionId().equals(oldCase.revisionId())
                && pins.contains(io.saasforge.fileparsing.application.debug.FileParseDebugResumeChain.caseDependency(file.sourceRequestId(),oldCase))
                && pins.containsAll(file.dependencies()) && debug.findTechnicalFile(scope,file.runId(),file.runCaseId(),file.id()).filter(file::equals).isPresent(),
                "retained source closure differs");
    }
    @Override public List<FileParseFlowRuntimeRecords.DecisionSnapshot> list(FileParseFlowRunRef ref,Long nodeId) {
        return s.decisions.selectList(FileParseFlowPersistenceSupport.<FileParseFlowDecisionEntity>scope(ref.scope()).eq("flow_run_id",ref.runId()).eq("node_id",nodeId).orderByAsc("id")).stream().map(s.converter::decision).toList();
    }
}

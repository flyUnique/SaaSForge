package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowExpressionResult;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeState;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowQualityEvidencePort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRuntimeRepository;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import static io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport.require;

/** Shared read-only assembly of immutable accepted facts; caller owns its native transaction/authority policy. */
final class FileParseFlowFactReader {
    private final FileParseFlowPersistenceSupport s;
    private final FileParseFlowQualityEvidencePort quality;
    FileParseFlowFactReader(FileParseFlowPersistenceSupport support, FileParseFlowQualityEvidencePort quality) {
        s=Objects.requireNonNull(support);this.quality=Objects.requireNonNull(quality);
    }
    FileParseFlowRuntimeRepository.Loaded read(FileParseFlowRuntimeRecords.FlowRunSnapshot snapshot) {
        var ref=new FileParseFlowRunRef(snapshot.owner().scope(),snapshot.id());
        var nodeRows=s.nodes.selectList(FileParseFlowPersistenceSupport.<FileParseFlowNodeEntity>scope(ref.scope()).eq("flow_run_id",snapshot.id()).orderByAsc("id").last("LIMIT 50001"));
        require(nodeRows.size()<=50000,"FLOW_PROOF_FACT_BUDGET");
        var byId=new LinkedHashMap<Long,FileParseFlowNodeEntity>();nodeRows.forEach(n -> byId.put(n.id,n));
        var attemptRows=s.attempts.selectList(FileParseFlowPersistenceSupport.<FileParseFlowAttemptEntity>scope(ref.scope()).eq("flow_run_id",snapshot.id()).orderByAsc("id").last("LIMIT 150001"));
        var byNode=new LinkedHashMap<Long,FileParseFlowAttemptEntity>();
        require(attemptRows.size()<=150000,"FLOW_PROOF_FACT_BUDGET");
        for(var a:attemptRows) {var n=byId.get(a.nodeId);if(n!=null && (Objects.equals(n.acceptedAttemptId,a.id) || n.currentAttempt==a.attemptNo))byNode.put(a.nodeId,a);}
        var decisionRows=s.decisions.selectList(FileParseFlowPersistenceSupport.<FileParseFlowDecisionEntity>scope(ref.scope()).eq("flow_run_id",snapshot.id()).orderByAsc("id").last("LIMIT 100001"));
        require(decisionRows.size()<=100000,"FLOW_PROOF_FACT_BUDGET");
        var decisionFacts=new LinkedHashMap<String,FileParseFlowRuntimeRecords.DecisionSnapshot>();
        var nativeFacts=new LinkedHashMap<Long,List<FileParseFlowRuntimeRecords.DecisionSnapshot>>();
        var evalFacts=new LinkedHashMap<String,FileParseFlowExpressionResult>();var manifestFacts=new LinkedHashMap<String,List<FileParseFlowRuntimeRecords.ManifestItem>>();
        for(var d:decisionRows) {
            var n=byId.get(d.nodeId);require(n!=null,"orphaned flow decision");var fact=s.converter.decision(d);
            if(fact.type()==FileParseFlowRuntimeRecords.DecisionType.NATIVE_PREPARATION || fact.type()==FileParseFlowRuntimeRecords.DecisionType.NATIVE_CONFIRMATION) {
                Long sourceAttempt=fact.attemptId()==null?fact.originalAttemptId():fact.attemptId();
                if(sourceAttempt!=null)nativeFacts.computeIfAbsent(sourceAttempt,ignored->new ArrayList<>()).add(fact);
            }
            if(d.flowGeneration==snapshot.generation()) {
                decisionFacts.put(n.instanceKey+"/"+d.decisionType+"/"+d.decisionSlot,fact);
                var evidence=fact.evidence().json();
                if(d.decisionType.equals("EXPRESSION_EVAL") && evidence.path("kind").asString().equals("RESULT"))
                    evalFacts.put(d.decisionSlot,FileParseFlowExpressionResult.parse(evidence.path("result")));
            }
            if(d.decisionType.equals("FOREACH_MANIFEST") && d.decisionSlot.equals("manifest"))manifestFacts.putIfAbsent(n.instanceKey,new ArrayList<>());
        }
        var itemRows=s.items.selectList(FileParseFlowPersistenceSupport.<FileParseFlowItemEntity>scope(ref.scope()).eq("flow_run_id",snapshot.id()).orderByAsc("foreach_node_id","stable_order").last("LIMIT 50001"));
        require(itemRows.size()<=50000,"FLOW_PROOF_FACT_BUDGET");
        for(var item:itemRows) {
            var n=byId.get(item.foreachNodeId);require(n!=null && manifestFacts.containsKey(n.instanceKey),"manifest item lacks its immutable collection marker");
            manifestFacts.get(n.instanceKey).add(s.converter.item(item));
        }
        var nodeFacts=new LinkedHashMap<String,FileParseFlowRuntimeRecords.NodeFact>();var unknown=new java.util.HashSet<String>();
        for(var n:nodeRows) {
            FileParseFlowRuntimeRecords.Payload output=null;FileParseToolResult.Failure failure=null;FileParseFlowRuntimeRecords.QualityEvidence observed=null;
            FileParseFlowRuntimeRecords.FailureSummary summary=null;Long terminalAttempt=null;boolean rejected=false;
            var attempt=byNode.get(n.id);
            if(n.kind.equals("TOOL") && attempt!=null) {
                var a=s.converter.attempt(attempt);
                if(a.outputPayload()!=null) {
                    var result=JsonContractSupport.readContract(a.outputPayload().json(),FileParseToolResult.class);
                    require(a.outputDigest().equals(CanonicalJson.sha256Hex(result.value()==null?a.outputPayload().json():result.value())),"accepted Tool result digest drift");
                    if(n.state.equals("SUCCEEDED")) {require(attempt.id.equals(n.acceptedAttemptId),"node lacks its exact accepted attempt");output=new FileParseFlowRuntimeRecords.Payload(result.value(),262144);observed=quality.observedFromFacts(snapshot,a,result,nativeFacts.getOrDefault(a.id(),List.of()));}
                    failure=result.failure();
                }
                if(!attempt.outcome.equals("RUNNING"))terminalAttempt=attempt.id;
            }
            var joined=decisionFacts.get(n.instanceKey+"/JOIN/result");
            if(!n.kind.equals("TOOL") && joined!=null && n.state.equals("SUCCEEDED")) {
                output=new FileParseFlowRuntimeRecords.Payload(joined.evidence().json().path("value"),262144);
                var observedJson=joined.evidence().json().path("quality");if(!observedJson.isMissingNode() && !observedJson.isNull())observed=JsonContractSupport.readContract(observedJson,FileParseFlowRuntimeRecords.QualityEvidence.class);
            }
            var failed=decisionFacts.get(n.instanceKey+"/JOIN/failure");
            if(failed!=null && n.state.equals("FAILED")) {
                var evidence=failed.evidence().json();if(!evidence.path("failure").isNull())failure=JsonContractSupport.readContract(evidence.path("failure"),FileParseToolResult.Failure.class);
                summary=JsonContractSupport.readContract(evidence.path("failureSummary"),FileParseFlowRuntimeRecords.FailureSummary.class);rejected=evidence.path("qualityRejected").asBoolean();
            }
            if(n.state.equals("BLOCKED_UNKNOWN"))unknown.add(n.instanceKey);
            nodeFacts.put(n.instanceKey,new FileParseFlowRuntimeRecords.NodeFact(s.converter.node(n),output,failure,observed,terminalAttempt,rejected,summary));
        }
        return new FileParseFlowRuntimeRepository.Loaded(snapshot,new FileParseFlowRuntimeRecords.FlowRuntimeSnapshot(snapshot.versionNo(),s.clock.instant(),nodeFacts,manifestFacts,decisionFacts,evalFacts,false,false,unknown));
    }
}

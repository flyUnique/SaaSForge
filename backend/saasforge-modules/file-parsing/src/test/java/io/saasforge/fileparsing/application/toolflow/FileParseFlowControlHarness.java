package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowReducer;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowExpressionResult;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeState;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowState;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowDelta;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Pure reducer tests supply already accepted native facts; the expression engine is real. SQL acceptance is tested separately. */
final class FileParseFlowControlHarness implements AutoCloseable {
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final Instant NOW = Instant.parse("2026-10-30T00:00:00Z");
    static final FileParseFlowScope SCOPE = new FileParseFlowScope(7L,21L);
    final FileParseToolFlowTestRuntime nativeRuntime = new FileParseToolFlowTestRuntime();
    final FileParseFlowPlan plan;
    final FileParseFlowRuntimeRecords.FlowRunSnapshot run;
    final FileParseFlowReducer reducer = new FileParseFlowReducer();
    final Map<String,FileParseFlowRuntimeRecords.NodeFact> nodes = new LinkedHashMap<>();
    final Map<String,List<FileParseFlowRuntimeRecords.ManifestItem>> manifests = new LinkedHashMap<>();
    final Map<String,FileParseFlowRuntimeRecords.DecisionSnapshot> decisions = new LinkedHashMap<>();
    final Map<String,FileParseFlowExpressionResult> evaluations = new LinkedHashMap<>();
    final Map<String,FlowDelta.Activation> activations = new LinkedHashMap<>();
    final List<FlowDelta.Decision> committedDecisions = new ArrayList<>();
    final Map<String,List<FileParseFlowRuntimeRecords.ManifestItem>> suppliedManifests = new LinkedHashMap<>();
    final Set<String> unknown = new java.util.HashSet<>();
    long ids=1000,version;
    boolean emptyAllowed,collectAllowed;

    FileParseFlowControlHarness(String body) { this(body,FileParseToolFlowTestRuntime.EMPTY,"{}"); }
    FileParseFlowControlHarness(String body,String schema,String input) {this(body,schema,input,null);}
    FileParseFlowControlHarness(FileParseFlowPlan compiled,String input) {this(null,null,input,compiled);}
    private FileParseFlowControlHarness(String body,String schema,String input,FileParseFlowPlan compiled) {
        plan=compiled==null?nativeRuntime.compiler.compile(FileParseToolFlowTestRuntime.request(body,schema)):compiled;
        run=new FileParseFlowRuntimeRecords.FlowRunSnapshot(100L,new FileParseFlowOwner.StageOwner(SCOPE,10L,FileParseStageCode.EXTRACT),
                new FileParseFlowRuntimeRecords.DefinitionReference(FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE,50L,null,null),
                plan.digest(),CanonicalJson.sha256Hex(JSON.readTree(input)),new FileParseFlowRuntimeRecords.Payload(JSON.valueToTree(Map.of("limits",plan.limits())),262144),payload(input),FileParseFlowState.RUNNING,1,7,90L,40L,1,NOW.plusSeconds(600),
                new FileParseFlowRuntimeRecords.Budget(0,0,0),new FileParseFlowRuntimeRecords.Requester("SYS_USER",8L,null),"async-job:90",NOW,NOW,0,null,null,null);
    }
    static FileParseFlowRuntimeRecords.Payload payload(String value) { return new FileParseFlowRuntimeRecords.Payload(JSON.readTree(value),262144); }
    FileParseFlowRuntimeRecords.FlowRuntimeSnapshot facts() {
        return new FileParseFlowRuntimeRecords.FlowRuntimeSnapshot(version,NOW,nodes,manifests,decisions,evaluations,emptyAllowed,collectAllowed,unknown);
    }
    FlowDelta tick() { var delta=reducer.advance(run,plan,facts());apply(delta);return delta; }
    FlowDelta settle() {
        for(int tick=0;tick<80;tick++) {
            var delta=tick();
            if(delta.status()==FlowDelta.Status.COMPLETE || delta.status()==FlowDelta.Status.FAILED || delta.status()==FlowDelta.Status.BLOCKED_UNKNOWN || delta.actionCount()==0) return delta;
        }
        throw new AssertionError("control reducer did not settle");
    }
    private void apply(FlowDelta delta) {
        for(var a:delta.activations()) {
            activations.put(a.instanceKey(),a);
            nodes.computeIfAbsent(a.instanceKey(),key -> new FileParseFlowRuntimeRecords.NodeFact(new FileParseFlowRuntimeRecords.NodeSnapshot(++ids,SCOPE,100L,a.nodePath(),a.instanceKey(),
                    a.parentInstanceKey()==null?null:nodes.get(a.parentInstanceKey()).node().id(),a.itemKey(),a.itemOrder(),a.kind(),a.kind()==FileParseFlowNodeDefinition.Kind.TOOL && !a.executable()?FileParseFlowNodeState.PENDING:FileParseFlowNodeState.READY,0,1,null,null,null,null,null,null,null,"async-job:90",NOW,NOW,0),null,null,null,null,false,null));
            var current=nodes.get(a.instanceKey());
            if(a.executable() && current.node().state()==FileParseFlowNodeState.PENDING) nodes.put(a.instanceKey(),fact(current.node(),FileParseFlowNodeState.READY,null,null,null,false,null));
        }
        for(var d:delta.decisions()) {
            var node=nodes.get(d.nodeInstanceKey()).node();
            var v=new FileParseFlowRuntimeRecords.DecisionSnapshot(++ids,SCOPE,100L,node.id(),null,1,d.type(),d.slot(),d.selectedCode(),d.inputDigest(),d.ruleDigest(),CanonicalJson.sha256Hex(d.evidence()),
                    new FileParseFlowRuntimeRecords.Payload(d.evidence(),262144),null,null,null,NOW,"async-job:90");
            decisions.put(d.nodeInstanceKey()+"/"+d.type()+"/"+d.slot(),v);committedDecisions.add(d);
        }
        for(var c:delta.completions()) {
            var prior=nodes.get(c.nodeInstanceKey());nodes.put(c.nodeInstanceKey(),fact(prior.node(),c.state(),c.output(),c.failure(),c.quality(),c.qualityRejected(),c.failureSummary()));
        }
        for(var e:delta.evaluations()) evaluations.put(e.key(),nativeRuntime.expressions.evaluate(e.plan(),e.inputs()));
        for(var m:delta.manifests()) {
            var node=nodes.get(m.nodeInstanceKey()).node();
            var fixture=suppliedManifests.get(activations.get(m.nodeInstanceKey()).staticNodeId());
            if(fixture==null)throw new AssertionError("native manifest fixture missing");
            manifests.put(m.nodeInstanceKey(),fixture.stream().map(item -> new FileParseFlowRuntimeRecords.ManifestItem(item.id(),SCOPE,100L,node.id(),item.itemKey(),item.stableOrder(),item.sourceKind(),item.sourceId(),item.sourceDigest(),item.collectionDigest(),item.inputPayload(),NOW,"async-job:90")).toList());
        }
        if(delta.actionCount()>0)version++;
    }
    List<FlowDelta.Activation> activeTools() {
        return activations.values().stream().filter(a -> a.kind()==FileParseFlowNodeDefinition.Kind.TOOL && a.executable() && !nodes.get(a.instanceKey()).node().state().terminal()).toList();
    }
    void succeed(String id,String value) { succeed(id,null,value,null); }
    void succeed(String id,String item,String value,FileParseFlowRuntimeRecords.QualityEvidence quality) {
        var a=activeTools().stream().filter(node -> node.staticNodeId().equals(id) && (item==null || item.equals(node.itemKey()))).findFirst().orElseThrow();
        var prior=nodes.get(a.instanceKey());nodes.put(a.instanceKey(),fact(prior.node(),FileParseFlowNodeState.SUCCEEDED,payload(value),null,quality,false,null));version++;
    }
    void start(String id) {start(id,null);}
    void start(String id,String item) {
        var a=activeTools().stream().filter(value -> value.staticNodeId().equals(id) && (item==null || item.equals(value.itemKey()))).findFirst().orElseThrow();var n=nodes.get(a.instanceKey()).node();
        var running=new FileParseFlowRuntimeRecords.NodeSnapshot(n.id(),SCOPE,100L,n.nodePath(),n.instanceKey(),n.parentNodeId(),n.itemKey(),n.itemOrder(),n.kind(),FileParseFlowNodeState.RUNNING,
                1,1,9000L+n.id(),null,null,null,null,null,null,"async-job:90",NOW,NOW,n.versionNo()+1);
        nodes.put(a.instanceKey(),new FileParseFlowRuntimeRecords.NodeFact(running,null,null,null,null,false,null));version++;
    }
    void fail(String id,FileParseToolResult.Failure failure) {fail(id,null,failure);}
    void fail(String id,String item,FileParseToolResult.Failure failure) {
        var a=activeTools().stream().filter(node -> node.staticNodeId().equals(id) && (item==null || item.equals(node.itemKey()))).findFirst().orElseThrow();var prior=nodes.get(a.instanceKey());
        nodes.put(a.instanceKey(),fact(prior.node(),failure.kind()==FileParseToolResult.FailureKind.UNKNOWN?FileParseFlowNodeState.BLOCKED_UNKNOWN:FileParseFlowNodeState.FAILED,null,failure,null,false,null));version++;
    }
    private FileParseFlowRuntimeRecords.NodeFact fact(FileParseFlowRuntimeRecords.NodeSnapshot n,FileParseFlowNodeState state,FileParseFlowRuntimeRecords.Payload output,FileParseToolResult.Failure failure,FileParseFlowRuntimeRecords.QualityEvidence quality,boolean qualityRejected,FileParseFlowRuntimeRecords.FailureSummary summary) {
        boolean tool=n.kind()==FileParseFlowNodeDefinition.Kind.TOOL;String digest=output==null?null:CanonicalJson.sha256Hex(output.json());
        return new FileParseFlowRuntimeRecords.NodeFact(new FileParseFlowRuntimeRecords.NodeSnapshot(n.id(),SCOPE,100L,n.nodePath(),n.instanceKey(),n.parentNodeId(),n.itemKey(),n.itemOrder(),n.kind(),state,
                tool && (state==FileParseFlowNodeState.SUCCEEDED || state==FileParseFlowNodeState.FAILED || state==FileParseFlowNodeState.BLOCKED_UNKNOWN)?1:n.currentAttempt(),1,null,tool && state==FileParseFlowNodeState.SUCCEEDED?n.id()+5000:null,null,digest,null,failure==null?null:failure.kind().name(),failure==null?null:failure.code(),"async-job:90",NOW,NOW,n.versionNo()+1),output,failure,quality,tool && (state==FileParseFlowNodeState.SUCCEEDED || state==FileParseFlowNodeState.FAILED || state==FileParseFlowNodeState.BLOCKED_UNKNOWN)?n.id()+5000:null,qualityRejected,summary);
    }
    void manifest(String loop,List<String> keys,List<String> values) {
        var collection=CanonicalJson.sha256Hex(JSON.valueToTree(keys));var list=new ArrayList<FileParseFlowRuntimeRecords.ManifestItem>();
        for(int i=0;i<keys.size();i++)list.add(new FileParseFlowRuntimeRecords.ManifestItem(++ids,SCOPE,100L,99L,keys.get(i),i,FileParseFlowRuntimeRecords.SourceKind.ARTIFACT,100L+i,"a".repeat(64),collection,payload(values.get(i)),NOW,"async-job:90"));
        suppliedManifests.put(loop,List.copyOf(list));
    }
    static FileParseFlowRuntimeRecords.QualityEvidence quality(int length,BigDecimal confidence,boolean blocked) { return new FileParseFlowRuntimeRecords.QualityEvidence(1,length,confidence,blocked); }
    @Override public void close() { nativeRuntime.close(); }
}

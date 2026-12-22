package io.saasforge.fileparsing.application.toolflow.runtime;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.adapter.toolflow.extract.CollectPagesTool;
import io.saasforge.fileparsing.adapter.toolflow.extract.DocumentInspectPageTool;
import io.saasforge.fileparsing.adapter.toolflow.transform.ProjectionTransformTool;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.FileParseAtomicExtractionTool;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeQualitySource;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowQualityEvidencePort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowReadOnlyNativeInspection;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository;
import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import tools.jackson.databind.JsonNode;

/** Accepted registered algorithms supply counts; original owning ledgers alone supply native confidence. */
public final class FileParseFlowOwnedQualityEvidence implements FileParseFlowQualityEvidencePort {
    private final FileParseFlowRecoveryRepository sources;
    private final FileParseFlowReadOnlyNativeInspection inspection;
    private final Map<String,io.saasforge.fileparsing.port.toolflow.FileParseTool> tools;
    private final Map<String,FileParseFlowNativeQualitySource> metrics;
    public FileParseFlowOwnedQualityEvidence(FileParseFlowRecoveryRepository sources,FileParseFlowReadOnlyNativeInspection inspection,
            FileParseToolRegistry tools,Collection<FileParseFlowNativeQualitySource> observations) {
        this.sources=Objects.requireNonNull(sources);this.inspection=Objects.requireNonNull(inspection);var indexed=new LinkedHashMap<String,io.saasforge.fileparsing.port.toolflow.FileParseTool>();
        for(var tool:Objects.requireNonNull(tools).list()) if(indexed.putIfAbsent(FileParseFlowCompiler.descriptorDigest(tool.descriptor()),tool)!=null)
            throw new IllegalArgumentException("duplicate Tool descriptor identity");
        this.tools=Map.copyOf(indexed);
        var registered=new LinkedHashMap<String,FileParseFlowNativeQualitySource>();
        for(var source:observations)if(registered.putIfAbsent(Objects.requireNonNull(source.nativeKind()),source)!=null)
            throw new IllegalArgumentException("duplicate original native quality source");
        metrics=Map.copyOf(registered);
    }
    @Override public FileParseFlowRuntimeRecords.QualityEvidence observed(FileParseFlowRuntimeRecords.FlowRunSnapshot run,
            FileParseFlowRuntimeRecords.AttemptSnapshot attempt,FileParseToolResult result) {
        return observe(run,attempt,result,null);
    }
    @Override public FileParseFlowRuntimeRecords.QualityEvidence observedFromFacts(FileParseFlowRuntimeRecords.FlowRunSnapshot run,
            FileParseFlowRuntimeRecords.AttemptSnapshot attempt,FileParseToolResult result,
            java.util.List<FileParseFlowRuntimeRecords.DecisionSnapshot> facts) {
        return observe(run,attempt,result,Objects.requireNonNull(facts));
    }
    private FileParseFlowRuntimeRecords.QualityEvidence observe(FileParseFlowRuntimeRecords.FlowRunSnapshot run,
            FileParseFlowRuntimeRecords.AttemptSnapshot attempt,FileParseToolResult result,
            java.util.List<FileParseFlowRuntimeRecords.DecisionSnapshot> facts) {
        if(!run.owner().scope().equals(attempt.scope()) || !run.id().equals(attempt.flowRunId()) || run.owner().kind()!=attempt.ownerKind()
                || !run.owner().ownerId().equals(attempt.ownerId()))throw new IllegalArgumentException("FLOW_QUALITY_OWNER_MISMATCH");
        if(attempt.outcome()!=FileParseFlowRuntimeRecords.AttemptOutcome.SUCCEEDED || result.failure()!=null || attempt.outputPayload()==null
                || !CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(result)).equals(CanonicalJson.sha256Hex(attempt.outputPayload().json())))
            throw new IllegalArgumentException("FLOW_QUALITY_ATTEMPT_RESULT_DRIFT");
        var tool=tools.get(attempt.toolDigest());
        if(tool==null)throw new IllegalArgumentException("FLOW_QUALITY_TOOL_UNAVAILABLE");Counts count=new Counts(0,0);var value=result.value();
        if(tool instanceof FileParseAtomicExtractionTool)count=counts(candidate(value.path("candidate")));
        else if(tool instanceof CollectPagesTool)count=counts(candidate(value.path("extractedCandidate")));
        else if(tool instanceof ProjectionTransformTool) {
            var candidates=value.path("projection").path("candidates");
            for(var entry:candidates)count=count.plus(counts(candidate(entry.path("value"))));
        } else if(tool instanceof DocumentInspectPageTool) {
            var length=value.path("nativeTextLength");if(!length.isIntegralNumber() || !length.canConvertToInt() || length.intValue()<0)
                throw new IllegalArgumentException("FLOW_QUALITY_OBSERVATION_INVALID");
            count=new Counts(0,length.intValue());
        }
        if(facts!=null) {
            var cached=confirmed(run,attempt,tool.descriptor(),count,facts);
            if(cached!=null)return cached;
        }
        var ref=new FileParseFlowRunRef(run.owner().scope(),run.id());
        var candidates=sources.nativeCallsForFlow(ref,attempt.id()-1,1);
        var original=candidates.isEmpty() || !candidates.getFirst().attempt().id().equals(attempt.id())?null:candidates.getFirst();
        if(original==null) {
            if(attempt.nativeReference()!=null || tool.descriptor().effectClass()!=FileParseToolDescriptor.EffectClass.PURE)
                throw new IllegalStateException("FLOW_QUALITY_NATIVE_SOURCE_UNCONFIRMED");
            return new FileParseFlowRuntimeRecords.QualityEvidence(count.fields(),count.text(),null,false);
        }
        if(original.preparations().isEmpty() || !original.run().owner().equals(run.owner()) || !original.run().id().equals(run.id())
                || !original.node().id().equals(attempt.nodeId()))throw new IllegalStateException("FLOW_QUALITY_NATIVE_SOURCE_UNCONFIRMED");
        BigDecimal confidence=null;boolean missingConfidence=false;int length=count.text();
        for(var preparation:original.preparations()) {
            var outcome=inspection.readOnly(original,preparation);
            if(!(outcome instanceof NativeCallOutcome.KnownReturned known) || !known.reference().equals(preparation.reference()))
                throw new IllegalStateException("FLOW_QUALITY_NATIVE_SOURCE_UNCONFIRMED");
            var provider=metrics.get(preparation.reference().kind());
            if(provider!=null) {
                var observed=Objects.requireNonNull(provider.observe(original,preparation,known));length=Math.max(length,observed.textLength());
                if(observed.confidence()==null)missingConfidence=true;
                else if(confidence==null || observed.confidence().compareTo(confidence)<0)confidence=observed.confidence();
            }
        }
        return new FileParseFlowRuntimeRecords.QualityEvidence(count.fields(),length,missingConfidence?null:confidence,false);
    }
    private static FileParseFlowRuntimeRecords.QualityEvidence confirmed(FileParseFlowRuntimeRecords.FlowRunSnapshot run,
            FileParseFlowRuntimeRecords.AttemptSnapshot attempt,FileParseToolDescriptor tool,Counts count,
            java.util.List<FileParseFlowRuntimeRecords.DecisionSnapshot> facts) {
        var prepared=new java.util.ArrayList<FileParseFlowRecoveryRepository.NativePreparation>();
        var confirmations=new java.util.ArrayList<FileParseFlowRuntimeRecords.DecisionSnapshot>();
        var json=JsonContractSupport.strictMapper();
        for(var fact:facts) {
            if(!attempt.id().equals(fact.attemptId()) && !attempt.id().equals(fact.originalAttemptId()))continue;
            if(fact.type()!=FileParseFlowRuntimeRecords.DecisionType.NATIVE_PREPARATION && fact.type()!=FileParseFlowRuntimeRecords.DecisionType.NATIVE_CONFIRMATION)continue;
            if(!fact.scope().equals(attempt.scope()) || !fact.flowRunId().equals(run.id()) || !fact.nodeId().equals(attempt.nodeId())
                    || !fact.evidenceDigest().equals(CanonicalJson.sha256Hex(fact.evidence().json())))throw new IllegalArgumentException("FLOW_QUALITY_NATIVE_CONFIRMATION_DRIFT");
            if(fact.type()==FileParseFlowRuntimeRecords.DecisionType.NATIVE_CONFIRMATION) {confirmations.add(fact);continue;}
            var body=fact.evidence().json();
            var plan=JsonContractSupport.readContract(body.path("nativePlan"),io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan.class);
            var reference=JsonContractSupport.readContract(body.path("nativeReference"),FileParseFlowRuntimeRecords.NativeReference.class);
            if(!plan.nativeKind().equals(reference.kind()) || !plan.targetBindingDigest().equals(reference.targetBindingDigest()) || !plan.slot().equals(reference.slot())
                    || !plan.inputDigest().equals(fact.inputDigest()) || !plan.targetBindingDigest().equals(fact.ruleDigest()))
                throw new IllegalArgumentException("FLOW_QUALITY_NATIVE_CONFIRMATION_DRIFT");
            prepared.add(new FileParseFlowRecoveryRepository.NativePreparation(fact.id(),plan,reference,body.path("callIdentity").asString()));
        }
        if(prepared.isEmpty())return tool.effectClass()==FileParseToolDescriptor.EffectClass.PURE && attempt.nativeReference()==null?
                new FileParseFlowRuntimeRecords.QualityEvidence(count.fields(),count.text(),null,false):null;
        BigDecimal confidence=null;boolean missing=false;int length=count.text();
        for(var preparation:prepared) {
            var known=confirmations.stream().filter(fact->{var body=fact.evidence().json();
                return fact.inputDigest().equals(preparation.plan().inputDigest()) && fact.ruleDigest().equals(preparation.plan().targetBindingDigest())
                        && preparation.plan().digest().equals(body.path("nativePlanDigest").asString()) && preparation.callIdentity().equals(body.path("callIdentity").asString())
                        && JsonContractSupport.canonicalTree(json.valueToTree(preparation.reference())).equals(body.path("nativeReference")) && "KNOWN_RETURNED".equals(body.path("outcome").asString());}).toList();
            if(known.isEmpty())return null;
            var fingerprints=known.stream().map(fact->{var value=fact.evidence().json();var quality=value.path("nativeQuality");
                return value.path("resultDigest").asString()+":"+(quality.isMissingNode()?"MISSING":CanonicalJson.sha256Hex(quality));}).distinct().toList();
            if(fingerprints.size()!=1)throw new IllegalArgumentException("FLOW_QUALITY_NATIVE_CONFIRMATION_DRIFT");
            var body=known.getFirst().evidence().json();
            io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.digest(body.path("resultDigest").asString());
            var receipt=body.path("nativeQuality");
            if(receipt.isMissingNode() || receipt.isNull()) {if("OCR_RECOGNITION".equals(preparation.reference().kind()))return null;continue;}
            var observation=JsonContractSupport.readContract(receipt,io.saasforge.fileparsing.core.toolflow.nativecall.FileParseNativeQualityReceipt.class);
            if(!observation.nativeKind().equals(preparation.reference().kind()) || !observation.knownResultDigest().equals(body.path("resultDigest").asString()))
                throw new IllegalArgumentException("FLOW_QUALITY_NATIVE_CONFIRMATION_DRIFT");
            length=Math.max(length,observation.textLength());
            if(observation.confidence()==null)missing=true;
            else if(confidence==null || observation.confidence().compareTo(confidence)<0)confidence=observation.confidence();
        }
        return new FileParseFlowRuntimeRecords.QualityEvidence(count.fields(),length,missing?null:confidence,false);
    }
    private static JsonNode candidate(JsonNode value) {return value.path("fields").isObject()?value.path("fields"):value;}
    private record Counts(int fields,int text) {Counts plus(Counts other) {return new Counts(Math.addExact(fields,other.fields),Math.addExact(text,other.text));}}
    private static Counts counts(JsonNode value) {
        var pending=new ArrayDeque<JsonNode>();pending.add(value);int visited=0,fields=0,text=0;
        while(!pending.isEmpty()) {
            if(++visited>200000)throw new IllegalArgumentException("FLOW_QUALITY_OBSERVATION_BUDGET");
            var node=pending.removeFirst();
            if(node.isObject() || node.isArray())node.forEach(pending::addLast);
            else if(!node.isNull() && !node.isMissingNode()) {fields=Math.addExact(fields,1);if(node.isString())text=Math.addExact(text,node.asString().length());}
        }
        return new Counts(fields,text);
    }
}

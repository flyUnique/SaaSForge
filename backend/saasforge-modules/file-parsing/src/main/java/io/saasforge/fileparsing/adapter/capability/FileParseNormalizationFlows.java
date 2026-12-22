package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.application.pipeline.FileParseStageProofPayloads;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowPending;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionProjectionTargets;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProjectionFrames;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.quality.FileParseQualityFlowProjection;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.transform.FileParseBuiltinNormalization;
import io.saasforge.fileparsing.core.transform.FileParseProjectionInput;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseProjectionStageFlowPort;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Native whole-group NORMALIZE coordination. It never appends a pure-transform fact or participates in quality replay. */
public final class FileParseNormalizationFlows {
    private final FileParseProductionProjectionTargets targets;
    private final FileParseExecutionUnitRepository units;
    private final FileParseProjectionFrames frames;
    private final FileParseProjectionStageFlowPort flows;
    private final ObjectMapper json;
    public FileParseNormalizationFlows(FileParseProductionProjectionTargets targets,FileParseExecutionUnitRepository units,
            FileParseProjectionFrames frames,FileParseProjectionStageFlowPort flows,ObjectMapper json) {
        this.targets=Objects.requireNonNull(targets);this.units=Objects.requireNonNull(units);this.frames=Objects.requireNonNull(frames);
        this.flows=Objects.requireNonNull(flows);this.json=Objects.requireNonNull(json);
    }
    public Optional<FileParseProcessorResult> execute(FileParseProcessorContext context) {
        require(context.stageCode()==FileParseStageCode.NORMALIZE);
        String rootView=context.safeInputs().containsKey("cleanedUnitCandidates")?"cleanedUnitCandidates":context.safeInputs().containsKey("extractedUnitCandidates")?"extractedUnitCandidates":null;
        String source=context.safeInputs().containsKey(FileParseCandidateGroupPayloads.NORMALIZED)?FileParseCandidateGroupPayloads.NORMALIZED:FileParseCandidateGroupPayloads.EXTRACTED;
        var values=new ArrayList<Value>();
        if(rootView!=null) {
            var rows=json.valueToTree(context.safeInputs().get(rootView));require(rows.isArray() && !rows.isEmpty());var seen=new java.util.HashSet<String>();
            for(var row:rows) {
                require(row.isObject() && row.propertyNames().equals(java.util.Set.of("unitCode","groupId","candidate")) && row.path("unitCode").isString()
                        && row.path("groupId").isString() && row.path("candidate").isObject() && seen.add(row.path("unitCode").asString()));
                values.add(new Value(io.saasforge.common.id.InternalIdStrings.requirePositive(row.path("groupId").asString()),row.path("unitCode").asString(),row.path("candidate")));
            }
        } else {
            if(!FileParseCandidateGroupPayloads.contains(context.safeInputs(),source)) {
                require(!context.safeParameters().containsKey("flow"));return Optional.empty();
            }
            FileParseCandidateGroupPayloads.read(json,context.safeInputs(),source).forEach(value->values.add(new Value(value.groupId(),null,value.candidate())));
        }
        var scope=new FileParseExecutionScope(context.tenantId(),context.sourceAppId(),context.requestId());
        var selected=targets.resolve(scope,values.stream().map(Value::groupId).distinct().toList(),
                context.requireWorkspace().request().profileVersionId(),FileParseStageCode.NORMALIZE);
        require(selected.keySet().equals(values.stream().map(Value::groupId).collect(java.util.stream.Collectors.toSet())));
        if(selected.values().stream().noneMatch(target->FileParseFlowHosts.isHost(target.stage())))return Optional.empty();
        var roots=new TreeMap<String,FileParseUnitSnapshot>();
        for(var unit:units.findByRequest(scope)) {
            require(scope.equals(unit.scope()));if(unit.plan().kind()!=FileParseUnitKind.ROOT)continue;
            require(unit.state()==FileParseUnitSnapshot.State.SUCCEEDED && unit.plan().parentUnitCode()==null && unit.result()!=null
                    && digest(unit.result()).equals(unit.resultDigest()) && roots.putIfAbsent(unit.plan().unitCode(),unit)==null);
        }
        if(rootView!=null)require(values.stream().allMatch(value->roots.containsKey(value.rootCode()) && value.groupId().equals(roots.get(value.rootCode()).plan().groupId()))
                && values.stream().map(Value::rootCode).collect(java.util.stream.Collectors.toSet()).equals(roots.keySet()));
        else require(roots.isEmpty());
        var grouped=new TreeMap<Long,List<Value>>();values.forEach(value->grouped.computeIfAbsent(value.groupId(),ignored->new ArrayList<>()).add(value));
        var output=new LinkedHashMap<>(context.safeInputs());var normalized=new ArrayList<FileParseCandidateGroupPayloads.GroupCandidate>();var normalizedRoots=new ArrayList<Map<String,Object>>();
        var proofs=new ArrayList<Map<String,Object>>();var anchors=new LinkedHashSet<FileParseFlowRunRef>();FileParseProcessorContext tick=null;
        for(var entry:grouped.entrySet()) {
            Long groupId=entry.getKey();var groupValues=entry.getValue();groupValues.sort(java.util.Comparator.comparing(value->Objects.toString(value.rootCode(),"")));
            var target=selected.get(groupId);var stage=target.stage();require(stage!=null);
            if(!FileParseFlowHosts.isHost(stage)) {
                require(stage.processorCode().equals("builtin.normalize") && stage.processorVersion().equals("1"));
                for(var value:groupValues)append(value,FileParseBuiltinNormalization.normalize(value.candidate()),normalized,normalizedRoots);
                continue;
            }
            var groupRoots=new TreeMap<String,FileParseUnitSnapshot>();
            roots.forEach((code,unit)->{if(groupId.equals(unit.plan().groupId()))groupRoots.put(code,unit);});
            var candidates=new ArrayList<FileParseProjectionInput.Candidate>();
            for(var value:groupValues) {
                var refs=new LinkedHashSet<String>();
                if(value.rootCode()==null) {
                    for(var member:context.requireWorkspace().groupItems())if(groupId.equals(member.groupId())) {
                        require(scope.tenantId().equals(member.tenantId()) && scope.sourceAppId().equals(member.sourceAppId()) && scope.requestId().equals(member.requestId()));
                        refs.add("artifact:"+member.artifactId());
                    }
                } else {
                    var unit=groupRoots.get(value.rootCode());require(unit!=null);
                    unit.plan().artifactIds().forEach(id->refs.add("artifact:"+id));unit.createdArtifactIds().forEach(id->refs.add("artifact:"+id));
                }
                require(!refs.isEmpty());candidates.add(new FileParseProjectionInput.Candidate(value.rootCode()==null?"group-"+groupId:value.rootCode(),List.copyOf(refs),value.candidate()));
            }
            var input=new FileParseQualityFlowProjection.Input(groupId,stage,candidates,groupRoots,List.of(),List.of(),List.of(),List.of());
            var before=groupRoots.isEmpty()?frames.buildStandalone(scope,input):frames.build(scope,input);
            if(tick==null)tick=flows.begin(context);
            FileParseQualityFlowProjection.Output returned;
            try {returned=flows.execute(tick,input);}
            catch(FileParseFlowPending wait) {anchors.addAll(wait.flows());throw new FileParseFlowPending(wait.nextRunAt(),wait.reason(),List.copyOf(anchors));}
            var proof=JsonContractSupport.readContract(returned.proof(),FileParseFlowProof.class);
            require(proof.owner() instanceof FileParseFlowOwner.StageOwner);var owner=(FileParseFlowOwner.StageOwner)proof.owner();
            require(owner.owningStage()==FileParseStageCode.NORMALIZE && groupId.equals(owner.projectionGroupId()) && owner.scope().tenantId().equals(scope.tenantId())
                    && owner.scope().sourceAppId().equals(scope.sourceAppId()) && owner.requestId().equals(scope.requestId())
                    && proof.inputDigest().equals(digest(json.createObjectNode().set("projection",before)))
                    && proof.outputDigest().equals(digest(json.createObjectNode().set("projection",returned.frame()))));
            var accepted=io.saasforge.fileparsing.core.quality.FileParseNormalizationFrames.values(before,returned.frame(),json);
            require(accepted.size()==groupValues.size());
            for(int index=0;index<groupValues.size();index++)append(groupValues.get(index),accepted.get(index).value(),normalized,normalizedRoots);
            proofs.add(Map.of("groupId",groupId.toString(),"proof",returned.proof()));anchors.add(new FileParseFlowRunRef(owner.scope(),proof.flowRunId()));
        }
        if(rootView==null)output.put(FileParseCandidateGroupPayloads.NORMALIZED,FileParseCandidateGroupPayloads.write(normalized));
        else output.put(rootView,List.copyOf(normalizedRoots));
        output.put(FileParseStageProofPayloads.FLOW_PROOFS,List.copyOf(proofs));
        io.saasforge.fileparsing.core.transform.FileParseProjectionBounds.requireEnvelope(json.valueToTree(output),io.saasforge.fileparsing.core.transform.FileParseProjectionDescriptor.Limits.DEFAULT);
        return Optional.of(FileParseProcessorResult.success(output));
    }
    private record Value(Long groupId,String rootCode,JsonNode candidate) { }
    private static void append(Value source,JsonNode candidate,List<FileParseCandidateGroupPayloads.GroupCandidate> groups,List<Map<String,Object>> roots) {
        if(source.rootCode()==null)groups.add(new FileParseCandidateGroupPayloads.GroupCandidate(source.groupId(),candidate));
        else roots.add(Map.of("unitCode",source.rootCode(),"groupId",source.groupId().toString(),"candidate",candidate.deepCopy()));
    }
    private static String digest(JsonNode value) {return CanonicalJson.sha256Hex(value);}
    private static void require(boolean valid) {if(!valid)throw new IllegalArgumentException("FLOW_NORMALIZATION_SOURCE_OR_OUTPUT_INVALID");}
}

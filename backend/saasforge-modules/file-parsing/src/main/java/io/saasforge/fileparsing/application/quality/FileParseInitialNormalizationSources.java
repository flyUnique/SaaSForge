package io.saasforge.fileparsing.application.quality;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.quality.FileParseInitialNormalizationProjection;
import io.saasforge.fileparsing.core.quality.FileParseNormalizationFrames;
import io.saasforge.fileparsing.core.quality.FileParseQualityFlowProjection;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts;
import io.saasforge.fileparsing.core.transform.FileParseProjectionInput;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Actual scoped initial receipt authority. No Stage/Tool execution, attempt allocation, File bytes or provider calls. */
final class FileParseInitialNormalizationSources implements FileParseInitialNormalizationProjection {
    private final FileParseExecutionScope scope;
    private final FileParseRequestSnapshot request;
    private final FileParseProfileVersion root;
    private final FileParseInitialFlowProjectionReader.Session receipts;
    private final Function<FileParseQualityFlowProjection.Input,JsonNode> frames;
    private final ObjectMapper json;
    FileParseInitialNormalizationSources(FileParseExecutionScope scope,FileParseRequestSnapshot request,FileParseProfileVersion root,
            FileParseInitialFlowProjectionReader.Session receipts,Function<FileParseQualityFlowProjection.Input,JsonNode> frames,ObjectMapper json) {
        this.scope=Objects.requireNonNull(scope);this.request=Objects.requireNonNull(request);this.root=Objects.requireNonNull(root);
        this.receipts=Objects.requireNonNull(receipts);this.frames=Objects.requireNonNull(frames);this.json=Objects.requireNonNull(json);
    }
    @Override public List<FileParseProjectionInput.Candidate> verify(FileParseQualityFlowProjection.Input input,String sourceView) {
        require(input.stage().stageCode()==FileParseStageCode.NORMALIZE && Set.of("extractedUnitCandidates","cleanedUnitCandidates").contains(sourceView)
                && scope.tenantId().equals(request.tenantId()) && scope.sourceAppId().equals(request.sourceAppId()) && scope.requestId().equals(request.requestId())
                && scope.sourceAppId().equals(root.appId()) && root.profileVersionId().equals(request.profileVersionId()));
        var beforeStage=root.stageConfig().stream().filter(stage->!stage.skipped() && stage.stageCode().ordinal()<FileParseStageCode.NORMALIZE.ordinal())
                .max(Comparator.comparingInt(stage->stage.stageCode().ordinal())).orElseThrow(FileParseInitialNormalizationSources::invalid);
        var before=receipts.receipt(beforeStage.stageCode());var current=receipts.receipt(FileParseStageCode.NORMALIZE);
        var policies=root.stageConfig().stream().filter(stage->!stage.skipped() && stage.stageCode()==FileParseStageCode.NORMALIZE).toList();require(policies.size()==1);
        if(!FileParseFlowHosts.isHost(input.stage())) {
            if(FileParseFlowHosts.isHost(policies.getFirst()))require(input.stage().processorCode().equals("builtin.normalize") && input.stage().processorVersion().equals("1") && input.stage().safeParameters().isEmpty());
            else require(input.stage().equals(policies.getFirst()));
        }
        require(!input.selected().isEmpty() && input.candidates().size()==input.selected().size());
        for(var candidate:input.candidates()) {
            var unit=input.selected().get(candidate.rootCode());
            require(unit!=null && unit.plan().kind()==io.saasforge.fileparsing.core.flow.FileParseUnitKind.ROOT && candidate.rootCode().equals(unit.plan().unitCode())
                    && scope.equals(unit.scope()) && input.groupId().equals(unit.plan().groupId()));
            var refs=java.util.stream.Stream.concat(unit.plan().artifactIds().stream(),unit.createdArtifactIds().stream()).distinct().map(id->"artifact:"+id).toList();
            require(candidate.sourceRefs().equals(refs));
        }
        require(current.inputDigest().equals(before.outputDigest()) && current.stageOrder()>before.stageOrder() && current.requestGeneration()>=before.requestGeneration()
                && current.asyncJobId().equals(before.asyncJobId()) && current.asyncJobId().equals(request.asyncJobId()));
        var previous=rows(receipts.payload(beforeStage.stageCode()),sourceView,input);
        require(same(json.valueToTree(previous),json.valueToTree(input.candidates())));
        var payload=receipts.payload(FileParseStageCode.NORMALIZE);var retained=payload.path("_fileParseTransformExecutions");
        require(retained.isArray() || retained.isMissingNode() && input.executions().isEmpty());var facts=new ArrayList<JsonNode>();
        for(var fact:retained) {
            require(fact.path("roots").isArray() && !fact.path("roots").isEmpty());var codes=new java.util.HashSet<String>();fact.path("roots").forEach(code->codes.add(code.asString()));
            if(codes.stream().anyMatch(input.selected()::containsKey)) {require(input.selected().keySet().containsAll(codes));facts.add(fact);}
        }
        require(facts.stream().map(CanonicalJson::toCanonicalString).sorted().toList().equals(input.executions().stream().map(CanonicalJson::toCanonicalString).sorted().toList()));
        var values=rows(payload,sourceView,input);
        if(FileParseFlowHosts.isHost(input.stage())) {
            require(input.stage().frozenFlow()!=null);
            var verified=receipts.readVerified(FileParseStageCode.NORMALIZE,input.groupId());
            require(verified.proof().planDigest().equals(input.stage().frozenFlow().plan().digest()));
            var expected=new FileParseQualityFlowProjection.Input(input.groupId(),input.stage(),input.candidates(),input.selected(),List.of(),List.of(),List.of(),List.of());
            var beforeFrame=FileParseInitialFlowProjectionReader.group(verified.input(),input.groupId().toString());
            require(same(beforeFrame,frames.apply(expected)));
            var outputFrame=FileParseInitialFlowProjectionReader.group(verified.result().value(),input.groupId().toString());
            require(same(json.valueToTree(FileParseNormalizationFrames.values(beforeFrame,outputFrame,json)),json.valueToTree(values)));
        }
        return values;
    }
    private List<FileParseProjectionInput.Candidate> rows(JsonNode payload,String view,FileParseQualityFlowProjection.Input input) {
        var supplied=payload.path(view);require(supplied.isArray() && !supplied.isEmpty());var selected=new LinkedHashMap<String,JsonNode>();var seen=new java.util.HashSet<String>();
        for(var row:supplied) {
            require(row.isObject() && row.path("unitCode").isString() && seen.add(row.path("unitCode").asString()) && row.path("groupId").isString() && row.path("candidate").isObject());
            Long group=io.saasforge.common.id.InternalIdStrings.requirePositive(row.path("groupId").asString());
            if(input.groupId().equals(group))require(input.selected().containsKey(row.path("unitCode").asString()) && selected.putIfAbsent(row.path("unitCode").asString(),row.path("candidate"))==null);
        }
        require(selected.keySet().equals(input.selected().keySet()));var result=new ArrayList<FileParseProjectionInput.Candidate>();
        for(var candidate:input.candidates()) {
            var unit=input.selected().get(candidate.rootCode());require(unit!=null && scope.equals(unit.scope()) && input.groupId().equals(unit.plan().groupId()));
            var value=selected.get(candidate.rootCode());require(value!=null);result.add(new FileParseProjectionInput.Candidate(candidate.rootCode(),candidate.sourceRefs(),value));
        }
        return List.copyOf(result);
    }
    private static boolean same(JsonNode left,JsonNode right) {return CanonicalJson.sha256Hex(left).equals(CanonicalJson.sha256Hex(right));}
    private static void require(boolean valid) {if(!valid)throw invalid();}
    private static IllegalArgumentException invalid() {return new IllegalArgumentException("FLOW_INITIAL_NORMALIZATION_AUTHORITY_INVALID");}
}

package io.saasforge.fileparsing.application.debug;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugOutcome;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan;
import io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.schema.FileParseProjectionFrameSchema;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import tools.jackson.databind.JsonNode;

/** Scope-bound metadata vocabulary; a native Golden source never claims a production Group identity. */
public final class FileParseDebugProjectionFrames {
    private FileParseDebugProjectionFrames() { }
    public static JsonNode build(FileParseFlowOwner.DebugOwner owner,FileParseDebugPlan side,FileParseVerifiedDebugSource source,List<FileParseDebugOutcome.Candidate> candidates) {
        var json=JsonContractSupport.strictMapper();var roots=roots(owner,side,source);var artifacts=artifacts(owner,side,source,roots);
        var frame=json.createObjectNode();frame.set("source",anchor(owner,side,roots,artifacts));
        var rows=frame.putArray("candidates");
        for(var candidate:candidates) {
            require(roots.stream().anyMatch(root->root.rootCode().equals(candidate.rootCode()) && Objects.equals(root.sourceGroupId(),candidate.sourceGroupId())));
            rows.add(json.valueToTree(Map.of("rootCode",candidate.rootCode(),"sourceRefs",candidate.sourceRefs(),"value",candidate.value())));
        }
        frame.putArray("retainedProblems");frame.putArray("transformations");frame.putArray("executions");
        verify(owner,side,source,frame,id->artifacts.stream().filter(value->value.artifactId().equals(id)).findFirst().orElseThrow(FileParseDebugProjectionFrames::invalid));
        return frame;
    }
    /** Rechecks every original Artifact against current scoped native metadata at actual manifest expansion. */
    public static FileParseArtifact verify(FileParseFlowOwner.DebugOwner owner,FileParseDebugPlan side,FileParseVerifiedDebugSource source,JsonNode frame,Function<Long,FileParseArtifact> current) {
        new FileParseFlowPortSchema(FileParseProjectionFrameSchema.projection()).validateValue(frame);
        var roots=roots(owner,side,source);var artifacts=artifacts(owner,side,source,roots);
        require(same(anchor(owner,side,roots,artifacts),frame.path("source")));
        for(var artifact:artifacts)require(same(JsonContractSupport.strictMapper().valueToTree(artifact),JsonContractSupport.strictMapper().valueToTree(current.apply(artifact.artifactId()))));
        var codes=roots.stream().map(FileParseDebugTechnicalPlan.Root::rootCode).collect(java.util.stream.Collectors.toSet());
        var refs=artifacts.stream().map(value->"artifact:"+value.artifactId()).collect(java.util.stream.Collectors.toSet());
        var seen=new java.util.HashSet<String>();require(!frame.path("candidates").isEmpty());
        for(var candidate:frame.path("candidates")) {
            require(codes.contains(candidate.path("rootCode").asString()) && seen.add(candidate.path("rootCode").asString()) && !candidate.path("sourceRefs").isEmpty());
            for(var reference:candidate.path("sourceRefs"))require(refs.contains(reference.asString()));
        }
        return artifacts.getFirst();
    }
    public static List<FileParseDebugTechnicalPlan.Root> roots(FileParseFlowOwner.DebugOwner owner,FileParseDebugPlan side,FileParseVerifiedDebugSource source) {
        require(owner.scope().tenantId().equals(source.scope().tenantId()) && owner.scope().sourceAppId().equals(source.scope().sourceAppId())
                && owner.scope().sourceAppId().equals(side.target().appId()) && owner.side().name().equals(side.side().name())
                && owner.sidePlanDigest().equals(side.digest()) && side.sourceDigest().equals(source.sourceDigest()));
        var all=FileParseDebugTechnicalPlan.parse(side).roots();var selected=all.stream().filter(root->root.rootCode().equals(owner.rootCode())).findFirst().orElseThrow(FileParseDebugProjectionFrames::invalid);
        return all.stream().filter(root->selected.sourceGroupId()==null?root.rootCode().equals(selected.rootCode()):selected.sourceGroupId().equals(root.sourceGroupId()))
                .sorted(java.util.Comparator.comparing(FileParseDebugTechnicalPlan.Root::rootCode)).toList();
    }
    private static List<FileParseArtifact> artifacts(FileParseFlowOwner.DebugOwner owner,FileParseDebugPlan side,FileParseVerifiedDebugSource source,List<FileParseDebugTechnicalPlan.Root> roots) {
        var ids=roots.stream().flatMap(root->root.pageArtifactIds().stream()).distinct().sorted().toList();require(!ids.isEmpty() && ids.size()<=10000);
        return ids.stream().map(id->{
            var values=source.artifacts().stream().filter(value->id.equals(value.artifactId())).toList();require(values.size()==1);var artifact=values.getFirst();
            require(owner.scope().tenantId().equals(artifact.tenantId()) && owner.scope().sourceAppId().equals(artifact.sourceAppId()) && side.sourceRequestId().equals(artifact.requestId()));return artifact;
        }).toList();
    }
    private static JsonNode anchor(FileParseFlowOwner.DebugOwner owner,FileParseDebugPlan side,List<FileParseDebugTechnicalPlan.Root> roots,List<FileParseArtifact> artifacts) {
        var json=JsonContractSupport.strictMapper();var value=json.valueToTree(Map.of("debugRunId",owner.runId().toString(),"runCaseId",owner.runCaseId().toString(),"side",owner.side().name(),
                "rootCode",owner.rootCode(),"targetDigest",side.target().digest(),"debugSource",reference(artifacts.getFirst()),
                "rootCodes",roots.stream().map(FileParseDebugTechnicalPlan.Root::rootCode).toList(),"artifacts",artifacts.stream().map(FileParseDebugProjectionFrames::reference).toList()));
        return value;
    }
    private static Map<String,String> reference(FileParseArtifact value) {return Map.of("artifactId",value.artifactId().toString(),"checksumSha256",value.checksumSha256());}
    private static boolean same(JsonNode left,JsonNode right) {return CanonicalJson.sha256Hex(left).equals(CanonicalJson.sha256Hex(right));}
    private static void require(boolean valid) {if(!valid)throw invalid();}
    private static IllegalArgumentException invalid() {return new IllegalArgumentException("DEBUG_FLOW_PROJECTION_SOURCE_INVALID");}
}

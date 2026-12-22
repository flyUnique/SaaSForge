package io.saasforge.fileparsing.application.toolflow.stage;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.quality.FileParseQualityFlowProjection;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.schema.FileParseProjectionFrameSchema;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** One native projection frame vocabulary for initial durable execution and verified quality replay. */
public final class FileParseProjectionFrames {
    private final ObjectMapper json;
    private final FileParseArtifactRepository artifacts;
    private final java.util.Optional<io.saasforge.fileparsing.port.FileParseGroupRepository> groups;
    public FileParseProjectionFrames(ObjectMapper json,FileParseArtifactRepository artifacts) {
        this.json=Objects.requireNonNull(json);this.artifacts=Objects.requireNonNull(artifacts);this.groups=java.util.Optional.empty();
    }
    public FileParseProjectionFrames(ObjectMapper json,FileParseArtifactRepository artifacts,io.saasforge.fileparsing.port.FileParseGroupRepository groups) {
        this.json=Objects.requireNonNull(json);this.artifacts=Objects.requireNonNull(artifacts);this.groups=java.util.Optional.of(Objects.requireNonNull(groups));
    }
    public JsonNode build(FileParseExecutionScope scope,FileParseQualityFlowProjection.Input input) {
        Objects.requireNonNull(scope);Objects.requireNonNull(input);
        var ids=new LinkedHashSet<Long>();
        for(var unit:new TreeMap<>(input.selected()).values()) {
            require(scope.equals(unit.scope()) && input.groupId().equals(unit.plan().groupId()));
            ids.addAll(unit.plan().artifactIds());ids.addAll(unit.createdArtifactIds());
        }
        return build(scope,input,ids,input.selected().keySet().stream().sorted().toList());
    }
    /** An actual native group is the source when ordinary extraction created no ROOT; no Unit is synthesized. */
    public JsonNode buildStandalone(FileParseExecutionScope scope,FileParseQualityFlowProjection.Input input) {
        require(input.selected().isEmpty() && input.candidates().size()==1 && input.pending().isEmpty()
                && input.retainedProblems().stream().noneMatch(problem->problem.repair()!=null));
        var repository=groups.orElseThrow(FileParseProjectionFrames::invalid);
        var group=repository.findById(scope.tenantId(),scope.sourceAppId(),scope.requestId(),input.groupId()).orElseThrow(FileParseProjectionFrames::invalid);
        require(input.groupId().equals(group.groupId()) && scope.tenantId().equals(group.tenantId()) && scope.sourceAppId().equals(group.sourceAppId())
                && scope.requestId().equals(group.requestId()) && group.state()==io.saasforge.fileparsing.core.workspace.FileParseGroupState.CONFIRMED);
        var items=repository.findItemsByGroup(scope.tenantId(),scope.sourceAppId(),scope.requestId(),input.groupId(),10001);
        require(!items.isEmpty() && items.size()<=10000);
        var ids=new LinkedHashSet<Long>();var orders=new java.util.HashSet<Integer>();
        for(var item:items)require(scope.tenantId().equals(item.tenantId()) && scope.sourceAppId().equals(item.sourceAppId()) && scope.requestId().equals(item.requestId())
                && input.groupId().equals(item.groupId()) && item.itemOrder()>=0 && orders.add(item.itemOrder()) && item.artifactId()!=null && item.artifactId()>0 && ids.add(item.artifactId()));
        return build(scope,input,ids,java.util.List.of("group-"+input.groupId()));
    }
    private JsonNode build(FileParseExecutionScope scope,FileParseQualityFlowProjection.Input input,java.util.Set<Long> ids,java.util.List<String> rootCodes) {
        require(!ids.isEmpty() && ids.size()<=10000);
        var sources=new ArrayList<Map<String,String>>();var references=new java.util.HashSet<String>();
        for(Long id:ids.stream().sorted().toList()) {
            require(id!=null && id>0);
            var artifact=artifacts.findById(scope.tenantId(),scope.sourceAppId(),scope.requestId(),id).orElseThrow(FileParseProjectionFrames::invalid);
            require(id.equals(artifact.artifactId()) && scope.tenantId().equals(artifact.tenantId()) && scope.sourceAppId().equals(artifact.sourceAppId())
                    && scope.requestId().equals(artifact.requestId()) && artifact.checksumSha256().matches("[a-f0-9]{64}"));
            sources.add(Map.of("artifactId",id.toString(),"checksumSha256",artifact.checksumSha256()));references.add("artifact:"+id);
        }
        var roots=new java.util.HashSet<>(rootCodes);require(roots.size()==rootCodes.size());
        require(!input.candidates().isEmpty() && input.candidates().stream().allMatch(candidate->roots.contains(candidate.rootCode())
                && !candidate.sourceRefs().isEmpty() && references.containsAll(candidate.sourceRefs())));
        var frame=json.createObjectNode();
        frame.set("source",json.valueToTree(Map.of("groupId",input.groupId().toString(),"rootCodes",rootCodes,"artifacts",sources)));
        frame.set("candidates",json.valueToTree(input.candidates()));frame.set("retainedProblems",json.valueToTree(input.retainedProblems()));
        frame.set("transformations",json.valueToTree(input.traces()));frame.set("executions",json.valueToTree(input.executions()));
        if(!input.pending().isEmpty()) {
            var problemSources=frame.putArray("problemSources");int blocking=input.retainedProblems().size()-input.pending().size();require(blocking>=0);
            for(int index=0;index<input.pending().size();index++) {
                var pending=input.pending().get(index);int position=blocking+index;
                require(input.selected().containsKey(pending.unitCode()) && digest(json.valueToTree(pending.problem())).equals(digest(frame.path("retainedProblems").get(position))));
                problemSources.addObject().put("problemIndex",position).put("problemDigest",digest(frame.path("retainedProblems").get(position))).put("rootCode",pending.unitCode());
            }
        }
        new FileParseFlowPortSchema(FileParseProjectionFrameSchema.projection()).validateValue(frame);return frame;
    }
    private static String digest(JsonNode value) {return CanonicalJson.sha256Hex(value);}
    private static void require(boolean valid) {if(!valid)throw invalid();}
    private static IllegalArgumentException invalid() {return new IllegalArgumentException("FLOW_PROJECTION_FRAME_INVALID");}
}

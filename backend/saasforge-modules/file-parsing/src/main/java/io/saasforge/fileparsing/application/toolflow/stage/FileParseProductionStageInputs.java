package io.saasforge.fileparsing.application.toolflow.stage;

import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import java.util.Comparator;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Scope-free lexical inputs built only from the actual native workspace and prior accepted payload. */
public final class FileParseProductionStageInputs {
    private final ObjectMapper json;
    private final FileParseFlowStageSchemas schemas;
    private final java.util.Optional<FileParseAcceptedStageArtifacts> accepted;
    public FileParseProductionStageInputs(ObjectMapper json, FileParseFlowStageSchemas schemas) {
        this.json=Objects.requireNonNull(json);this.schemas=Objects.requireNonNull(schemas);this.accepted=java.util.Optional.empty();
    }
    public FileParseProductionStageInputs(ObjectMapper json, FileParseFlowStageSchemas schemas,
            io.saasforge.fileparsing.port.FileParseStageReceiptRepository receipts) {
        this.json = Objects.requireNonNull(json); this.schemas = Objects.requireNonNull(schemas);
        this.accepted = java.util.Optional.of(new FileParseAcceptedStageArtifacts(receipts, json));
    }
    public boolean supports(FileParseStageCode stage) {
        return !Set.of(FileParseStageCode.EXTRACT,FileParseStageCode.CLEAN,FileParseStageCode.MAP,
                FileParseStageCode.AGGREGATE,FileParseStageCode.NORMALIZE).contains(stage);
    }
    public JsonNode build(FileParseProcessorContext context) {
        if(!supports(context.stageCode()))throw new IllegalArgumentException("FLOW_STAGE_INPUT_UNAVAILABLE");
        var workspace=context.requireWorkspace();var request=workspace.request();
        require(context.tenantId().equals(request.tenantId()) && context.sourceAppId().equals(request.sourceAppId()) && context.requestId().equals(request.requestId()));
        var result=json.createObjectNode();var sources=result.putArray("sources");var groups=result.putArray("groups");
        var available = new java.util.LinkedHashMap<Long, FileParseArtifact>();
        for (var artifact : workspace.artifacts()) {
            require(context.tenantId().equals(artifact.tenantId()) && context.sourceAppId().equals(artifact.sourceAppId()) && context.requestId().equals(artifact.requestId()));
            require(available.putIfAbsent(artifact.artifactId(), artifact) == null);
        }
        var eligible = new java.util.HashSet<Long>();
        available.values().stream().filter(artifact -> artifact.artifactRole() == FileParseArtifactRole.INPUT).forEach(artifact -> eligible.add(artifact.artifactId()));
        if (context.stageCode().ordinal() > FileParseStageCode.PREPROCESS.ordinal()) {
            var authority = accepted.orElseThrow(() -> new IllegalStateException("FLOW_STAGE_INPUT_AUTHORITY_UNAVAILABLE"));
            authority.preceding(new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(context.tenantId(), context.sourceAppId(), context.requestId()),
                    context.stageCode(), request.versionNo()).values().forEach(value -> eligible.addAll(value.artifactIds()));
        }
        var ordered = available.values().stream().filter(artifact -> eligible.contains(artifact.artifactId()))
                .sorted(Comparator.comparing(FileParseArtifact::artifactId)).toList();
        var members = new java.util.HashMap<Long, java.util.List<io.saasforge.fileparsing.core.workspace.FileParseGroupItem>>();
        for (var item : workspace.groupItems()) {
            require(context.tenantId().equals(item.tenantId()) && context.sourceAppId().equals(item.sourceAppId()) && context.requestId().equals(item.requestId()));
            members.computeIfAbsent(item.groupId(), ignored -> new java.util.ArrayList<>()).add(item);
        }
        for(var artifact:ordered) {
            require(context.tenantId().equals(artifact.tenantId()) && context.sourceAppId().equals(artifact.sourceAppId()) && context.requestId().equals(artifact.requestId()));
            var item=sources.addObject().put("itemKey","artifact:"+artifact.artifactId()).put("order",sources.size()-1);
            item.set("source",json.valueToTree(Map.of("artifactId",artifact.artifactId().toString(),"checksumSha256",artifact.checksumSha256())));
            item.put("contentType",artifact.contentType());item.put("sizeBytes",Long.toString(artifact.sizeBytes()));
            if(artifact.width()!=null)item.put("width",artifact.width());if(artifact.height()!=null)item.put("height",artifact.height());
        }
        for(var group:workspace.groups().stream().sorted(Comparator.comparingInt(io.saasforge.fileparsing.core.workspace.FileParseGroup::groupOrder)
                .thenComparing(io.saasforge.fileparsing.core.workspace.FileParseGroup::groupId)).toList()) {
            require(context.tenantId().equals(group.tenantId()) && context.sourceAppId().equals(group.sourceAppId()) && context.requestId().equals(group.requestId()));
            var frame=groups.addObject();var source=frame.putObject("source").put("groupId",group.groupId().toString());source.putArray("rootCodes");
            var refs=source.putArray("artifacts");
            for(var item:members.getOrDefault(group.groupId(), java.util.List.of()).stream()
                    .sorted(Comparator.comparingInt(io.saasforge.fileparsing.core.workspace.FileParseGroupItem::itemOrder)).toList()) {
                require(context.tenantId().equals(item.tenantId()) && context.sourceAppId().equals(item.sourceAppId()) && context.requestId().equals(item.requestId()));
                var artifact = available.get(item.artifactId()); require(artifact != null && eligible.contains(item.artifactId()));
                refs.add(json.valueToTree(Map.of("artifactId",artifact.artifactId().toString(),"checksumSha256",artifact.checksumSha256())));
            }
            frame.putArray("candidates");frame.putArray("retainedProblems");frame.putArray("transformations");frame.putArray("executions");
        }
        if(context.safeInputs().get("candidate")!=null) {
            var candidate=json.valueToTree(context.safeInputs().get("candidate"));require(candidate.isObject());result.set("candidate",candidate);
        }
        schemas.require(context.stageCode()).input().validateValue(result);return result;
    }
    private static void require(boolean valid) {if(!valid)throw new IllegalArgumentException("FLOW_STAGE_INPUT_SCOPE_INVALID");}
}

package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.stage.FileParseArtifactRelationWrite;
import io.saasforge.fileparsing.core.stage.FileParseArtifactWrite;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import io.saasforge.fileparsing.port.StoreFileParseArtifactCommand;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class NativeDocumentExtractProcessor implements FileParseStageProcessor {
    private static final JsonMapper MAPPER = new JsonMapper();
    private final FileParseArtifactPort artifacts;
    public NativeDocumentExtractProcessor(FileParseArtifactPort artifacts) { this.artifacts = Objects.requireNonNull(artifacts); }
    @Override public FileParseProcessorDescriptor descriptor() {
        return FileParseProcessorDescriptor.builder("builtin.native-extract", "1", FileParseStageCode.EXTRACT)
                .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS)).inputRoles(Set.of(FileParseArtifactRole.NATIVE_TEXT))
                .outputRoles(Set.of(FileParseArtifactRole.EXTRACTED_JSON)).build();
    }
    @Override public long maximumInputBytes() { return FileParseNativeContent.MAX_BYTES; }
    @Override public long maximumOutputBytes() { return 20L * 1024 * 1024; }
    @Override public FileParseProcessorResult execute(FileParseProcessorContext context) {
        if (context.stageCode() != FileParseStageCode.EXTRACT) throw new IllegalArgumentException("native extract stage mismatch");
        List<Map<String, Object>> candidates = new ArrayList<>();
        List<Long> created = new ArrayList<>();
        for (var group : context.requireWorkspace().groups()) {
            var sources = FileParseNativeArtifacts.forGroup(context, group.groupId());
            List<ObjectNode> documents = new ArrayList<>();
            long totalBytes = 0;
            for (var source : sources) {
                totalBytes = Math.addExact(totalBytes, source.sizeBytes());
                if (totalBytes > maximumInputBytes()) throw new IllegalArgumentException("native group exceeds input byte limit");
                ObjectNode document = FileParseNativeContent.candidate(source.contentType(), FileParseNativeArtifacts.read(context, source, artifacts));
                document.putArray("sourceReferences").addObject().put("artifactId", source.artifactId().toString())
                        .put("checksumSha256", source.checksumSha256());
                documents.add(document);
            }
            ObjectNode candidate = documents.size() == 1 ? documents.getFirst() : MAPPER.createObjectNode();
            if (documents.size() > 1) candidate.set("documents", MAPPER.valueToTree(documents));
            byte[] bytes = MAPPER.writeValueAsString(candidate).getBytes(StandardCharsets.UTF_8);
            if (bytes.length > maximumOutputBytes()) throw new IllegalArgumentException("native output exceeds byte limit");
            String digest = FileParseContentDigests.sha256Hex(bytes);
            var stored = artifacts.storeArtifact(new StoreFileParseArtifactCommand(context.tenantId(), context.sourceAppId(),
                    context.requestId(), FileParseArtifactRole.EXTRACTED_JSON, "application/json", bytes,
                    "native-extract:" + context.requestId() + ":" + group.groupId() + ":" + digest));
            String actorRef = "file-parse-request:" + context.requestId() + ":native-extract:" + group.groupId();
            var artifact = context.requireWorkspaceWriter().addArtifact(new FileParseArtifactWrite(context.tenantId(), context.sourceAppId(),
                    context.requestId(), null, context.stageReceiptId(), FileParseArtifactRole.EXTRACTED_JSON, stored.fileCode(),
                    stored.contentType(), stored.sizeBytes(), stored.checksumSha256(), null, null, null, null, false, true,
                    Map.of("groupId", group.groupId().toString()), "SYSTEM", null, actorRef));
            int order = 0;
            for (var source : sources) context.requireWorkspaceWriter().addArtifactRelation(new FileParseArtifactRelationWrite(
                    context.tenantId(), context.sourceAppId(), context.requestId(), source.artifactId(), artifact.artifactId(),
                    FileParseArtifactRelationType.EVIDENCE_OF, order++, "SYSTEM", null, actorRef));
            created.add(artifact.artifactId());
            candidates.add(Map.of("groupId", group.groupId().toString(), "candidate", candidate));
        }
        if (candidates.isEmpty()) throw new IllegalArgumentException("native extraction requires document groups");
        Map<String, Object> output = new LinkedHashMap<>(context.safeInputs());
        output.remove("extractedCandidate");
        output.put("extractedCandidateGroups", List.copyOf(candidates));
        return FileParseProcessorResult.success(output).withCreatedArtifactIds(created);
    }
}

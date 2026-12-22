package io.saasforge.fileparsing.adapter.capability;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageWorkspaceView;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItem;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItemRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.core.workspace.FileParseInputItem;
import io.saasforge.fileparsing.port.FileParseArtifactContent;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

public class WorkspaceArtifactExtractProcessor implements FileParseStageProcessor {

    private static final String PROCESSOR_CODE = "builtin.workspace-artifact-extract";
    private static final String PROCESSOR_VERSION = "1";
    private static final int DEFAULT_NATIVE_TEXT_MAX_CHARS = 2_000;

    private static final Set<String> TRANSIENT_ACCESS_FIELDS = Set.of(
            "inputFileUrl",
            "inputUrlExpiresAt",
            "preprocessedFileUrl",
            "preprocessedUrlExpiresAt",
            "fileUrl"
    );

    private final FileParseArtifactPort artifactPort;

    public WorkspaceArtifactExtractProcessor(FileParseArtifactPort artifactPort) {
        this.artifactPort = Objects.requireNonNull(artifactPort, "artifactPort must not be null");
    }

    @Override
    public FileParseProcessorDescriptor descriptor() {
        return FileParseProcessorDescriptor.builder(PROCESSOR_CODE, PROCESSOR_VERSION, FileParseStageCode.EXTRACT)
                .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS))
                .inputRoles(Set.of(FileParseArtifactRole.PREPROCESS_PAGE))
                .outputRoles(Set.of(FileParseArtifactRole.EXTRACTED_JSON))
                .safeParameters(safeParameterSchema())
                .build();
    }

    @Override
    public String processorCode() {
        return PROCESSOR_CODE;
    }

    @Override
    public String processorVersion() {
        return PROCESSOR_VERSION;
    }

    @Override
    public FileParseStageCode stageCode() {
        return FileParseStageCode.EXTRACT;
    }

    @Override
    public Set<FileParseExecutionTarget> allowedTargets() {
        return Set.of(FileParseExecutionTarget.IN_PROCESS);
    }

    @Override
    public boolean skippable() {
        return false;
    }

    @Override
    public long maximumInputBytes() {
        return 20L * 1024L * 1024L;
    }

    @Override
    public long maximumOutputBytes() {
        return 1024L * 1024L;
    }

    @Override
    public FileParseProcessorResult execute(FileParseProcessorContext context) {
        if (context.stageCode() != stageCode()) {
            throw new IllegalArgumentException("workspace artifact extract processor received wrong stage");
        }
        FileParseStageWorkspaceView workspace = context.requireWorkspace();
        List<FileParseArtifact> preprocessedArtifacts = preprocessedArtifacts(workspace);
        Map<String, Object> candidate = extractedCandidate(context, workspace, preprocessedArtifacts);

        Map<String, Object> output = sanitizedInputs(context.safeInputs());
        output.put("schemaVersion", optionalText(context.safeParameters().get("schemaVersion")).orElse("workspace-artifact.v1"));
        output.put("qualityScore", qualityScore(context.safeParameters().get("qualityScore")));
        output.put("extractedArtifactRole", FileParseArtifactRole.EXTRACTED_JSON.name());
        output.put("workspaceArtifactCount", preprocessedArtifacts.size());
        output.put("nativeTextArtifactCount", nativeTextArtifacts(workspace).size());
        output.put("extractedCandidate", candidate);
        return FileParseProcessorResult.success(output);
    }

    private Map<String, Object> extractedCandidate(
            FileParseProcessorContext context,
            FileParseStageWorkspaceView workspace,
            List<FileParseArtifact> preprocessedArtifacts
    ) {
        FileParseRequestSnapshot request = workspace.request();
        List<Map<String, Object>> groups = confirmedGroupArtifacts(workspace, preprocessedArtifacts)
                .stream()
                .map(group -> groupSummary(context, workspace, group))
                .toList();

        Map<String, Object> candidate = new LinkedHashMap<>();
        candidate.put("requestId", request.requestId().toString());
        candidate.put("profileCode", optionalText(context.safeInputs().get("profileCode")).orElse(request.profileCode()));
        candidate.put("extractedBy", PROCESSOR_CODE);
        candidate.put("groupCount", groups.size());
        candidate.put("groups", groups);
        return Map.copyOf(candidate);
    }

    private List<ConfirmedGroupArtifacts> confirmedGroupArtifacts(
            FileParseStageWorkspaceView workspace,
            List<FileParseArtifact> preprocessedArtifacts
    ) {
        Map<Long, FileParseArtifact> artifactsById = preprocessedArtifacts.stream()
                .collect(Collectors.toMap(FileParseArtifact::artifactId, Function.identity()));
        Map<Long, List<FileParseGroupItem>> itemsByGroupId = workspace.groupItems()
                .stream()
                .filter(item -> item.roleInGroup() == FileParseGroupItemRole.PAGE)
                .collect(Collectors.groupingBy(FileParseGroupItem::groupId));
        List<FileParseGroup> confirmedGroups = workspace.groups()
                .stream()
                .filter(group -> group.state() == FileParseGroupState.CONFIRMED)
                .sorted(Comparator.comparingInt(FileParseGroup::groupOrder)
                        .thenComparing(FileParseGroup::groupId))
                .toList();
        if (confirmedGroups.isEmpty()) {
            return List.of(new ConfirmedGroupArtifacts(
                    null,
                    orderedArtifacts(workspace, preprocessedArtifacts)
            ));
        }
        List<ConfirmedGroupArtifacts> groups = new ArrayList<>();
        for (FileParseGroup group : confirmedGroups) {
            List<FileParseArtifact> artifacts = itemsByGroupId.getOrDefault(group.groupId(), List.of())
                    .stream()
                    .sorted(Comparator.comparingInt(FileParseGroupItem::itemOrder)
                            .thenComparing(FileParseGroupItem::groupItemId))
                    .map(item -> artifactsById.get(workspace.inputArtifactId(item.artifactId())))
                    .filter(Objects::nonNull)
                    .toList();
            groups.add(new ConfirmedGroupArtifacts(group, artifacts));
        }
        return List.copyOf(groups);
    }

    private Map<String, Object> groupSummary(
            FileParseProcessorContext context,
            FileParseStageWorkspaceView workspace,
            ConfirmedGroupArtifacts groupArtifacts
    ) {
        FileParseGroup group = groupArtifacts.group();
        List<FileParseArtifact> artifacts = groupArtifacts.artifacts();
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("groupId", group == null ? null : group.groupId().toString());
        value.put("groupCode", group == null ? "ungrouped" : group.groupCode());
        value.put("groupType", group == null ? "document" : group.groupType());
        value.put("groupOrder", group == null ? 0 : group.groupOrder());
        value.put("artifactCount", artifacts.size());
        nativeTextPreview(context, workspace, artifacts).ifPresent(text -> value.put("nativeTextPreview", text));
        value.put("artifacts", artifacts.stream()
                .map(WorkspaceArtifactExtractProcessor::artifactSummary)
                .toList());
        return immutableMapAllowingNullValues(value);
    }

    private Optional<String> nativeTextPreview(
            FileParseProcessorContext context,
            FileParseStageWorkspaceView workspace,
            List<FileParseArtifact> artifacts
    ) {
        int maximumChars = nativeTextMaxChars(context.safeParameters().get("nativeTextMaxChars"));
        if (maximumChars < 1 || artifacts.isEmpty()) {
            return Optional.empty();
        }
        Set<Long> inputItemIds = artifacts.stream()
                .map(FileParseArtifact::inputItemId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        StringBuilder builder = new StringBuilder();
        for (FileParseArtifact artifact : orderedNativeTextArtifacts(workspace, inputItemIds)) {
            if (!builder.isEmpty()) {
                builder.append('\n');
            }
            FileParseArtifactContent content = artifactPort.readContent(new ReadFileParseArtifactContentCommand(
                    context.tenantId(),
                    context.sourceAppId(),
                    context.requestId(),
                    artifact.fileCode(),
                    FileParseArtifactRole.NATIVE_TEXT,
                    "file-parse-workspace-artifact-extract",
                    Set.of("text/plain")
            ));
            builder.append(new String(content.bytes(), StandardCharsets.UTF_8));
            if (builder.length() >= maximumChars) {
                break;
            }
        }
        if (builder.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(builder.substring(0, Math.min(builder.length(), maximumChars)).trim());
    }

    private List<FileParseArtifact> orderedNativeTextArtifacts(
            FileParseStageWorkspaceView workspace,
            Set<Long> inputItemIds
    ) {
        if (inputItemIds.isEmpty()) {
            return List.of();
        }
        Map<Long, Integer> inputOrder = inputOrder(workspace.inputItems());
        return nativeTextArtifacts(workspace).stream()
                .filter(artifact -> artifact.inputItemId() != null && inputItemIds.contains(artifact.inputItemId()))
                .sorted(Comparator.comparingInt((FileParseArtifact artifact) -> inputOrder.getOrDefault(
                                artifact.inputItemId(),
                                Integer.MAX_VALUE
                        ))
                        .thenComparing(FileParseArtifact::artifactId))
                .toList();
    }

    private static List<FileParseArtifact> preprocessedArtifacts(FileParseStageWorkspaceView workspace) {
        return workspace.artifacts()
                .stream()
                .filter(artifact -> artifact.artifactRole() == FileParseArtifactRole.PREPROCESS_PAGE)
                .filter(FileParseArtifact::groupable)
                .toList();
    }

    private static List<FileParseArtifact> nativeTextArtifacts(FileParseStageWorkspaceView workspace) {
        return workspace.artifacts()
                .stream()
                .filter(artifact -> artifact.artifactRole() == FileParseArtifactRole.NATIVE_TEXT)
                .toList();
    }

    private static List<FileParseArtifact> orderedArtifacts(
            FileParseStageWorkspaceView workspace,
            List<FileParseArtifact> artifacts
    ) {
        Map<Long, Integer> inputOrder = inputOrder(workspace.inputItems());
        return artifacts.stream()
                .sorted(Comparator.comparingInt((FileParseArtifact artifact) -> inputOrder.getOrDefault(
                                artifact.inputItemId(),
                                Integer.MAX_VALUE
                        ))
                        .thenComparing(artifact -> artifact.pageIndex() == null ? Integer.MAX_VALUE : artifact.pageIndex())
                        .thenComparing(FileParseArtifact::artifactId))
                .toList();
    }

    private static Map<Long, Integer> inputOrder(List<FileParseInputItem> inputItems) {
        return inputItems.stream()
                .collect(Collectors.toMap(
                        FileParseInputItem::inputItemId,
                        FileParseInputItem::itemOrder,
                        Math::min
                ));
    }

    private static Map<String, Object> artifactSummary(FileParseArtifact artifact) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("artifactId", artifact.artifactId().toString());
        value.put("inputItemId", artifact.inputItemId() == null ? null : artifact.inputItemId().toString());
        value.put("fileCode", artifact.fileCode());
        value.put("contentType", artifact.contentType());
        value.put("sizeBytes", artifact.sizeBytes());
        value.put("checksumSha256", artifact.checksumSha256());
        value.put("pageIndex", artifact.pageIndex());
        value.put("pageLabel", artifact.pageLabel());
        value.put("width", artifact.width());
        value.put("height", artifact.height());
        return immutableMapAllowingNullValues(value);
    }

    private static Map<String, Object> sanitizedInputs(Map<String, Object> inputs) {
        Map<String, Object> output = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : inputs.entrySet()) {
            if (!TRANSIENT_ACCESS_FIELDS.contains(entry.getKey())) {
                output.put(entry.getKey(), entry.getValue());
            }
        }
        return output;
    }

    private static JsonNode safeParameterSchema() {
        ObjectNode root = JsonNodeFactory.instance.objectNode();
        root.put("type", "object");
        ObjectNode properties = root.putObject("properties");
        properties.putObject("schemaVersion")
                .put("type", "string")
                .put("maxLength", 64);
        properties.putObject("qualityScore")
                .put("type", "integer")
                .put("minimum", 0)
                .put("maximum", 100);
        properties.putObject("nativeTextMaxChars")
                .put("type", "integer")
                .put("minimum", 0)
                .put("maximum", 32_000);
        return root;
    }

    private static int qualityScore(Object value) {
        if (value == null) {
            return 90;
        }
        int score = intValue(value, "qualityScore");
        if (score < 0 || score > 100) {
            throw new IllegalArgumentException("qualityScore must be between 0 and 100");
        }
        return score;
    }

    private static int nativeTextMaxChars(Object value) {
        if (value == null) {
            return DEFAULT_NATIVE_TEXT_MAX_CHARS;
        }
        int maximumChars = intValue(value, "nativeTextMaxChars");
        if (maximumChars < 0 || maximumChars > 32_000) {
            throw new IllegalArgumentException("nativeTextMaxChars must be between 0 and 32000");
        }
        return maximumChars;
    }

    private static int intValue(Object value, String fieldName) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            return Integer.parseInt(text);
        }
        throw new IllegalArgumentException(fieldName + " must be numeric");
    }

    private static Optional<String> optionalText(Object value) {
        if (value == null || value.toString().isBlank()) {
            return Optional.empty();
        }
        return Optional.of(value.toString().trim());
    }

    private static Map<String, Object> immutableMapAllowingNullValues(Map<String, Object> value) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(value));
    }

    private record ConfirmedGroupArtifacts(FileParseGroup group, List<FileParseArtifact> artifacts) {

        private ConfirmedGroupArtifacts {
            artifacts = List.copyOf(Objects.requireNonNull(artifacts, "artifacts must not be null"));
        }
    }
}

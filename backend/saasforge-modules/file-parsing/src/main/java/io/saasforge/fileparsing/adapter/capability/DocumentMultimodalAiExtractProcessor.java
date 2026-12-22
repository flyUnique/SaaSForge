package io.saasforge.fileparsing.adapter.capability;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.stage.FileParseArtifactWrite;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseWorkspaceWriter;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.core.stage.FormalFileParseAiOutput;
import io.saasforge.fileparsing.core.stage.FormalFileParseAiSource;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.file.application.FileStorageException;
import io.saasforge.file.application.FileStorageWriteUnknownException;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItem;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItemRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.port.ExecuteFileParseMultimodalAiCommand;
import io.saasforge.fileparsing.port.FileParseAiExecutionContextResolver;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseMultimodalAiResult;
import io.saasforge.fileparsing.port.FileParseMultimodalAiService;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import io.saasforge.fileparsing.port.StoreFileParseArtifactCommand;
import io.saasforge.fileparsing.port.StoredFileParseArtifact;
import io.saasforge.security.SecurityContext;
import org.springframework.dao.DataAccessException;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

public class DocumentMultimodalAiExtractProcessor implements FileParseStageProcessor {

    public static final String PROCESSOR_CODE = "builtin.document-multimodal-ai-extract-v1";
    public static final String PROCESSOR_VERSION = "1";

    private static final String ACTOR_TYPE = "SYSTEM";
    private static final Set<String> CONTROL_PARAMETER_NAMES = Set.of(
            "prompt",
            "systemprompt",
            "userprompt",
            "model",
            "modelprofilecode",
            "provider",
            "endpoint",
            "secret",
            "token",
            "tools",
            "toolchoice",
            "usecasecode"
    );

    private final FileParseMultimodalAiService aiService;
    private final FileParseAiExecutionContextResolver securityContextResolver;
    private final FileParseArtifactPort artifactPort;
    private final ObjectMapper objectMapper;

    public DocumentMultimodalAiExtractProcessor(
            FileParseMultimodalAiService aiService,
            FileParseAiExecutionContextResolver securityContextResolver,
            FileParseArtifactPort artifactPort,
            ObjectMapper objectMapper
    ) {
        this.aiService = Objects.requireNonNull(aiService, "aiService must not be null");
        this.securityContextResolver = Objects.requireNonNull(
                securityContextResolver,
                "securityContextResolver must not be null"
        );
        this.artifactPort = Objects.requireNonNull(artifactPort, "artifactPort must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    public FileParseProcessorDescriptor descriptor() {
        return FileParseProcessorDescriptor.builder(PROCESSOR_CODE, PROCESSOR_VERSION, FileParseStageCode.EXTRACT)
                .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS))
                .inputRoles(Set.of(FileParseArtifactRole.PREPROCESS_PAGE))
                .outputRoles(Set.of(FileParseArtifactRole.AI_RAW, FileParseArtifactRole.EXTRACTED_JSON))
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
        return 5L * 1024L * 1024L;
    }

    @Override
    public FileParseProcessorResult execute(FileParseProcessorContext context) {
        Objects.requireNonNull(context, "context must not be null");
        if (context.stageCode() != stageCode()) {
            throw new IllegalArgumentException("document multimodal AI extract processor received wrong stage");
        }
        RuntimeParameters parameters = runtimeParameters(context.safeParameters());
        boolean formal = artifactPort.supportsFormalAiOutput();
        if (formal != aiService.acceptsFormalOutput(context.storageProof())) {
            throw new FileParseStageExecutionException("FORMAL_AI_OUTPUT_RECONCILIATION_REQUIRED", false);
        }
        FileParseWorkspaceWriter writer = context.requireWorkspaceWriter();
        SecurityContext securityContext = Objects.requireNonNull(
                securityContextResolver.resolve(context),
                "AI security context must not be null"
        );
        Map<Long, FileParseArtifact> artifactsById = context.requireWorkspace().artifacts().stream()
                .collect(Collectors.toUnmodifiableMap(FileParseArtifact::artifactId, Function.identity()));
        List<Long> createdArtifactIds = new ArrayList<>();
        List<Map<String, Object>> groupSummaries = new ArrayList<>();
        List<FileParseCandidateGroupPayloads.GroupCandidate> extractedCandidates = new ArrayList<>();
        for (FileParseGroup group : confirmedGroups(context)) {
            List<FileParseArtifact> orderedArtifacts = orderedArtifacts(context, group, artifactsById);
            String inputKey = idempotencyKey(context, group, orderedArtifacts, parameters);
            var command = new ExecuteFileParseMultimodalAiCommand(
                    securityContext,
                    context.tenantId(),
                    context.sourceAppId(),
                    context.requestId(),
                    group.groupId(),
                    parameters.aiUseCaseCode(),
                    parameters.contextVariables(),
                    orderedArtifacts,
                    parameters.outputSchema(),
                    inputKey,
                    context.storageProof()
            );
            var source = formal ? new FormalFileParseAiSource(context.storageProof(), group.groupId(),
                    context.storageProof().unit() == null ? context.requireWorkspace().request().profileVersionId()
                            : io.saasforge.common.json.LongValueContract.positiveString(context.safeInputs().get("profileVersionId"), "profileVersionId"),
                    orderedArtifacts.stream().map(FormalFileParseAiSource.Page::of).toList(),
                    inputKey.substring(inputKey.lastIndexOf(':') + 1), CanonicalJson.sha256Hex(parameters.outputSchema())) : null;
            FileParseMultimodalAiResult aiResult;
            try {
                aiResult = formal ? aiService.executeFormal(command, source) : aiService.execute(command);
            } catch (DataAccessException unavailable) {
                if (!formal) throw unavailable;
                throw new FileParseStageExecutionException("FORMAL_AI_RESULT_UNAVAILABLE", true);
            }
            FileParseArtifact rawArtifact = writeJsonArtifact(
                    context,
                    writer,
                    group,
                    FileParseArtifactRole.AI_RAW,
                    aiResult.rawResponsePayload(),
                    Map.of(
                            "aiInvocationId", aiResult.invocationId().toString(),
                            "groupId", group.groupId().toString(),
                            "pageCount", orderedArtifacts.size()
                    ),
                    "ai-raw", source, aiResult.invocationId(), parameters.outputSchema()
            );
            JsonNode extracted = aiResult.output().deepCopy();
            FileParseArtifact extractedArtifact = writeJsonArtifact(
                    context,
                    writer,
                    group,
                    FileParseArtifactRole.EXTRACTED_JSON,
                    extracted,
                    Map.of(
                            "aiInvocationId", aiResult.invocationId().toString(),
                            "groupId", group.groupId().toString(),
                            "schemaDigest", CanonicalJson.sha256Hex(parameters.outputSchema())
                    ),
                    "extracted-json", source, aiResult.invocationId(), parameters.outputSchema()
            );
            createdArtifactIds.add(rawArtifact.artifactId());
            createdArtifactIds.add(extractedArtifact.artifactId());
            extractedCandidates.add(new FileParseCandidateGroupPayloads.GroupCandidate(group.groupId(), extracted));
            groupSummaries.add(Map.of(
                    "groupId", group.groupId().toString(),
                    "aiInvocationId", aiResult.invocationId().toString(),
                    "pageCount", orderedArtifacts.size()
            ));
        }
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("aiUseCaseCode", parameters.aiUseCaseCode());
        output.put("processedGroupCount", groupSummaries.size());
        output.put("groups", List.copyOf(groupSummaries));
        output.put(FileParseCandidateGroupPayloads.EXTRACTED,
                FileParseCandidateGroupPayloads.write(extractedCandidates));
        return FileParseProcessorResult.success(Map.copyOf(output))
                .withCreatedArtifactIds(createdArtifactIds);
    }

    private FileParseArtifact writeJsonArtifact(
            FileParseProcessorContext context,
            FileParseWorkspaceWriter writer,
            FileParseGroup group,
            FileParseArtifactRole role,
            JsonNode payload,
            Map<String, Object> safeSummary,
            String artifactCode, FormalFileParseAiSource source, Long invocationId, JsonNode outputSchema
    ) {
        if (source != null) {
            var bytes = FormalFileParseAiOutput.canonicalBytes(role == FileParseArtifactRole.AI_RAW
                    ? FormalFileParseAiOutput.stableRaw(payload) : payload);
            var proof = new FormalFileParseAiOutput(source, invocationId, role, outputSchema, bytes.length, Sha256Digests.bytes(bytes));
            try {
                var stored = artifactPort.storeFormalAiOutput(new StoreFileParseArtifactCommand(context.tenantId(), context.sourceAppId(),
                        context.requestId(), role, "application/json", bytes, proof.idempotencyKey(), proof),
                        file -> writer.addFormalAiOutput(artifactWrite(context, role, file, safeSummary, proof.artifactReference()), proof));
                return writer.requireFormalAiOutput(stored.fileCode(), proof);
            } catch (FileStorageWriteUnknownException unknown) {
                throw new FileParseStageExecutionException("FORMAL_AI_OUTPUT_STORAGE_UNKNOWN", false);
            } catch (FileStorageException | DataAccessException unavailable) {
                throw new FileParseStageExecutionException("FORMAL_AI_OUTPUT_STORAGE_UNAVAILABLE", true);
            }
        }
        byte[] bytes = writeBytes(payload);
        StoredFileParseArtifact stored = artifactPort.storeArtifact(new StoreFileParseArtifactCommand(
                context.tenantId(),
                context.sourceAppId(),
                context.requestId(),
                role,
                "application/json",
                bytes,
                artifactIdempotencyKey(context, group, role, payload)
        ));
        return writer.addArtifact(artifactWrite(context, role, stored, safeSummary,
                "file-parse-stage:multimodal-ai-extract:" + artifactCode));
    }

    private static FileParseArtifactWrite artifactWrite(FileParseProcessorContext context, FileParseArtifactRole role,
            StoredFileParseArtifact stored, Map<String, Object> safeSummary, String reference) {
        return new FileParseArtifactWrite(
                context.tenantId(),
                context.sourceAppId(),
                context.requestId(),
                null,
                context.stageReceiptId(),
                role,
                stored.fileCode(),
                stored.contentType(),
                stored.sizeBytes(),
                stored.checksumSha256(),
                null,
                null,
                null,
                null,
                false,
                true,
                Map.copyOf(safeSummary),
                ACTOR_TYPE,
                null,
                reference
        );
    }

    private List<FileParseGroup> confirmedGroups(FileParseProcessorContext context) {
        List<FileParseGroup> groups = context.requireWorkspace().groups().stream()
                .filter(group -> group.state() == FileParseGroupState.CONFIRMED)
                .sorted(Comparator.comparingInt(FileParseGroup::groupOrder)
                        .thenComparingLong(FileParseGroup::groupId))
                .toList();
        if (groups.isEmpty()) {
            throw new IllegalArgumentException("document multimodal AI extract processor requires confirmed groups");
        }
        return groups;
    }

    private List<FileParseArtifact> orderedArtifacts(
            FileParseProcessorContext context,
            FileParseGroup group,
            Map<Long, FileParseArtifact> artifactsById
    ) {
        List<FileParseArtifact> artifacts = context.requireWorkspace().groupItems().stream()
                .filter(item -> item.groupId().equals(group.groupId()))
                .filter(item -> item.roleInGroup() == FileParseGroupItemRole.PAGE)
                .sorted(Comparator.comparingInt(FileParseGroupItem::itemOrder)
                        .thenComparingLong(FileParseGroupItem::groupItemId))
                .map(item -> artifact(item, artifactsById, context.requireWorkspace()))
                .filter(artifact -> artifact.artifactRole() == FileParseArtifactRole.PREPROCESS_PAGE)
                .toList();
        if (artifacts.isEmpty()) {
            throw new IllegalArgumentException("confirmed group requires preprocessed page artifacts");
        }
        return artifacts;
    }

    private FileParseArtifact artifact(FileParseGroupItem item, Map<Long, FileParseArtifact> artifactsById, io.saasforge.fileparsing.core.stage.FileParseStageWorkspaceView workspace) {
        FileParseArtifact artifact = artifactsById.get(workspace.inputArtifactId(item.artifactId()));
        if (artifact == null) {
            throw new IllegalArgumentException("group item artifact is missing from workspace");
        }
        return artifact;
    }

    private RuntimeParameters runtimeParameters(Map<String, Object> safeParameters) {
        rejectControlParameters(safeParameters);
        String aiUseCaseCode = requiredString(safeParameters.get("aiUseCaseCode"), "aiUseCaseCode");
        Map<String, Object> contextVariables = contextVariables(safeParameters.get("contextVariables"));
        JsonNode outputSchema = outputSchema(safeParameters.get("outputSchema"));
        return new RuntimeParameters(aiUseCaseCode, contextVariables, outputSchema);
    }

    private void rejectControlParameters(Map<String, Object> safeParameters) {
        for (String key : safeParameters.keySet()) {
            String normalized = key.replace("_", "").replace("-", "").toLowerCase(Locale.ROOT);
            if (CONTROL_PARAMETER_NAMES.contains(normalized)) {
                throw new IllegalArgumentException("file parse multimodal AI safeParameters." + key + " is not allowed");
            }
        }
    }

    private Map<String, Object> contextVariables(Object value) {
        if (value == null) {
            return Map.of();
        }
        if (!(value instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("contextVariables must be a JSON object");
        }
        Map<String, Object> variables = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!(entry.getKey() instanceof String key) || key.isBlank()) {
                throw new IllegalArgumentException("contextVariables keys must not be blank");
            }
            Object variableValue = entry.getValue();
            requireJsonSafe(variableValue, "contextVariables." + key);
            variables.put(key, variableValue);
        }
        return Map.copyOf(variables);
    }

    private void requireJsonSafe(Object value, String path) {
        if (value == null || value instanceof String || value instanceof Number || value instanceof Boolean) {
            return;
        }
        if (value instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key) || key.isBlank()) {
                    throw new IllegalArgumentException(path + " keys must not be blank");
                }
                requireJsonSafe(entry.getValue(), path + "." + key);
            }
            return;
        }
        if (value instanceof Iterable<?> iterable) {
            int index = 0;
            for (Object item : iterable) {
                requireJsonSafe(item, path + "[" + index + "]");
                index++;
            }
            return;
        }
        throw new IllegalArgumentException(path + " must be JSON-safe");
    }

    private JsonNode outputSchema(Object value) {
        if (value == null) {
            throw new IllegalArgumentException("outputSchema must not be null");
        }
        JsonNode schema = objectMapper.valueToTree(value);
        if (!schema.isObject()) {
            throw new IllegalArgumentException("outputSchema must be a JSON object");
        }
        return schema;
    }

    private String requiredString(Object value, String fieldName) {
        if (value == null || value.toString().isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.toString().trim();
    }

    private String idempotencyKey(
            FileParseProcessorContext context,
            FileParseGroup group,
            List<FileParseArtifact> orderedArtifacts,
            RuntimeParameters parameters
    ) {
        JsonNode digestInput = objectMapper.valueToTree(Map.of(
                "tenantId", context.tenantId().toString(),
                "sourceAppId", context.sourceAppId().toString(),
                "requestId", context.requestId().toString(),
                "groupId", group.groupId().toString(),
                "aiUseCaseCode", parameters.aiUseCaseCode(),
                "contextVariables", parameters.contextVariables(),
                "outputSchemaDigest", CanonicalJson.sha256Hex(parameters.outputSchema()),
                "artifactDigests", orderedArtifacts.stream()
                        .map(artifact -> artifact.artifactId() + ":" + artifact.checksumSha256())
                        .toList()
        ));
        return "file-parse-multimodal-ai:"
                + context.tenantId()
                + ":"
                + context.sourceAppId()
                + ":"
                + context.requestId()
                + ":"
                + group.groupId()
                + ":"
                + parameters.aiUseCaseCode()
                + ":"
                + CanonicalJson.sha256Hex(digestInput);
    }

    private String artifactIdempotencyKey(
            FileParseProcessorContext context,
            FileParseGroup group,
            FileParseArtifactRole role,
            JsonNode payload
    ) {
        return "file-parse-artifact:"
                + context.tenantId()
                + ":"
                + context.sourceAppId()
                + ":"
                + context.requestId()
                + ":"
                + group.groupId()
                + ":"
                + role.name()
                + ":"
                + CanonicalJson.sha256Hex(payload);
    }

    private byte[] writeBytes(JsonNode payload) {
        try {
            return objectMapper.writeValueAsBytes(payload);
        } catch (JacksonException ex) {
            throw new IllegalStateException("file parse AI artifact cannot be serialized", ex);
        }
    }

    private static JsonNode safeParameterSchema() {
        ObjectNode schema = JsonNodeFactory.instance.objectNode();
        schema.put("type", "object");
        schema.put("additionalProperties", false);
        ObjectNode propertiesNode = schema.putObject("properties");
        propertiesNode.putObject("aiUseCaseCode").put("type", "string");
        propertiesNode.putObject("contextVariables")
                .put("type", "object")
                .put("additionalProperties", true);
        propertiesNode.putObject("outputSchema")
                .put("type", "object")
                .put("additionalProperties", true);
        schema.putArray("required").add("aiUseCaseCode").add("outputSchema");
        return schema;
    }

    private record RuntimeParameters(
            String aiUseCaseCode,
            Map<String, Object> contextVariables,
            JsonNode outputSchema
    ) {

        private RuntimeParameters {
            outputSchema = outputSchema.deepCopy();
        }

        @Override
        public JsonNode outputSchema() {
            return outputSchema.deepCopy();
        }
    }
}

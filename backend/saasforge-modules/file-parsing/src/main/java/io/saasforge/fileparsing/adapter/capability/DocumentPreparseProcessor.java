package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseAiExecutionContextResolver;
import io.saasforge.fileparsing.port.FileParseMultimodalAiService;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import io.saasforge.fileparsing.port.ExecuteFileParseMultimodalAiCommand;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItem;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.JsonNode;
import tools.jackson.core.type.TypeReference;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class DocumentPreparseProcessor implements FileParseStageProcessor {
    public static final String PROCESSOR_CODE = "document.preparse";
    public static final String PROCESSOR_VERSION = "1";

    private final FileParseMultimodalAiService ai;
    private final FileParseAiExecutionContextResolver contexts;
    private final ObjectMapper mapper;
    public DocumentPreparseProcessor(FileParseMultimodalAiService ai,
            FileParseAiExecutionContextResolver contexts, ObjectMapper mapper) {
        this.ai = Objects.requireNonNull(ai); this.contexts = Objects.requireNonNull(contexts); this.mapper = Objects.requireNonNull(mapper);
    }
    @Override public FileParseProcessorDescriptor descriptor() {
        return FileParseProcessorDescriptor.builder(PROCESSOR_CODE, PROCESSOR_VERSION, FileParseStageCode.PREPARSE)
                .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS))
                .inputRoles(Set.of(FileParseArtifactRole.PREPROCESS_PAGE)).build();
    }
    @Override public long maximumInputBytes() { return 10 * 1024 * 1024; }
    @Override public long maximumOutputBytes() { return 1024 * 1024; }
    @Override public FileParseProcessorResult execute(FileParseProcessorContext context) {
        if (context.stageCode() != FileParseStageCode.PREPARSE) throw new IllegalArgumentException("preparse stage mismatch");
        var workspace = context.requireWorkspace();
        JsonNode parameters = mapper.valueToTree(context.safeParameters());
        int maximumPages = parameters.path("maxProbePages").asInt(1);
        String useCase = parameters.path("aiUseCaseCode").asText();
        JsonNode schema = parameters.path("outputSchema");
        if (maximumPages < 1 || maximumPages > 10 || useCase.isBlank() || !schema.isObject()) {
            throw new IllegalArgumentException("preparse requires aiUseCaseCode, outputSchema and maxProbePages between 1 and 10");
        }
        var security = contexts.resolve(context);
        Map<String, Object> variables = new LinkedHashMap<>();
        if (parameters.path("contextVariables").isObject()) {
            variables.putAll(mapper.convertValue(parameters.path("contextVariables"), new TypeReference<Map<String, Object>>() { }));
        }
        if (context.safeInputs().containsKey("parseContext")) variables.put("parseContext", context.safeInputs().get("parseContext"));
        Map<String, Object> probes = new LinkedHashMap<>();
        Map<String, String> invocations = new LinkedHashMap<>();
        for (var group : workspace.groups()) {
            if (group.state() != FileParseGroupState.CONFIRMED) throw new IllegalArgumentException("preparse requires confirmed document groups");
            List<FileParseArtifact> pages = workspace.groupItems().stream().filter(item -> group.groupId().equals(item.groupId()))
                    .sorted(Comparator.comparingInt(FileParseGroupItem::itemOrder)).limit(maximumPages)
                    .map(item -> workspace.artifacts().stream().filter(artifact -> item.artifactId().equals(artifact.artifactId())
                            && artifact.artifactRole() == FileParseArtifactRole.PREPROCESS_PAGE).findFirst()
                            .orElseThrow(() -> new IllegalArgumentException("preparse page artifact is unavailable")))
                    .toList();
            JsonNode fingerprint = mapper.valueToTree(Map.of("schema", schema, "useCase", useCase, "variables", variables,
                    "pages", pages.stream().map(page -> page.artifactId() + ":" + page.checksumSha256()).toList()));
            String key = "file-probe:" + context.sourceAppId() + ":" + context.requestId() + ":" + group.groupId()
                    + ":" + CanonicalJson.sha256Hex(fingerprint);
            var result = ai.execute(new ExecuteFileParseMultimodalAiCommand(security, context.tenantId(), context.sourceAppId(),
                    context.requestId(), group.groupId(), useCase, variables, pages, schema, key, context.storageProof()));
            if (!result.output().isObject()) throw new IllegalStateException("preparse result must be an object");
            probes.put(group.groupId().toString(), result.output());
            invocations.put(group.groupId().toString(), result.invocationId().toString());
        }
        if (probes.isEmpty()) throw new IllegalArgumentException("preparse requires document groups");
        Map<String, Object> output = new LinkedHashMap<>(context.safeInputs());
        output.put("documentProbes", Map.copyOf(probes));
        output.put("preparseInvocationIds", Map.copyOf(invocations));
        return FileParseProcessorResult.success(output);
    }
}

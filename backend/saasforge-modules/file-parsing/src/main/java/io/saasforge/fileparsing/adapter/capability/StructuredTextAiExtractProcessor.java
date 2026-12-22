package io.saasforge.fileparsing.adapter.capability;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.application.AiExecutionResult;
import io.saasforge.ai.application.ExecuteAiUseCaseCommand;
import io.saasforge.ai.application.SynchronousStructuredAiService;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.FileParseAiExecutionContextResolver;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import io.saasforge.fileparsing.port.FileParseWorkloadGuard;
import io.saasforge.security.SecurityContext;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public class StructuredTextAiExtractProcessor implements FileParseStageProcessor {

    private static final Set<String> CONTROL_FIELDS = Set.of(
            "prompt",
            "systemPrompt",
            "userPrompt",
            "model",
            "tools",
            "toolChoice",
            "useCaseCode",
            "aiUseCaseCode"
    );
    private static final Set<String> TRANSIENT_ACCESS_FIELDS = Set.of(
            "inputFileUrl",
            "inputUrlExpiresAt",
            "preprocessedFileUrl",
            "preprocessedUrlExpiresAt",
            "fileUrl"
    );
    private static final Set<String> RAW_TEXT_FIELDS = Set.of(
            "extractedText",
            "ocrText",
            "plainText"
    );

    private final SynchronousStructuredAiService aiService;
    private final FileParseAiExecutionContextResolver securityContextResolver;
    private final ObjectMapper objectMapper;
    private final String useCaseCode;
    private final int maximumTextChars;
    private final FileParseWorkloadGuard workloadGuard;
    private final FileParseResourceCalls resourceCalls;

    @Override
    public io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor descriptor() {
        return io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor.builder(
                        "structured-text.ai-extract", "1", FileParseStageCode.EXTRACT)
                .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS))
                .inputRoles(Set.of(io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.NATIVE_TEXT,
                        io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.OCR_RAW))
                .outputRoles(Set.of(io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.AI_RAW,
                        io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.EXTRACTED_JSON))
                .build();
    }

    public StructuredTextAiExtractProcessor(
            SynchronousStructuredAiService aiService,
            FileParseAiExecutionContextResolver securityContextResolver,
            ObjectMapper objectMapper,
            String useCaseCode,
            int maximumTextChars
    ) {
        this(aiService, securityContextResolver, objectMapper, useCaseCode, maximumTextChars,
                FileParseWorkloadGuard.unlimited());
    }

    public StructuredTextAiExtractProcessor(
            SynchronousStructuredAiService aiService,
            FileParseAiExecutionContextResolver securityContextResolver,
            ObjectMapper objectMapper,
            String useCaseCode,
            int maximumTextChars,
            FileParseWorkloadGuard workloadGuard
    ) {
        this(aiService, securityContextResolver, objectMapper, useCaseCode, maximumTextChars, workloadGuard, null);
    }

    public StructuredTextAiExtractProcessor(
            SynchronousStructuredAiService aiService,
            FileParseAiExecutionContextResolver securityContextResolver,
            ObjectMapper objectMapper,
            String useCaseCode,
            int maximumTextChars,
            FileParseWorkloadGuard workloadGuard,
            FileParseResourceCalls resourceCalls
    ) {
        this.aiService = Objects.requireNonNull(aiService, "aiService must not be null");
        this.securityContextResolver = Objects.requireNonNull(
                securityContextResolver,
                "securityContextResolver must not be null"
        );
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.useCaseCode = requireText(useCaseCode, "useCaseCode");
        if (maximumTextChars < 1) {
            throw new IllegalArgumentException("maximumTextChars must be positive");
        }
        this.maximumTextChars = maximumTextChars;
        this.workloadGuard = Objects.requireNonNull(workloadGuard, "workloadGuard must not be null");
        this.resourceCalls = resourceCalls;
    }

    @Override
    public String processorCode() {
        return "structured-text.ai-extract";
    }

    @Override
    public String processorVersion() {
        return "1";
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
        return 1024L * 1024L;
    }

    @Override
    public long maximumOutputBytes() {
        return 1024L * 1024L;
    }

    @Override
    public FileParseProcessorResult execute(FileParseProcessorContext context) {
        if (context.stageCode() != stageCode()) {
            throw new IllegalArgumentException("structured text AI extract processor received wrong stage");
        }
        String extractedText = extractedText(context.safeInputs());
        if (extractedText.length() > maximumTextChars) {
            throw new IllegalArgumentException("extracted text exceeds configured boundary");
        }
        SecurityContext securityContext = Objects.requireNonNull(
                securityContextResolver.resolve(context),
                "AI security context must not be null"
        );
        var command = new ExecuteAiUseCaseCommand(securityContext, useCaseCode,
                Map.of("documentText", objectMapper.getNodeFactory().textNode(extractedText)), "FILE_PARSE_REQUEST",
                context.requestId().toString(), idempotencyKey(context, extractedText));
        AiExecutionResult aiResult = workloadGuard.withAiPermit(context.tenantId(), () -> resourceCalls == null
                ? aiService.execute(command)
                : aiService.executeOwned(command, (resolved, timeout, call) -> resourceCalls.executeOwned(
                        context.tenantId(), context.sourceAppId(), context.requestId(), command.idempotencyKey(),
                        "ai", resolved.provider().providerCode(), resolved.profile().code(), resolved.profile().code(),
                        resolved.profile().modelName(), timeout, call::apply, ignored -> true)));
        Map<String, Object> output = sanitizedInputs(context.safeInputs());
        output.put("extractedCandidate", aiResult.output().deepCopy());
        output.put("aiInvocationId", aiResult.invocationId().toString());
        output.put("aiUseCaseCode", useCaseCode);
        output.put("aiIdempotent", aiResult.idempotent());
        return FileParseProcessorResult.success(Map.copyOf(output));
    }

    private Map<String, Object> sanitizedInputs(Map<String, Object> inputs) {
        Map<String, Object> output = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : inputs.entrySet()) {
            if (CONTROL_FIELDS.contains(entry.getKey())
                    || TRANSIENT_ACCESS_FIELDS.contains(entry.getKey())
                    || RAW_TEXT_FIELDS.contains(entry.getKey())) {
                continue;
            }
            output.put(entry.getKey(), entry.getValue());
        }
        return output;
    }

    private String extractedText(Map<String, Object> inputs) {
        for (String field : RAW_TEXT_FIELDS) {
            Object value = inputs.get(field);
            if (value != null && !value.toString().isBlank()) {
                return value.toString();
            }
        }
        Object candidate = inputs.get("extractedCandidate");
        if (candidate != null) {
            JsonNode node = candidate instanceof JsonNode jsonNode
                    ? jsonNode
                    : objectMapper.valueToTree(candidate);
            JsonNode textBlocks = node.path("textBlocks");
            if (textBlocks.isArray() && !textBlocks.isEmpty()) {
                StringBuilder builder = new StringBuilder();
                textBlocks.forEach(item -> {
                    if (!item.asText("").isBlank()) {
                        if (!builder.isEmpty()) {
                            builder.append('\n');
                        }
                        builder.append(item.asText());
                    }
                });
                if (!builder.isEmpty()) {
                    return builder.toString();
                }
            }
        }
        throw new IllegalArgumentException("structured text AI extract processor requires extracted text");
    }

    private String idempotencyKey(FileParseProcessorContext context, String extractedText) {
        String digest = CanonicalJson.sha256Hex(objectMapper.valueToTree(Map.of(
                "tenantId", context.tenantId().toString(),
                "sourceAppId", context.sourceAppId().toString(),
                "requestId", context.requestId().toString(),
                "useCaseCode", useCaseCode,
                "documentText", extractedText
        )));
        return "file-parse-ai:"
                + context.tenantId()
                + ":"
                + context.sourceAppId()
                + ":"
                + context.requestId()
                + ":"
                + useCaseCode
                + ":"
                + digest;
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim().toLowerCase(Locale.ROOT);
    }
}

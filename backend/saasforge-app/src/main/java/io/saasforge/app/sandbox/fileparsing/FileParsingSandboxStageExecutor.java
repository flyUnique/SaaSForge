package io.saasforge.app.sandbox.fileparsing;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import io.saasforge.fileparsing.core.stage.FileParseIssueWrite;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageOutcome;
import io.saasforge.fileparsing.core.workspace.FileParseIssue;
import io.saasforge.fileparsing.core.workspace.FileParseIssueSeverity;
import io.saasforge.fileparsing.port.SandboxStageExecutorPort;
import io.saasforge.sandbox.application.execution.ExecuteSandboxProcessCommand;
import io.saasforge.sandbox.application.execution.SandboxExecutionAuthority;
import io.saasforge.sandbox.application.execution.SandboxExecutionFacade;
import io.saasforge.sandbox.application.execution.SandboxExecutionResult;
import io.saasforge.sandbox.application.execution.SandboxInlineInputArtifact;
import io.saasforge.sandbox.application.execution.SandboxProcessSpec;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxContentDigests;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessLimits;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

public final class FileParsingSandboxStageExecutor implements SandboxStageExecutorPort {

    static final String ACTOR_CODE = "FILE_PARSE_STAGE";
    private static final String REQUEST_SCHEMA_VERSION = "v1";
    private static final String RESULT_SCHEMA_VERSION = "v1";
    private static final String FALLBACK_STAGE_ISSUE_CODE = "SANDBOX_STAGE_ISSUE";
    private static final int MAX_ISSUE_CODE_LENGTH = 64;
    private static final Pattern SAFE_ISSUE_CODE_PATTERN = Pattern.compile("[A-Z][A-Z0-9_]{1,63}");
    private static final Set<String> TRUSTED_ISSUE_CODES = Set.of(
            "SANDBOX_STAGE_ISSUE",
            "SANDBOX_PROCESS_FAILED",
            "SANDBOX_EXECUTION_TIMEOUT",
            "SANDBOX_PROCESS_WAIT_UNKNOWN",
            "SANDBOX_EXECUTION_FAILED"
    );
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final SandboxExecutionFacade sandboxExecutionFacade;
    private final ObjectMapper objectMapper;
    private final FileParsingSandboxConfiguration.FileParsingSandboxProperties properties;

    public FileParsingSandboxStageExecutor(
            SandboxExecutionFacade sandboxExecutionFacade,
            ObjectMapper objectMapper,
            FileParsingSandboxConfiguration.FileParsingSandboxProperties properties
    ) {
        this.sandboxExecutionFacade = Objects.requireNonNull(
                sandboxExecutionFacade,
                "sandboxExecutionFacade must not be null"
        );
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null")
                .rebuild()
                .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true).build();
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.properties.validate();
    }

    @Override
    public FileParseProcessorResult execute(FileParseProcessorContext context) {
        Objects.requireNonNull(context, "context must not be null");
        byte[] requestBytes = serializeRequest(context);
        String requestDigest = SandboxContentDigests.sha256(requestBytes);
        SandboxExecutionResult executionResult = sandboxExecutionFacade.executeAndWait(command(
                context,
                requestBytes,
                requestDigest
        ));
        return mapResult(context, executionResult);
    }

    private ExecuteSandboxProcessCommand command(
            FileParseProcessorContext context,
            byte[] requestBytes,
            String requestDigest
    ) {
        SandboxWorkspacePath requestPath = new SandboxWorkspacePath(properties.getRequestPath());
        SandboxWorkspacePath resultPath = new SandboxWorkspacePath(properties.getResultPath());
        String executionReference = context.requestId() + ":" + context.stageCode().name();
        return new ExecuteSandboxProcessCommand(
                new SandboxExecutionAuthority.System(
                        new SandboxRuntimeScope(context.tenantId(), context.sourceAppId()),
                        ACTOR_CODE,
                        null,
                        executionReference
                ),
                ACTOR_CODE,
                executionReference,
                properties.templateCodeFor(context.sourceAppId()),
                properties.templateVersionFor(context.sourceAppId()),
                properties.profileCodeFor(context.sourceAppId()),
                properties.profileVersionFor(context.sourceAppId()),
                properties.providerRouteCodeFor(context.sourceAppId()),
                properties.providerRouteVersionFor(context.sourceAppId()),
                processSpec(),
                List.of(new SandboxInlineInputArtifact(
                        requestPath,
                        requestBytes,
                        requestDigest,
                        safeFilename(requestPath.value()),
                        "application/json",
                        "FILE_PARSE_STAGE_REQUEST"
                )),
                Set.of(resultPath.value()),
                properties.getWaitTimeout(),
                idempotencyKey(context, requestDigest)
        );
    }

    private SandboxProcessSpec processSpec() {
        return new SandboxProcessSpec(
                properties.getExecutable(),
                properties.getArgs(),
                new SandboxWorkspacePath(properties.getCwd()),
                Map.of(),
                new SandboxProcessLimits(
                        properties.getCpuCount(),
                        properties.getMemoryBytes(),
                        properties.getOutputBytes(),
                        properties.getWallClockTimeout()
                )
        );
    }

    private byte[] serializeRequest(FileParseProcessorContext context) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("schemaVersion", REQUEST_SCHEMA_VERSION);
        payload.put("tenantId", context.tenantId().toString());
        payload.put("sourceAppId", context.sourceAppId().toString());
        payload.put("requestId", context.requestId().toString());
        payload.put("stageCode", context.stageCode().name());
        payload.put("safeInputs", new TreeMap<>(context.safeInputs()));
        payload.put("safeParameters", new TreeMap<>(context.safeParameters()));
        try {
            return objectMapper.writeValueAsBytes(payload);
        } catch (JacksonException exception) {
            throw new IllegalStateException("sandbox file parse request serialization failed", exception);
        }
    }

    private FileParseProcessorResult mapResult(
            FileParseProcessorContext context,
            SandboxExecutionResult executionResult
    ) {
        if (executionResult.status() == SandboxExecutionResult.Status.FAILED) {
            return failedResult(context, "SANDBOX_PROCESS_FAILED");
        }
        if (executionResult.status() == SandboxExecutionResult.Status.TIMED_OUT
                || executionResult.status() == SandboxExecutionResult.Status.UNKNOWN) {
            String code = executionResult.error() == null
                    ? "SANDBOX_EXECUTION_TIMEOUT"
                    : executionResult.error().code();
            return new FileParseProcessorResult(
                    FileParseStageOutcome.TIMEOUT,
                    Map.of(),
                    List.of(writeIssue(
                            context,
                            code,
                            FileParseIssueSeverity.BLOCKING,
                            null
                    ))
            );
        }
        if (executionResult.status() != SandboxExecutionResult.Status.SUCCEEDED) {
            return failedResult(context, "SANDBOX_EXECUTION_FAILED");
        }
        String resultText = inlineResultText(executionResult);
        if (resultText.getBytes(StandardCharsets.UTF_8).length > properties.getMaxResultBytes()) {
            throw new IllegalStateException("sandbox file parse result is too large");
        }
        return parseResultEnvelope(context, resultText);
    }

    private String inlineResultText(SandboxExecutionResult executionResult) {
        Object outputs = executionResult.safeOutput().get("outputs");
        if (!(outputs instanceof Map<?, ?> outputMap)) {
            throw invalidResult("missing output map");
        }
        Object result = outputMap.get(properties.getResultPath());
        if (!(result instanceof String resultText) || resultText.isBlank()) {
            throw invalidResult("missing result output");
        }
        return resultText;
    }

    private FileParseProcessorResult parseResultEnvelope(FileParseProcessorContext context, String resultText) {
        JsonNode root;
        try {
            root = objectMapper.readTree(resultText);
        } catch (JacksonException exception) {
            throw invalidResult("malformed json", exception);
        }
        requireObject(root, "root");
        requireOnlyFields(root, Set.of("schemaVersion", "outcome", "safePayload", "issues"), "root");
        if (!RESULT_SCHEMA_VERSION.equals(text(root.get("schemaVersion"), "schemaVersion"))) {
            throw invalidResult("unsupported schema version");
        }
        FileParseStageOutcome outcome;
        try {
            outcome = FileParseStageOutcome.valueOf(text(root.get("outcome"), "outcome"));
        } catch (IllegalArgumentException exception) {
            throw invalidResult("unsupported outcome", exception);
        }
        JsonNode safePayloadNode = root.get("safePayload");
        requireObject(safePayloadNode, "safePayload");
        Map<String, Object> safePayload = objectMapper.convertValue(safePayloadNode, MAP_TYPE);
        JsonNode issuesNode = root.get("issues");
        if (issuesNode == null || !issuesNode.isArray()) {
            throw invalidResult("issues must be an array");
        }
        List<FileParseIssue> issues = new java.util.ArrayList<>();
        for (JsonNode issueNode : issuesNode) {
            issues.add(issue(context, issueNode));
        }
        return new FileParseProcessorResult(outcome, safePayload, issues);
    }

    private FileParseIssue issue(FileParseProcessorContext context, JsonNode issueNode) {
        requireObject(issueNode, "issue");
        requireOnlyFields(issueNode, Set.of("code", "severity", "path", "message"), "issue");
        text(issueNode.get("code"), "issue.code");
        optionalText(issueNode.get("message"), "issue.message");
        optionalText(issueNode.get("path"), "issue.path");
        return writeIssue(
                context,
                FALLBACK_STAGE_ISSUE_CODE,
                issueSeverity(text(issueNode.get("severity"), "issue.severity")),
                null
        );
    }

    private FileParseProcessorResult failedResult(FileParseProcessorContext context, String code) {
        return new FileParseProcessorResult(
                FileParseStageOutcome.FAILED,
                Map.of(),
                List.of(writeIssue(context, code, FileParseIssueSeverity.BLOCKING, null))
        );
    }

    private static FileParseIssueSeverity issueSeverity(String value) {
        return switch (value.trim().toUpperCase(Locale.ROOT)) {
            case "INFO" -> FileParseIssueSeverity.INFO;
            case "WARNING", "WARN" -> FileParseIssueSeverity.WARNING;
            case "ERROR", "BLOCKING" -> FileParseIssueSeverity.BLOCKING;
            default -> throw invalidResult("unsupported issue severity");
        };
    }

    private static FileParseIssue writeIssue(
            FileParseProcessorContext context,
            String code,
            FileParseIssueSeverity severity,
            String privateDetailRef
    ) {
        FileParseIssueSeverity normalizedSeverity = Objects.requireNonNull(severity, "severity must not be null");
        String issueCode = safeIssueCode(code);
        return context.requireWorkspaceWriter().addIssue(new FileParseIssueWrite(
                context.tenantId(),
                context.sourceAppId(),
                context.requestId(),
                context.stageReceiptId(),
                null,
                null,
                null,
                issueCode,
                normalizedSeverity,
                false,
                safeIssueMessage(issueCode, normalizedSeverity),
                privateDetailRef,
                "SYSTEM",
                null,
                "sandbox/file-parse-stage:" + context.requestId() + ":" + context.stageCode().name()
        ));
    }

    private static String safeIssueCode(String code) {
        if (code == null) {
            return FALLBACK_STAGE_ISSUE_CODE;
        }
        String value = code.trim().toUpperCase(Locale.ROOT);
        if (value.length() <= MAX_ISSUE_CODE_LENGTH
                && SAFE_ISSUE_CODE_PATTERN.matcher(value).matches()
                && TRUSTED_ISSUE_CODES.contains(value)) {
            return value;
        }
        return FALLBACK_STAGE_ISSUE_CODE;
    }

    private static String safeIssueMessage(
            String issueCode,
            FileParseIssueSeverity severity
    ) {
        if ("SANDBOX_PROCESS_FAILED".equals(issueCode)) {
            return "Sandbox file parse process failed";
        }
        if ("SANDBOX_EXECUTION_TIMEOUT".equals(issueCode)
                || "SANDBOX_PROCESS_WAIT_UNKNOWN".equals(issueCode)) {
            return "Sandbox file parse execution timed out or is unknown";
        }
        if ("SANDBOX_EXECUTION_FAILED".equals(issueCode)) {
            return "Sandbox file parse execution failed";
        }
        return switch (severity) {
            case INFO -> "Sandbox file parse stage reported an informational issue: " + issueCode;
            case WARNING -> "Sandbox file parse stage reported a warning: " + issueCode;
            case BLOCKING -> "Sandbox file parse stage reported a blocking issue: " + issueCode;
        };
    }

    private static void requireObject(JsonNode node, String name) {
        if (node == null || !node.isObject()) {
            throw invalidResult(name + " must be an object");
        }
    }

    private static void requireOnlyFields(JsonNode node, Set<String> allowedFields, String name) {
        Set<String> unexpectedFields = new HashSet<>();
        node.propertyNames().iterator().forEachRemaining(field -> {
            if (!allowedFields.contains(field)) {
                unexpectedFields.add(field);
            }
        });
        if (!unexpectedFields.isEmpty()) {
            throw invalidResult(name + " contains unexpected fields: " + unexpectedFields);
        }
    }

    private static String text(JsonNode node, String name) {
        if (node == null || !node.isTextual() || node.textValue().isBlank()) {
            throw invalidResult(name + " must be text");
        }
        return node.textValue();
    }

    private static String optionalText(JsonNode node, String name) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isTextual()) {
            throw invalidResult(name + " must be text");
        }
        return node.textValue();
    }

    private static IllegalStateException invalidResult(String reason) {
        return new IllegalStateException("sandbox file parse result is invalid: " + reason);
    }

    private static IllegalStateException invalidResult(String reason, Exception cause) {
        return new IllegalStateException("sandbox file parse result is invalid: " + reason, cause);
    }

    private static String idempotencyKey(FileParseProcessorContext context, String requestDigest) {
        return SandboxContentDigests.sha256(("file-parse-sandbox\n"
                + context.tenantId() + "\n"
                + context.sourceAppId() + "\n"
                + context.requestId() + "\n"
                + context.stageCode().name() + "\n"
                + requestDigest).getBytes(StandardCharsets.UTF_8));
    }

    private static String safeFilename(String path) {
        int separator = path.lastIndexOf('/');
        String filename = separator < 0 ? path : path.substring(separator + 1);
        return filename.isBlank() ? "request.json" : filename;
    }
}

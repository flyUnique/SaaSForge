package io.saasforge.app.workflow.sandbox;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.app.sandbox.execution.SandboxProcessExecutionConfig;
import io.saasforge.app.sandbox.execution.SandboxProcessExecutionConfigParser;
import io.saasforge.app.workflow.execution.WorkflowNodeArgumentResolver;
import io.saasforge.sandbox.application.execution.ExecuteSandboxProcessCommand;
import io.saasforge.sandbox.application.execution.SandboxExecutionAuthority;
import io.saasforge.sandbox.application.execution.SandboxExecutionFacade;
import io.saasforge.sandbox.application.execution.SandboxExecutionResult;
import io.saasforge.sandbox.application.execution.SandboxInlineInputArtifact;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxArtifactReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.runtime.WorkflowNodeExecutionContext;
import io.saasforge.workflow.core.runtime.WorkflowNodeExecutionResult;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import io.saasforge.workflow.port.graph.WorkflowNodeExecutor;
import io.saasforge.workflow.port.graph.WorkflowNodeExecutorResolver;

import java.time.Clock;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class WorkflowSandboxNodeExecutorResolver implements WorkflowNodeExecutorResolver {

    public static final String OWNER_TYPE = "WORKFLOW_NODE";
    public static final String REQUEST_SCHEMA_VERSION = "saasforge-workflow-sandbox-request-v1";
    public static final String RESULT_SCHEMA_VERSION = "saasforge-workflow-sandbox-result-v1";
    public static final String CONFIG_INVALID = "WORKFLOW_SANDBOX_CONFIG_INVALID";
    public static final String INPUT_TOO_LARGE = "WORKFLOW_SANDBOX_INPUT_TOO_LARGE";
    public static final String EXECUTION_FAILED = "WORKFLOW_SANDBOX_EXECUTION_FAILED";

    private static final int IDEMPOTENCY_DIGEST_CHARS = 16;
    private static final String DEFAULT_REQUEST_CLASSIFICATION = "WORKFLOW_SANDBOX_REQUEST";
    private static final String DEFAULT_SUCCESS_PORT = "ok";

    private final SandboxExecutionFacade sandboxExecutionFacade;
    private final WorkflowInstanceRepository workflowInstances;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public WorkflowSandboxNodeExecutorResolver(
            SandboxExecutionFacade sandboxExecutionFacade,
            WorkflowInstanceRepository workflowInstances,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.sandboxExecutionFacade = Objects.requireNonNull(
                sandboxExecutionFacade,
                "sandboxExecutionFacade must not be null"
        );
        this.workflowInstances = Objects.requireNonNull(workflowInstances, "workflowInstances must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public Optional<WorkflowNodeExecutor> resolve(WorkflowNodeTemplate node) {
        Objects.requireNonNull(node, "node must not be null");
        if (node.nodeType() != WorkflowNodeType.SANDBOX) {
            return Optional.empty();
        }
        return Optional.of(this::executeSandboxNode);
    }

    private WorkflowNodeExecutionResult executeSandboxNode(WorkflowNodeExecutionContext context) {
        Objects.requireNonNull(context, "context must not be null");
        SandboxProcessExecutionConfig sandboxConfig;
        SandboxNodeConfig nodeConfig;
        JsonNode requestEnvelope;
        try {
            sandboxConfig = parseConfig(context.nodeConfig(), objectMapper);
            nodeConfig = SandboxNodeConfig.from(context.nodeConfig());
            requestEnvelope = requestEnvelope(context, workflowInstance(context), nodeConfig);
        } catch (IllegalArgumentException exception) {
            return terminalFailure(CONFIG_INVALID, CONFIG_INVALID);
        }
        byte[] requestBytes = AgentCanonicalJson.canonicalBytes(requestEnvelope);
        if (requestBytes.length == 0 || requestBytes.length > SandboxProviderRequests.MAX_CHUNK_BYTES) {
            return terminalFailure(INPUT_TOO_LARGE, INPUT_TOO_LARGE);
        }
        String requestDigest = "sha256:" + AgentCanonicalJson.sha256Hex(requestEnvelope);
        WorkflowInstance instance = workflowInstance(context);
        SandboxExecutionResult result;
        try {
            result = Objects.requireNonNull(
                    sandboxExecutionFacade.executeAndWait(new ExecuteSandboxProcessCommand(
                            new SandboxExecutionAuthority.System(
                                    new SandboxRuntimeScope(context.tenantId(), instance.sourceAppId()),
                                    "WORKFLOW",
                                    null,
                                    executionReference(context)
                            ),
                            OWNER_TYPE,
                            ownerRef(context),
                            sandboxConfig.templateCode(),
                            sandboxConfig.templateVersion(),
                            sandboxConfig.profileCode(),
                            sandboxConfig.profileVersion(),
                            sandboxConfig.providerRouteCode(),
                            sandboxConfig.providerRouteVersion(),
                            sandboxConfig.processSpec(),
                            List.of(new SandboxInlineInputArtifact(
                                    sandboxConfig.requestWorkspacePath(),
                                    requestBytes,
                                    requestDigest,
                                    SandboxProcessExecutionConfigParser.safeFilename(sandboxConfig.requestPath()),
                                    sandboxConfig.requestContentType(),
                                    sandboxConfig.requestClassification()
                            )),
                            sandboxConfig.outputPathSet(),
                            sandboxConfig.waitTimeout(),
                            sandboxIdempotencyKey(context.nodeRunId(), requestDigest),
                            sandboxConfig.resourceScopes()
                    )),
                    "sandbox execution result must not be null"
            );
        } catch (RuntimeException exception) {
            return terminalFailure(EXECUTION_FAILED, EXECUTION_FAILED);
        }
        return mapResult(result, nodeConfig);
    }

    public static SandboxProcessExecutionConfig parseConfig(Map<String, Object> nodeConfig, ObjectMapper mapper) {
        SandboxNodeConfig.from(nodeConfig);
        for (String alias : List.of("sandbox_config", "template", "profile", "providerRoute", "process", "request", "outputPaths", "waitTimeoutMillis")) {
            if (nodeConfig.containsKey(alias)) { throw new IllegalArgumentException("GRAPH sandbox configuration requires config.sandbox"); }
        }
        JsonNode sandbox = mapper.valueToTree(nodeConfig.get("sandbox"));
        if (sandbox == null || !sandbox.isObject()) { throw new IllegalArgumentException("sandbox config must be an object"); }
        return SandboxProcessExecutionConfigParser.parseScoped(sandbox, DEFAULT_REQUEST_CLASSIFICATION);
    }

    private WorkflowInstance workflowInstance(WorkflowNodeExecutionContext context) {
        WorkflowInstance instance = workflowInstances.findById(context.tenantId(), context.workflowInstanceId())
                .orElseThrow(() -> new IllegalStateException(
                        "Workflow instance not found: " + context.workflowInstanceId()
                ));
        if (!context.tenantId().equals(instance.tenantId())) {
            throw new IllegalStateException("Workflow node tenant mismatch: " + context.workflowInstanceId());
        }
        return instance;
    }

    private JsonNode requestEnvelope(
            WorkflowNodeExecutionContext context,
            WorkflowInstance instance,
            SandboxNodeConfig nodeConfig
    ) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("schemaVersion", REQUEST_SCHEMA_VERSION);
        root.put("tenantId", context.tenantId().toString());
        root.put("sourceAppId", instance.sourceAppId().toString());
        root.put("workflowInstanceId", context.workflowInstanceId().toString());
        root.put("workflowFlowCode", instance.flowCode());
        root.put("workflowFlowVersion", instance.flowVersion());
        root.put("nodeRunId", context.nodeRunId().toString());
        root.put("nodeKey", context.nodeKey());
        root.put("attemptNo", context.attemptNo());
        root.set("inputRefs", objectMapper.valueToTree(context.inputRefs()));
        root.set("arguments", WorkflowNodeArgumentResolver.resolve(
                context.nodeConfig(),
                context.inputRefs(),
                objectMapper
        ));
        nodeConfig.instructionOptional().ifPresent(instruction -> root.put("instruction", instruction));
        return root;
    }

    private WorkflowNodeExecutionResult mapResult(
            SandboxExecutionResult result,
            SandboxNodeConfig nodeConfig
    ) {
        if (result.status() == SandboxExecutionResult.Status.SUCCEEDED) {
            return new WorkflowNodeExecutionResult.Succeeded(
                    safeOutputRefs(result),
                    nodeConfig.successPorts(),
                    usageMap(result.usage())
            );
        }
        String errorCode = errorCode(result);
        if (nodeConfig.shouldRetry(result.status())) {
            return new WorkflowNodeExecutionResult.RetryableFailure(
                    errorCode,
                    result.status() == SandboxExecutionResult.Status.TIMED_OUT ? "TIMEOUT" : "UNKNOWN",
                    clock.instant().plusSeconds(nodeConfig.retryAfterSeconds())
            );
        }
        return terminalFailure(errorCode, safeSummary(result));
    }

    private Map<String, Object> safeOutputRefs(SandboxExecutionResult result) {
        Map<String, Object> outputRefs = new LinkedHashMap<>();
        outputRefs.put("schemaVersion", RESULT_SCHEMA_VERSION);
        outputRefs.put("status", result.status().name());
        outputRefs.put("sideEffectMayHaveOccurred", result.sideEffectMayHaveOccurred());
        outputRefs.put("sandbox", sandboxRef(result));
        outputRefs.put("safeOutput", objectMapper.convertValue(result.safeOutput(), Object.class));
        outputRefs.put("artifacts", artifactRefs(result.artifacts()));
        outputRefs.put("usage", result.usage());
        if (result.error() != null) {
            outputRefs.put("error", Map.of(
                    "code", result.error().code(),
                    "category", result.error().category().name(),
                    "safeMessage", result.error().safeMessage(),
                    "retryableBeforeAccept", result.error().retryableBeforeAccept()
            ));
        }
        return Map.copyOf(outputRefs);
    }

    private Map<String, Object> sandboxRef(SandboxExecutionResult result) {
        Map<String, Object> sandbox = new LinkedHashMap<>();
        sandbox.put("sandboxId", result.sandboxId().toString());
        if (result.processId() != null) {
            sandbox.put("processId", result.processId().toString());
        }
        if (result.operationId() != null) {
            sandbox.put("operationId", result.operationId().toString());
        }
        if (result.exitCode() != null) {
            sandbox.put("exitCode", result.exitCode());
        }
        return Map.copyOf(sandbox);
    }

    private List<Map<String, Object>> artifactRefs(List<SandboxArtifactReference> artifacts) {
        return artifacts.stream()
                .map(artifact -> {
                    Map<String, Object> value = new LinkedHashMap<>();
                    value.put("artifactId", artifact.artifactId().toString());
                    value.put("sandboxId", artifact.sandboxId().toString());
                    value.put("role", artifact.role());
                    value.put("workspacePath", artifact.workspacePath().value());
                    value.put("fileCode", artifact.fileCode());
                    value.put("contentType", artifact.contentType());
                    value.put("sizeBytes", artifact.sizeBytes());
                    value.put("digest", artifact.digest());
                    return Map.copyOf(value);
                })
                .toList();
    }

    private static String errorCode(SandboxExecutionResult result) {
        if (result.error() != null) {
            return result.error().code();
        }
        return "WORKFLOW_SANDBOX_" + result.status().name();
    }

    private static String safeSummary(SandboxExecutionResult result) {
        if (result.error() != null) {
            return result.error().safeMessage();
        }
        return "Workflow sandbox execution " + result.status().name().toLowerCase(Locale.ROOT);
    }

    private static Map<String, Object> usageMap(Map<String, Long> usage) {
        Map<String, Object> values = new LinkedHashMap<>();
        usage.forEach(values::put);
        return Map.copyOf(values);
    }

    private static WorkflowNodeExecutionResult.TerminalFailure terminalFailure(String errorCode, String safeSummary) {
        return new WorkflowNodeExecutionResult.TerminalFailure(errorCode, safeSummary);
    }

    private static String executionReference(WorkflowNodeExecutionContext context) {
        return "workflow:%d:node-run:%d:attempt:%d".formatted(
                context.workflowInstanceId(),
                context.nodeRunId(),
                context.attemptNo()
        );
    }

    private static String ownerRef(WorkflowNodeExecutionContext context) {
        return "workflow:%d:node-run:%d".formatted(context.workflowInstanceId(), context.nodeRunId());
    }

    private static String sandboxIdempotencyKey(Long nodeRunId, String requestDigest) {
        return "workflow-sandbox:%d:%s".formatted(
                nodeRunId,
                requestDigest.substring("sha256:".length(), "sha256:".length() + IDEMPOTENCY_DIGEST_CHARS)
        );
    }

    private record SandboxNodeConfig(
            List<String> successPorts,
            boolean retryOnTimeout,
            boolean retryOnUnknown,
            long retryAfterSeconds,
            String instructionText
    ) {

        private SandboxNodeConfig {
            successPorts = List.copyOf(Objects.requireNonNull(successPorts, "successPorts must not be null"));
            if (successPorts.isEmpty()) {
                throw new IllegalArgumentException("successPorts must not be empty");
            }
            successPorts.forEach(port -> requireText(port, "successPort"));
            if (retryAfterSeconds <= 0) {
                throw new IllegalArgumentException("retryAfterSeconds must be positive");
            }
        }

        static SandboxNodeConfig from(Map<String, Object> values) {
            return new SandboxNodeConfig(
                    successPorts(values),
                    booleanValue(values.get("retryOnTimeout"), false, "retryOnTimeout"),
                    booleanValue(values.get("retryOnUnknown"), false, "retryOnUnknown"),
                    optionalPositiveLong(values, "retryAfterSeconds", 60L),
                    optionalText(values, "instruction").orElse(null)
            );
        }

        boolean shouldRetry(SandboxExecutionResult.Status status) {
            return status == SandboxExecutionResult.Status.TIMED_OUT && retryOnTimeout
                    || status == SandboxExecutionResult.Status.UNKNOWN && retryOnUnknown;
        }

        Optional<String> instructionOptional() {
            return Optional.ofNullable(instructionText);
        }

        private static List<String> successPorts(Map<String, Object> values) {
            Object value = values.get("successPorts");
            if (value == null) {
                value = values.get("successPort");
            }
            if (value == null) {
                return List.of(DEFAULT_SUCCESS_PORT);
            }
            if (value instanceof String text) {
                return List.of(requireText(text, "successPort"));
            }
            if (value instanceof Collection<?> collection) {
                List<String> ports = collection.stream()
                        .map(port -> {
                            if (port instanceof String text) {
                                return requireText(text, "successPort");
                            }
                            throw new IllegalArgumentException("successPort must be text");
                        })
                        .toList();
                if (ports.isEmpty()) {
                    throw new IllegalArgumentException("successPorts must not be empty");
                }
                return ports;
            }
            throw new IllegalArgumentException("successPorts must be text or collection");
        }

        private static boolean booleanValue(Object value, boolean defaultValue, String field) {
            if (value == null) {
                return defaultValue;
            }
            if (value instanceof Boolean booleanValue) {
                return booleanValue;
            }
            if (value instanceof String text && !text.isBlank()) {
                return Boolean.parseBoolean(text.trim());
            }
            throw new IllegalArgumentException(field + " must be boolean");
        }

        private static Long optionalPositiveLong(Map<String, Object> values, String field, Long defaultValue) {
            Object value = values.get(field);
            if (value == null) {
                return defaultValue;
            }
            long parsed;
            if (value instanceof Number number) {
                parsed = number.longValue();
            } else if (value instanceof String text && !text.isBlank()) {
                parsed = Long.parseLong(text.trim());
            } else {
                throw new IllegalArgumentException(field + " must be a positive long");
            }
            if (parsed <= 0) {
                throw new IllegalArgumentException(field + " must be positive");
            }
            return parsed;
        }

        private static Optional<String> optionalText(Map<String, Object> values, String field) {
            Object value = values.get(field);
            if (value == null) {
                return Optional.empty();
            }
            if (!(value instanceof String text) || text.isBlank()) {
                throw new IllegalArgumentException(field + " must be text");
            }
            return Optional.of(text.trim());
        }

        private static String requireText(String value, String field) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException(field + " must be text");
            }
            return value.trim();
        }
    }
}

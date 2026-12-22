package io.saasforge.app.agent.sandbox;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.budget.AgentUsageDelta;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.port.runtime.CapabilityDispatchResult;
import io.saasforge.agent.port.runtime.CapabilityExecutionCommand;
import io.saasforge.agent.port.runtime.CapabilityExecutor;
import io.saasforge.agent.port.runtime.CapabilityResults;
import io.saasforge.app.sandbox.execution.SandboxProcessExecutionConfig;
import io.saasforge.app.sandbox.execution.SandboxProcessExecutionConfigParser;
import io.saasforge.sandbox.application.execution.ExecuteSandboxProcessCommand;
import io.saasforge.sandbox.application.execution.SandboxExecutionAuthority;
import io.saasforge.sandbox.application.execution.SandboxExecutionFacade;
import io.saasforge.sandbox.application.execution.SandboxExecutionResult;
import io.saasforge.sandbox.application.execution.SandboxInlineInputArtifact;
import io.saasforge.sandbox.port.SandboxArtifactReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

public final class AgentSandboxCapabilityExecutor implements CapabilityExecutor {

    public static final String CONFIG_EXTENSION = "x-saasforge-sandbox";
    public static final String OWNER_TYPE = "AGENT_TOOL_CALL";
    public static final String REQUEST_SCHEMA_VERSION = "saasforge-agent-sandbox-tool-request-v1";
    public static final String RESULT_SCHEMA_VERSION = "saasforge-agent-sandbox-tool-result-v1";
    public static final String CONFIG_INVALID = "AGENT_SANDBOX_CAPABILITY_CONFIG_INVALID";
    public static final String INPUT_TOO_LARGE = "AGENT_SANDBOX_INPUT_TOO_LARGE";

    private static final int IDEMPOTENCY_DIGEST_CHARS = 16;

    private final SandboxExecutionFacade sandboxExecutionFacade;
    private final ObjectMapper objectMapper;

    public AgentSandboxCapabilityExecutor(
            SandboxExecutionFacade sandboxExecutionFacade,
            ObjectMapper objectMapper
    ) {
        this.sandboxExecutionFacade = Objects.requireNonNull(
                sandboxExecutionFacade,
                "sandboxExecutionFacade must not be null"
        );
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    public AgentCapabilityExecutionTarget executionTarget() {
        return AgentCapabilityExecutionTarget.SANDBOX;
    }

    @Override
    public boolean supports(AgentCapabilityVersion capabilityVersion) {
        AgentCapabilityVersion requiredCapability = Objects.requireNonNull(
                capabilityVersion,
                "capabilityVersion must not be null"
        );
        return requiredCapability.kind() == AgentCapabilityKind.TOOL
                && requiredCapability.executionTarget() == AgentCapabilityExecutionTarget.SANDBOX
                && requiredCapability.inputSchema().path(CONFIG_EXTENSION).isObject();
    }

    @Override
    public CapabilityDispatchResult execute(CapabilityExecutionCommand command) {
        CapabilityExecutionCommand requiredCommand =
                Objects.requireNonNull(command, "command must not be null");
        SandboxProcessExecutionConfig config;
        try {
            config = SandboxProcessExecutionConfigParser.parseScoped(
                    requiredCommand.capabilityVersion().inputSchema().path(CONFIG_EXTENSION),
                    "AGENT_SANDBOX_TOOL_REQUEST"
            );
        } catch (IllegalArgumentException exception) {
            return CapabilityResults.rejected(requiredCommand.toolCallId(), CONFIG_INVALID, CONFIG_INVALID);
        }

        JsonNode requestEnvelope = requestEnvelope(requiredCommand);
        byte[] requestBytes = AgentCanonicalJson.canonicalBytes(requestEnvelope);
        if (requestBytes.length == 0 || requestBytes.length > SandboxProviderRequests.MAX_CHUNK_BYTES) {
            return CapabilityResults.rejected(requiredCommand.toolCallId(), INPUT_TOO_LARGE, INPUT_TOO_LARGE);
        }
        String requestDigest = "sha256:" + AgentCanonicalJson.sha256Hex(requestEnvelope);
        SandboxExecutionResult result;
        try {
            result = sandboxExecutionFacade.executeAndWait(new ExecuteSandboxProcessCommand(
                    new SandboxExecutionAuthority.User(requiredCommand.context()),
                    OWNER_TYPE,
                    ownerRef(requiredCommand),
                    config.templateCode(),
                    config.templateVersion(),
                    config.profileCode(),
                    config.profileVersion(),
                    config.providerRouteCode(),
                    config.providerRouteVersion(),
                    config.processSpec(),
                    List.of(new SandboxInlineInputArtifact(
                            config.requestWorkspacePath(),
                            requestBytes,
                            requestDigest,
                            SandboxProcessExecutionConfigParser.safeFilename(config.requestPath()),
                            config.requestContentType(),
                            config.requestClassification()
                    )),
                    config.outputPathSet(),
                    config.waitTimeout(),
                    sandboxIdempotencyKey(requiredCommand.toolCallId(), requestDigest),
                    config.resourceScopes()
            ));
        } catch (RuntimeException exception) {
            throw new AgentSandboxCapabilityExecutionException(exception.getClass().getName());
        }
        if (result.status() == SandboxExecutionResult.Status.UNKNOWN
                || result.status() == SandboxExecutionResult.Status.TIMED_OUT
                || result.status() == SandboxExecutionResult.Status.FAILED
                        && result.sideEffectMayHaveOccurred()) {
            throw new io.saasforge.agent.application.runtime.AgentRuntimePolicyException(
                    "AGENT_TOOL_OUTCOME_UNKNOWN");
        }
        return CapabilityResults.executed(
                requiredCommand.toolCallId(),
                safeResult(result),
                AgentUsageDelta.of(AgentBudgetUnit.TOOL_CALL, BigDecimal.ONE)
        );
    }

    private JsonNode requestEnvelope(CapabilityExecutionCommand command) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("schemaVersion", REQUEST_SCHEMA_VERSION);
        root.put("tenantId", command.context().tenantId().toString());
        root.put("sourceAppId", command.context().appId().toString());
        root.put("runId", command.runId().toString());
        root.put("stepId", command.stepId().toString());
        root.put("toolCallId", command.toolCallId().toString());
        root.put("agentReleaseId", command.agentReleaseId().toString());
        root.put("capabilityCode", command.capabilityVersion().ref().capabilityCode());
        root.put("capabilityVersion", command.capabilityVersion().ref().capabilityVersion());
        root.set("arguments", command.proposedArguments());
        return root;
    }

    private JsonNode safeResult(SandboxExecutionResult result) {
        SandboxExecutionResult requiredResult =
                Objects.requireNonNull(result, "result must not be null");
        ObjectNode root = objectMapper.createObjectNode();
        root.put("schemaVersion", RESULT_SCHEMA_VERSION);
        root.put("status", requiredResult.status().name());
        root.put("sideEffectMayHaveOccurred", requiredResult.sideEffectMayHaveOccurred());
        ObjectNode sandbox = root.putObject("sandbox");
        sandbox.put("sandboxId", requiredResult.sandboxId().toString());
        if (requiredResult.processId() != null) {
            sandbox.put("processId", requiredResult.processId().toString());
        }
        if (requiredResult.operationId() != null) {
            sandbox.put("operationId", requiredResult.operationId().toString());
        }
        if (requiredResult.exitCode() != null) {
            sandbox.put("exitCode", requiredResult.exitCode());
        }
        root.set("safeOutput", objectMapper.valueToTree(requiredResult.safeOutput()));
        ArrayNode artifacts = root.putArray("artifacts");
        requiredResult.artifacts().forEach(artifact -> artifacts.add(artifact(artifact)));
        ObjectNode usage = root.putObject("usage");
        requiredResult.usage().forEach((key, value) -> usage.put(key, value.toString()));
        if (requiredResult.error() != null) {
            ObjectNode error = root.putObject("error");
            error.put("code", requiredResult.error().code());
            error.put("category", requiredResult.error().category().name());
            error.put("safeMessage", requiredResult.error().safeMessage());
            error.put("retryableBeforeAccept", requiredResult.error().retryableBeforeAccept());
        }
        return root;
    }

    private ObjectNode artifact(SandboxArtifactReference artifact) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("artifactId", artifact.artifactId().toString());
        node.put("sandboxId", artifact.sandboxId().toString());
        node.put("role", artifact.role());
        node.put("workspacePath", artifact.workspacePath().value());
        node.put("fileCode", artifact.fileCode());
        node.put("contentType", artifact.contentType());
        node.put("sizeBytes", artifact.sizeBytes());
        node.put("digest", artifact.digest());
        return node;
    }

    private static String ownerRef(CapabilityExecutionCommand command) {
        return "run:%d:tool:%d".formatted(command.runId(), command.toolCallId());
    }

    private static String sandboxIdempotencyKey(Long toolCallId, String requestDigest) {
        return "agent-tool:%d:%s".formatted(
                toolCallId,
                requestDigest.substring("sha256:".length(), "sha256:".length() + IDEMPOTENCY_DIGEST_CHARS)
        );
    }

    private static final class AgentSandboxCapabilityExecutionException extends RuntimeException {

        private AgentSandboxCapabilityExecutionException(String exceptionType) {
            super("agent sandbox capability execution failed: " + exceptionType);
        }
    }
}

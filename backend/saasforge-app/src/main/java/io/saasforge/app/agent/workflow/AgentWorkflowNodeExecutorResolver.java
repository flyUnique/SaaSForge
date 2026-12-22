package io.saasforge.app.agent.workflow;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.application.AgentRunSubmissionService;
import io.saasforge.agent.application.SubmitAgentRunCommand;
import io.saasforge.agent.application.SubmitAgentRunResult;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.app.workflow.authority.WorkflowRunExecutionAuthorityRepository;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.runtime.WorkflowNodeExecutionContext;
import io.saasforge.workflow.core.runtime.WorkflowNodeExecutionResult;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import io.saasforge.workflow.port.graph.WorkflowNodeExecutor;
import io.saasforge.workflow.port.graph.WorkflowNodeExecutorResolver;

import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class AgentWorkflowNodeExecutorResolver implements WorkflowNodeExecutorResolver {

    public static final String AGENT_RUN_COMPLETED_SIGNAL = "agent.run.completed";

    private static final long DEFAULT_DEADLINE_SECONDS = 3_600L;
    private static final long DEFAULT_RETENTION_SECONDS = 604_800L;
    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    private final AgentRunSubmissionService submissions;
    private final WorkflowInstanceRepository workflowInstances;
    private final WorkflowRunExecutionAuthorityRepository executionAuthorities;
    private final Clock clock;

    public AgentWorkflowNodeExecutorResolver(
            AgentRunSubmissionService submissions,
            WorkflowInstanceRepository workflowInstances,
            WorkflowRunExecutionAuthorityRepository executionAuthorities,
            Clock clock
    ) {
        this.submissions = Objects.requireNonNull(submissions, "submissions must not be null");
        this.workflowInstances = Objects.requireNonNull(workflowInstances, "workflowInstances must not be null");
        this.executionAuthorities = Objects.requireNonNull(
                executionAuthorities,
                "executionAuthorities must not be null"
        );
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public Optional<WorkflowNodeExecutor> resolve(WorkflowNodeTemplate node) {
        Objects.requireNonNull(node, "node must not be null");
        if (node.nodeType() != WorkflowNodeType.AGENT) {
            return Optional.empty();
        }
        return Optional.of(this::executeAgentNode);
    }

    private WorkflowNodeExecutionResult executeAgentNode(WorkflowNodeExecutionContext context) {
        Objects.requireNonNull(context, "context must not be null");
        AgentNodeConfig config = AgentNodeConfig.from(context.nodeConfig());
        WorkflowInstance instance = workflowInstances.findById(context.tenantId(), context.workflowInstanceId())
                .orElseThrow(() -> new IllegalStateException(
                        "Workflow instance not found: " + context.workflowInstanceId()
                ));
        if (!context.tenantId().equals(instance.tenantId())) {
            throw new IllegalStateException("Workflow node tenant mismatch: " + context.workflowInstanceId());
        }
        AgentRunIdentitySnapshot identity = executionAuthorities.find(
                        context.tenantId(),
                        instance.sourceAppId(),
                        instance.instanceId()
                )
                .orElseThrow(() -> new IllegalStateException(
                        "Workflow execution authority not found: " + context.workflowInstanceId()
                ))
                .identitySnapshot();
        Instant now = clock.instant();
        JsonNode userMessageContent = userMessageContent(context, config);
        SubmitAgentRunResult submitted = submissions.submit(new SubmitAgentRunCommand(
                new AgentRuntimeScope(context.tenantId(), instance.sourceAppId()),
                config.threadId(),
                config.agentDefinitionId(),
                config.agentReleaseId(),
                identity.principalType(),
                identity.principalId(),
                identity.authenticationMethod(),
                identity.sessionId(),
                identity.appCode(),
                identity.appName(),
                identity.appVersion(),
                identity.traceId(),
                asyncJobMetadata(context),
                identity.roleDigest(),
                identity.permissionDigest(),
                identity.dataScopeDigest(),
                identity.orgContextDigest(),
                idempotencyKey(context, instance.sourceAppId()),
                AgentCanonicalJson.sha256Hex(requestHashInput(context, config, userMessageContent)),
                userMessageContent,
                config.dataClassification(),
                config.safeSummary(context),
                now.plusSeconds(config.retentionSeconds()),
                now.plusSeconds(config.deadlineSeconds())
        ));
        return new WorkflowNodeExecutionResult.WaitingSignal(
                AGENT_RUN_COMPLETED_SIGNAL,
                submitted.runId().toString(),
                Map.of(
                        "runId", submitted.runId().toString(),
                        "threadId", submitted.threadId().toString(),
                        "asyncJobId", submitted.asyncJobId().toString(),
                        "runStatus", submitted.status().name()
                ),
                now.plusSeconds(config.deadlineSeconds())
        );
    }

    private static JsonNode userMessageContent(WorkflowNodeExecutionContext context, AgentNodeConfig config) {
        ObjectNode root = OBJECT_MAPPER.createObjectNode();
        ObjectNode workflow = root.putObject("workflow");
        workflow.put("instanceId", context.workflowInstanceId().toString());
        workflow.put("nodeRunId", context.nodeRunId().toString());
        workflow.put("nodeKey", context.nodeKey());
        workflow.put("attemptNo", context.attemptNo());
        root.set("inputRefs", OBJECT_MAPPER.valueToTree(context.inputRefs()));
        config.instruction().ifPresent(instruction -> root.put("instruction", instruction));
        return root;
    }

    private static JsonNode requestHashInput(
            WorkflowNodeExecutionContext context,
            AgentNodeConfig config,
            JsonNode userMessageContent
    ) {
        ObjectNode root = OBJECT_MAPPER.createObjectNode();
        root.put("workflowInstanceId", context.workflowInstanceId().toString());
        root.put("nodeRunId", context.nodeRunId().toString());
        root.put("nodeKey", context.nodeKey());
        root.put("attemptNo", context.attemptNo());
        root.put("agentDefinitionId", config.agentDefinitionId().toString());
        root.put("agentReleaseId", config.agentReleaseId().toString());
        if (config.threadId() != null) {
            root.put("threadId", config.threadId().toString());
        }
        root.set("message", userMessageContent);
        return root;
    }

    static Map<String, Object> asyncJobMetadata(WorkflowNodeExecutionContext context) {
        return Map.of(
                "origin", "WORKFLOW",
                "workflowInstanceId", context.workflowInstanceId().toString(),
                "workflowNodeRunId", context.nodeRunId().toString(),
                "workflowNodeKey", context.nodeKey(),
                "workflowAttemptNo", Integer.toString(context.attemptNo())
        );
    }

    private static String idempotencyKey(WorkflowNodeExecutionContext context, Long sourceAppId) {
        return "workflow-agent:tenant:%d:app:%d:instance:%d:node-run:%d:attempt:%d".formatted(
                context.tenantId(),
                sourceAppId,
                context.workflowInstanceId(),
                context.nodeRunId(),
                context.attemptNo()
        );
    }

    private record AgentNodeConfig(
            Long agentDefinitionId,
            Long agentReleaseId,
            Long threadId,
            AgentDataClassification dataClassification,
            String safeSummary,
            long deadlineSeconds,
            long retentionSeconds,
            String instructionText
    ) {

        private AgentNodeConfig {
            Objects.requireNonNull(agentDefinitionId, "agentDefinitionId must not be null");
            Objects.requireNonNull(agentReleaseId, "agentReleaseId must not be null");
            Objects.requireNonNull(dataClassification, "dataClassification must not be null");
            if (deadlineSeconds < 1) {
                throw new IllegalArgumentException("deadlineSeconds must be positive");
            }
            if (retentionSeconds < 1) {
                throw new IllegalArgumentException("retentionSeconds must be positive");
            }
        }

        static AgentNodeConfig from(Map<String, Object> config) {
            Map<String, Object> requiredConfig = Objects.requireNonNull(config, "config must not be null");
            return new AgentNodeConfig(
                    requiredPositiveLong(requiredConfig, "agentDefinitionId"),
                    requiredPositiveLong(requiredConfig, "agentReleaseId"),
                    optionalPositiveLong(requiredConfig, "threadId"),
                    enumValue(requiredConfig, "dataClassification", AgentDataClassification.class, AgentDataClassification.INTERNAL),
                    optionalText(requiredConfig, "safeSummary").orElse(null),
                    optionalPositiveLong(requiredConfig, "deadlineSeconds", DEFAULT_DEADLINE_SECONDS),
                    optionalPositiveLong(requiredConfig, "retentionSeconds", DEFAULT_RETENTION_SECONDS),
                    optionalText(requiredConfig, "instruction").orElse(null)
            );
        }

        String safeSummary(WorkflowNodeExecutionContext context) {
            if (safeSummary != null) {
                return safeSummary;
            }
            return "Workflow AGENT node " + context.nodeKey();
        }

        Optional<String> instruction() {
            return Optional.ofNullable(instructionText);
        }

        private static Long requiredPositiveLong(Map<String, Object> values, String field) {
            Long value = optionalPositiveLong(values, field);
            if (value == null) {
                throw new IllegalArgumentException(field + " must be configured");
            }
            return value;
        }

        private static Long optionalPositiveLong(Map<String, Object> values, String field) {
            return optionalPositiveLong(values, field, null);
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
            if (parsed < 1) {
                throw new IllegalArgumentException(field + " must be positive");
            }
            return parsed;
        }

        private static String requiredText(Map<String, Object> values, String field) {
            return optionalText(values, field)
                    .orElseThrow(() -> new IllegalArgumentException(field + " must be configured"));
        }

        private static Optional<String> optionalText(Map<String, Object> values, String field) {
            Object value = values.get(field);
            if (value == null) {
                return Optional.empty();
            }
            if (!(value instanceof String text) || text.isBlank()) {
                throw new IllegalArgumentException(field + " must be text");
            }
            return Optional.of(text);
        }

        private static <E extends Enum<E>> E enumValue(
                Map<String, Object> values,
                String field,
                Class<E> enumType,
                E defaultValue
        ) {
            Object value = values.get(field);
            if (value == null) {
                if (defaultValue != null) {
                    return defaultValue;
                }
                throw new IllegalArgumentException(field + " must be configured");
            }
            if (enumType.isInstance(value)) {
                return enumType.cast(value);
            }
            if (value instanceof String text && !text.isBlank()) {
                return Enum.valueOf(enumType, text.trim().toUpperCase(Locale.ROOT));
            }
            throw new IllegalArgumentException(field + " must be a valid " + enumType.getSimpleName());
        }
    }
}

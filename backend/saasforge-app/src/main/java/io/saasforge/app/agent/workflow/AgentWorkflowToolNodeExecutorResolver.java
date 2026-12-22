package io.saasforge.app.agent.workflow;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.budget.AgentUsageDelta;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.CapabilityApprovalRequired;
import io.saasforge.agent.port.runtime.CapabilityDispatchCommand;
import io.saasforge.agent.port.runtime.CapabilityDispatchResult;
import io.saasforge.agent.port.runtime.CapabilityExecuted;
import io.saasforge.agent.port.runtime.CapabilityRejected;
import io.saasforge.app.workflow.authority.WorkflowRunExecutionAuthorityRepository;
import io.saasforge.app.workflow.execution.WorkflowNodeArgumentResolver;
import io.saasforge.security.SecurityContext;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.runtime.WorkflowNodeExecutionContext;
import io.saasforge.workflow.core.runtime.WorkflowNodeExecutionResult;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import io.saasforge.workflow.port.graph.WorkflowNodeExecutor;
import io.saasforge.workflow.port.graph.WorkflowNodeExecutorResolver;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class AgentWorkflowToolNodeExecutorResolver implements WorkflowNodeExecutorResolver {

    public static final String RESULT_SCHEMA_VERSION = "saasforge-workflow-tool-result-v1";
    public static final String CONFIG_INVALID = "WORKFLOW_TOOL_CONFIG_INVALID";
    public static final String EXECUTION_FAILED = "WORKFLOW_TOOL_EXECUTION_FAILED";
    public static final String APPROVAL_REQUIRED_UNSUPPORTED = "WORKFLOW_TOOL_APPROVAL_REQUIRED_UNSUPPORTED";

    private static final long DEFAULT_APPROVAL_EXPIRES_SECONDS = 3_600L;
    private static final String DEFAULT_SUCCESS_PORT = "ok";

    private final AgentWorkflowToolCapabilityDispatcher dispatcher;
    private final WorkflowInstanceRepository workflowInstances;
    private final WorkflowRunExecutionAuthorityRepository executionAuthorities;
    private final AgentCurrentSecurityContextResolver currentSecurityContexts;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public AgentWorkflowToolNodeExecutorResolver(
            AgentWorkflowToolCapabilityDispatcher dispatcher,
            WorkflowInstanceRepository workflowInstances,
            WorkflowRunExecutionAuthorityRepository executionAuthorities,
            AgentCurrentSecurityContextResolver currentSecurityContexts,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher must not be null");
        this.workflowInstances = Objects.requireNonNull(workflowInstances, "workflowInstances must not be null");
        this.executionAuthorities = Objects.requireNonNull(
                executionAuthorities,
                "executionAuthorities must not be null"
        );
        this.currentSecurityContexts = Objects.requireNonNull(
                currentSecurityContexts,
                "currentSecurityContexts must not be null"
        );
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public Optional<WorkflowNodeExecutor> resolve(WorkflowNodeTemplate node) {
        Objects.requireNonNull(node, "node must not be null");
        if (node.nodeType() != WorkflowNodeType.TOOL) {
            return Optional.empty();
        }
        return Optional.of(this::executeToolNode);
    }

    private WorkflowNodeExecutionResult executeToolNode(WorkflowNodeExecutionContext context) {
        Objects.requireNonNull(context, "context must not be null");
        ToolNodeConfig config;
        JsonNode arguments;
        try {
            config = ToolNodeConfig.from(context.nodeConfig());
            arguments = WorkflowNodeArgumentResolver.resolve(context.nodeConfig(), context.inputRefs(), objectMapper);
        } catch (IllegalArgumentException exception) {
            return terminalFailure(CONFIG_INVALID, CONFIG_INVALID);
        }

        WorkflowInstance instance = workflowInstance(context);
        AgentRunIdentitySnapshot identity = executionAuthorities.find(
                        context.tenantId(),
                        instance.sourceAppId(),
                        instance.instanceId()
                )
                .orElseThrow(() -> new IllegalStateException(
                        "Workflow execution authority not found: " + context.workflowInstanceId()
                ))
                .identitySnapshot();
        SecurityContext trustedContext = currentSecurityContexts.resolve(identity);
        requireScope(trustedContext, context, instance);

        CapabilityDispatchResult result;
        try {
            var dispatch = new CapabilityDispatchCommand(
                            trustedContext,
                            context.workflowInstanceId(),
                            context.nodeRunId(),
                            context.nodeRunId(),
                            context.nodeRunId(),
                            context.workflowInstanceId(),
                            config.capabilityCode(),
                            config.capabilityVersion(),
                            arguments,
                            clock.instant().plusSeconds(config.approvalExpiresSeconds()),
                            idempotencyKey(context, instance.sourceAppId(), config)
                    );
            result = Objects.requireNonNull(context.attemptId() == null ? dispatcher.dispatch(dispatch)
                    : dispatcher.dispatchWorkflow(dispatch, new WorkflowMcpExecutionProof(instance.sourceAppId(), context, identity)),
                    "capability dispatch result must not be null");
        } catch (RuntimeException exception) {
            return terminalFailure(EXECUTION_FAILED, EXECUTION_FAILED);
        }
        return mapResult(result, config);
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

    private static void requireScope(
            SecurityContext trustedContext,
            WorkflowNodeExecutionContext context,
            WorkflowInstance instance
    ) {
        if (!context.tenantId().equals(trustedContext.tenantId())
                || !instance.sourceAppId().equals(trustedContext.appId())) {
            throw new IllegalStateException(
                    "Resolved workflow execution authority scope mismatch: " + context.workflowInstanceId()
            );
        }
    }

    private WorkflowNodeExecutionResult mapResult(CapabilityDispatchResult result, ToolNodeConfig config) {
        if (result instanceof CapabilityExecuted executed) {
            Map<String, Object> outputRefs = new LinkedHashMap<>();
            outputRefs.put("schemaVersion", RESULT_SCHEMA_VERSION);
            outputRefs.put("toolCallId", executed.toolCallId().toString());
            outputRefs.put("outputDigest", executed.outputDigest());
            outputRefs.put("output", objectMapper.convertValue(executed.output(), Object.class));
            outputRefs.put("budgetOverrun", executed.budgetOverrun());
            return new WorkflowNodeExecutionResult.Succeeded(
                    outputRefs,
                    config.successPorts(),
                    usageMap(executed.usage())
            );
        }
        if (result instanceof CapabilityRejected rejected) {
            return terminalFailure(rejected.policyCode(), rejected.safeMessage());
        }
        if (result instanceof CapabilityApprovalRequired) {
            return terminalFailure(
                    APPROVAL_REQUIRED_UNSUPPORTED,
                    "Workflow TOOL node requires a workflow APPROVAL node before dispatching approval-gated capabilities"
            );
        }
        return terminalFailure(EXECUTION_FAILED, EXECUTION_FAILED);
    }

    private static Map<String, Object> usageMap(AgentUsageDelta usage) {
        Map<String, Object> values = new LinkedHashMap<>();
        usage.amounts().forEach((unit, amount) -> values.put(unit.name(), normalizedAmount(amount)));
        return Map.copyOf(values);
    }

    private static Object normalizedAmount(BigDecimal amount) {
        return amount.stripTrailingZeros();
    }

    private static WorkflowNodeExecutionResult.TerminalFailure terminalFailure(String errorCode, String safeSummary) {
        return new WorkflowNodeExecutionResult.TerminalFailure(errorCode, safeSummary);
    }

    private static String idempotencyKey(
            WorkflowNodeExecutionContext context,
            Long sourceAppId,
            ToolNodeConfig config
    ) {
        return "workflow-tool:tenant:%d:app:%d:instance:%d:node-run:%d:attempt:%d:%s:%d".formatted(
                context.tenantId(),
                sourceAppId,
                context.workflowInstanceId(),
                context.nodeRunId(),
                context.attemptNo(),
                config.capabilityCode(),
                config.capabilityVersion()
        );
    }

    record ToolNodeConfig(
            String capabilityCode,
            int capabilityVersion,
            long approvalExpiresSeconds,
            List<String> successPorts
    ) {

        ToolNodeConfig {
            capabilityCode = requiredText(capabilityCode, "capabilityCode");
            if (capabilityVersion <= 0) {
                throw new IllegalArgumentException("capabilityVersion must be positive");
            }
            if (approvalExpiresSeconds <= 0) {
                throw new IllegalArgumentException("approvalExpiresSeconds must be positive");
            }
            successPorts = List.copyOf(Objects.requireNonNull(successPorts, "successPorts must not be null"));
            if (successPorts.isEmpty()) {
                throw new IllegalArgumentException("successPorts must not be empty");
            }
            successPorts.forEach(port -> requiredText(port, "successPort"));
        }

        static ToolNodeConfig from(Map<String, Object> config) {
            Map<String, Object> values = Objects.requireNonNull(config, "config must not be null");
            return new ToolNodeConfig(
                    requiredText(values, "capabilityCode"),
                    requiredPositiveInt(values, "capabilityVersion"),
                    optionalPositiveLong(values, "approvalExpiresSeconds", DEFAULT_APPROVAL_EXPIRES_SECONDS),
                    successPorts(values)
            );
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
                return List.of(requiredText(text, "successPort"));
            }
            if (value instanceof Collection<?> collection) {
                List<String> ports = collection.stream()
                        .map(port -> textValue(port, "successPort"))
                        .toList();
                if (ports.isEmpty()) {
                    throw new IllegalArgumentException("successPorts must not be empty");
                }
                return ports;
            }
            throw new IllegalArgumentException("successPorts must be text or collection");
        }

        private static int requiredPositiveInt(Map<String, Object> values, String field) {
            Long value = optionalPositiveLong(values, field, null);
            if (value == null || value > Integer.MAX_VALUE) {
                throw new IllegalArgumentException(field + " must be a positive integer");
            }
            return value.intValue();
        }

        private static long optionalPositiveLong(Map<String, Object> values, String field, Long defaultValue) {
            Object value = values.get(field);
            if (value == null) {
                if (defaultValue == null) {
                    return 0L;
                }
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

        private static String requiredText(Map<String, Object> values, String field) {
            return textValue(values.get(field), field);
        }

        private static String requiredText(String value, String field) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException(field + " must be text");
            }
            return value.trim();
        }

        private static String textValue(Object value, String field) {
            if (value instanceof String text && !text.isBlank()) {
                return text.trim();
            }
            throw new IllegalArgumentException(field + " must be text");
        }
    }
}

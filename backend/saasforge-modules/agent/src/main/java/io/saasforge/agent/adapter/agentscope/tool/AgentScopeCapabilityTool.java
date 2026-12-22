package io.saasforge.agent.adapter.agentscope.tool;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.runtime.AgentNativeToolService;
import io.saasforge.agent.application.runtime.AgentRuntimePolicyException;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentModelVisibleSchema;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.port.runtime.CapabilityApprovalRequired;
import io.saasforge.agent.port.runtime.CapabilityExecuted;
import io.saasforge.agent.port.runtime.CapabilityInProgress;
import io.saasforge.agent.port.runtime.CapabilityRejected;

import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.tool.AgentTool;
import io.agentscope.core.tool.ToolCallParam;
import io.agentscope.core.tool.ToolSuspendException;

import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.Map;
import java.util.Objects;

public final class AgentScopeCapabilityTool implements AgentTool {
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();
    private final AgentScopeInvocation invocation;
    private final AgentCapabilityVersion capability;
    private Runnable sourceGuard = () -> {};
    private final AgentNativeToolService service;

    public AgentScopeCapabilityTool(
            AgentScopeInvocation invocation,
            AgentCapabilityVersion capability,
            AgentNativeToolService service) {
        this.invocation = Objects.requireNonNull(invocation);
        this.capability = Objects.requireNonNull(capability);
        this.service = Objects.requireNonNull(service);
    }

    public AgentScopeCapabilityTool withSourceGuard(Runnable guard) {
        this.sourceGuard = Objects.requireNonNull(guard);
        return this;
    }

    @Override
    public String getName() {
        return "cap_" + capability.id();
    }

    @Override
    public String getDescription() {
        return "Agent capability " + capability.ref().capabilityCode();
    }

    @Override
    public Map<String, Object> getParameters() {
        return JSON.convertValue(
                AgentModelVisibleSchema.sanitize(capability.inputSchema()),
                new TypeReference<Map<String, Object>>() {});
    }

    @Override
    public boolean isReadOnly() {
        return capability.riskLevel() == AgentCapabilityRiskLevel.READ_ONLY;
    }

    @Override
    public boolean isTimeoutManaged() {
        // Preserve the fenced platform deadline and unknown-outcome handling.
        return true;
    }

    @Override
    public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
        return Mono.defer(
                        () -> {
                            var block = Objects.requireNonNull(param.getToolUseBlock());
                            if (!getName().equals(block.getName()))
                                return Mono.error(
                                        new ToolSuspendException("AGENT_TOOL_BINDING_MISMATCH"));
                            return Mono.fromCallable(
                                            () -> {
                                                try {
                                                    var result =
                                                            service.dispatch(
                                                                    invocation,
                                                                    block.getId(),
                                                                    capability.ref(),
                                                                    JSON.valueToTree(
                                                                            block.getInput()));
                                                    if (result
                                                            instanceof CapabilityApprovalRequired)
                                                        throw new ToolSuspendException(
                                                                "AGENT_APPROVAL_REQUIRED");
                                                    if (result
                                                            instanceof CapabilityInProgress pending)
                                                        throw new AgentToolOutcomeUnknownException(
                                                                pending.toolCallId());
                                                    if (result
                                                            instanceof
                                                            CapabilityRejected rejected) {
                                                        if ("AGENT_TOOL_OUTCOME_UNKNOWN"
                                                                .equals(rejected.policyCode()))
                                                            throw new AgentToolOutcomeUnknownException(
                                                                    rejected.toolCallId());
                                                        throw new ToolSuspendException(
                                                                rejected.policyCode());
                                                    }
                                                    var executed = (CapabilityExecuted) result;
                                                    if (executed.budgetOverrun())
                                                        throw new ToolSuspendException(
                                                                "AGENT_USAGE_LIMIT_EXCEEDED");
                                                    return ToolResultBlock.builder()
                                                            .id(block.getId())
                                                            .name(getName())
                                                            .state(ToolResultState.SUCCESS)
                                                            .output(
                                                                    TextBlock.builder()
                                                                            .text(
                                                                                    executed.output()
                                                                                            .toString())
                                                                            .build())
                                                            .build();
                                                } catch (RuntimeException failure) {
                                                    markUncertainSafely(block.getId());
                                                    // Sanitize before crossing the async
                                                    // cancellation
                                                    // boundary. Reactor may drop
                                                    // late errors after cancellation without
                                                    // running
                                                    // downstream onErrorMap.
                                                    throw safeFailure(failure);
                                                }
                                            })
                                    .subscribeOn(Schedulers.boundedElastic())
                                    .timeout(remainingDuration())
                                    .doOnCancel(() -> markUncertainSafely(block.getId()))
                                    .onErrorMap(
                                            failure -> {
                                                markUncertainSafely(block.getId());
                                                return safeFailure(failure);
                                            });
                        })
                .onErrorMap(AgentScopeCapabilityTool::safeFailure);
    }

    private void markUncertainSafely(String sdkId) {
        try {
            service.markUncertain(invocation, sdkId);
        } catch (RuntimeException ignored) {
            // An existing EXECUTING receipt still blocks recovery if its diagnostic update fails.
        }
    }

    private static RuntimeException safeFailure(Throwable failure) {
        if (failure instanceof ToolSuspendException suspended) return suspended;
        if (failure instanceof AgentRuntimePolicyException policy)
            return new ToolSuspendException(policy.getMessage());
        if (failure instanceof java.util.concurrent.TimeoutException)
            return new ToolSuspendException("AGENT_TOOL_TIMEOUT");
        return new ToolSuspendException("AGENT_TOOL_EXECUTION_STOPPED");
    }

    private java.time.Duration remainingDuration() {
        sourceGuard.run();
        return service.remainingToolDuration(invocation, capability);
    }
}

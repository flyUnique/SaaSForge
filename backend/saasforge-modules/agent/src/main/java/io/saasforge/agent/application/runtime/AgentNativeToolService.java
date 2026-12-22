package io.saasforge.agent.application.runtime;


import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.approval.AgentApprovalStatus;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import io.saasforge.agent.core.payload.AgentPayloadContexts;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.agent.core.run.AgentExecutionPurpose;
import io.saasforge.agent.core.run.AgentRunStep;
import io.saasforge.agent.core.run.AgentRunStepType;
import io.saasforge.agent.core.run.AgentToolCall;
import io.saasforge.agent.core.run.AgentToolCallStatus;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.AgentRunStepRepository;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
import io.saasforge.agent.port.runtime.CapabilityApprovalRequired;
import io.saasforge.agent.port.runtime.CapabilityDispatchCommand;
import io.saasforge.agent.port.runtime.CapabilityDispatchResult;
import io.saasforge.agent.port.runtime.CapabilityExecuted;
import io.saasforge.agent.port.runtime.CapabilityGateway;
import io.saasforge.agent.port.runtime.CapabilityRejected;
import io.saasforge.agent.port.runtime.ExpectedCapabilityBinding;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/** Durable admission and receipt handling; the SDK owns the reasoning loop and pending state. */
public final class AgentNativeToolService {
    private final AgentSessionLeaseRepository leases;
    private final AgentCurrentSecurityContextResolver security;
    private final AgentReleaseRepository releases;
    private final AgentCapabilityRepository capabilities;
    private final AgentToolCallRepository tools;
    private final AgentRunStepRepository steps;
    private final AgentApprovalRepository approvals;
    private final AgentPayloadCodec payloadCodec;
    private final CapabilityGateway gateway;
    private final EffectiveAgentPolicyResolver policies;
    private final AgentRuntimeBudgetGuard budget;
    private final Supplier<Long> ids;
    private final Clock clock;

    public AgentNativeToolService(
            AgentSessionLeaseRepository leases,
            AgentCurrentSecurityContextResolver security,
            AgentReleaseRepository releases,
            AgentCapabilityRepository capabilities,
            AgentToolCallRepository tools,
            AgentRunStepRepository steps,
            AgentApprovalRepository approvals,
            AgentPayloadCodec payloadCodec,
            CapabilityGateway gateway,
            EffectiveAgentPolicyResolver policies,
            AgentRuntimeBudgetGuard budget,
            Supplier<Long> ids,
            Clock clock) {
        this.leases = Objects.requireNonNull(leases);
        this.security = Objects.requireNonNull(security);
        this.releases = Objects.requireNonNull(releases);
        this.capabilities = Objects.requireNonNull(capabilities);
        this.tools = Objects.requireNonNull(tools);
        this.steps = Objects.requireNonNull(steps);
        this.approvals = Objects.requireNonNull(approvals);
        this.payloadCodec = Objects.requireNonNull(payloadCodec);
        this.gateway = Objects.requireNonNull(gateway);
        this.policies = Objects.requireNonNull(policies);
        this.budget = Objects.requireNonNull(budget);
        this.ids = Objects.requireNonNull(ids);
        this.clock = Objects.requireNonNull(clock);
    }

    public List<AgentCapabilityVersion> boundCapabilities(AgentScopeInvocation invocation) {
        return leases.withActiveLease(
                invocation.lease(),
                () -> {
                    var current = requireIdentity(invocation);
                    AgentRelease release = requireRelease(invocation);
                    return release.capabilityBindings().stream()
                            .map(
                                    binding ->
                                            requireCapability(
                                                    invocation, release, binding.capabilityRef()))
                            .filter(
                                    capability ->
                                            capability.requiredPermissions().stream()
                                                    .allMatch(current::hasPermission))
                            .filter(
                                    capability ->
                                            capability
                                                    .allowedPrincipalTypes()
                                                    .contains(current.actor().actorType()))
                            .filter(
                                    capability ->
                                            capability
                                                    .allowedAuthenticationMethods()
                                                    .contains(current.authMethod()))
                            .toList();
                });
    }

    public CapabilityDispatchResult dispatch(
            AgentScopeInvocation invocation,
            String sdkId,
            AgentCapabilityRef ref,
            JsonNode arguments) {
        if (sdkId == null || !sdkId.matches("[!-~]{1,256}"))
            throw failure("AGENT_SDK_TOOL_ID_INVALID");
        JsonNode frozen = Objects.requireNonNull(arguments).deepCopy();
        Prepared prepared =
                leases.withActiveLease(
                        invocation.lease(), () -> prepare(invocation, sdkId, ref, frozen));
        CapabilityDispatchResult result;
        try {
            result = gateway.dispatch(prepared.command(), prepared.binding(), invocation);
        } catch (RuntimeException failure) {
            // Once admitted, an exception cannot establish that no external side effect occurred.
            markUnknown(invocation, prepared.tool().id());
            throw failure;
        }
        observe(invocation, prepared.tool(), result);
        return result;
    }

    public java.time.Duration remainingToolDuration(
            AgentScopeInvocation invocation, AgentCapabilityVersion capability) {
        return leases.withActiveLease(
                invocation.lease(),
                () -> {
                    requireIdentity(invocation);
                    var release = requireRelease(invocation);
                    var current = requireCapability(invocation, release, capability.ref());
                    var policy = policies.resolve(invocation.run().scope(), release, current);
                    budget.remaining(
                            invocation.run().scope(),
                            invocation.run().id(),
                            policy,
                            "native-tool-deadline");
                    Instant deadline =
                            invocation.run().createdAt().plusMillis(policy.maxWallClockMillis());
                    if (deadline.isAfter(invocation.run().deadlineAt()))
                        deadline = invocation.run().deadlineAt();
                    long millis =
                            Math.min(
                                    current.timeoutMillis(),
                                    java.time.Duration.between(clock.instant(), deadline)
                                            .toMillis());
                    if (millis <= 0) throw failure("AGENT_RUN_TIMEOUT");
                    return java.time.Duration.ofMillis(millis);
                });
    }

    public void markUncertain(AgentScopeInvocation invocation, String sdkId) {
        tools.findBySdkToolCallId(invocation.run().scope(), invocation.run().id(), sdkId)
                .ifPresent(tool -> markUnknown(invocation, tool.id()));
    }

    private Prepared prepare(
            AgentScopeInvocation invocation, String sdkId, AgentCapabilityRef ref, JsonNode args) {
        var current = requireIdentity(invocation);
        if (leases.directoryBlocked(invocation.lease())) throw failure("AGENT_DIRECTORY_DEPENDENCY_UNAVAILABLE");
        AgentRelease release = requireRelease(invocation);
        AgentCapabilityVersion capability = requireCapability(invocation, release, ref);
        var effective = policies.resolve(invocation.run().scope(), release, capability);
        budget.remaining(
                invocation.run().scope(), invocation.run().id(), effective, "native-admission");
        var scope = invocation.run().scope();
        if (tools.hasUncertainCall(scope, invocation.run().id()))
            throw failure("AGENT_TOOL_OUTCOME_UNKNOWN");
        AgentToolCall tool =
                tools.findBySdkToolCallId(scope, invocation.run().id(), sdkId).orElse(null);
        if (tool == null) {
            Instant now = clock.instant();
            Long toolId = ids.get();
            var step =
                    AgentRunStep.pending(
                                    ids.get(),
                                    scope,
                                    invocation.run().id(),
                                    steps.nextObservationNumber(scope, invocation.run().id()),
                                    AgentRunStepType.TOOL,
                                    "native-tool:" + toolId,
                                    now)
                            .start(now);
            var storedArgs =
                    payloadCodec.encode(
                            AgentPayloadContexts.toolArguments(scope, toolId), args);
            tool =
                    AgentToolCall.propose(
                                    toolId,
                                    scope,
                                    invocation.run().id(),
                                    step.id(),
                                    capability.id(),
                                    ref,
                                    storedArgs,
                                    new AgentPayloadDigest(storedArgs.digest()),
                                    now.plus(release.content().retentionPolicy().toolArguments()),
                                    effective.minimumRiskLevel(),
                                    effective.minimumApprovalMode(),
                                    "agent-tool:" + toolId,
                                    now)
                            .withSdkToolCallId(sdkId);
            steps.insert(step);
            tools.insert(tool);
        }
        if (!tool.capabilityVersionId().equals(capability.id())
                || !tool.capabilityRef().equals(ref)) throw failure("AGENT_TOOL_BINDING_MISMATCH");
        if (!clock.instant().isBefore(tool.argumentsRetentionExpiresAt())
                || tool.storedArguments().isRedacted())
            throw failure("AGENT_TOOL_ARGUMENT_EXPIRED");
        if (!tool.argumentFingerprint()
                .equals(
                        payloadCodec.fingerprint(
                                AgentPayloadContexts.toolArguments(scope, tool.id()),
                                args))) {
            throw failure("AGENT_TOOL_ARGUMENT_MISMATCH");
        }
        if (tool.status() == AgentToolCallStatus.EXECUTING
                || tool.status() == AgentToolCallStatus.UNKNOWN)
            throw failure("AGENT_TOOL_OUTCOME_UNKNOWN");
        if (tool.status() == AgentToolCallStatus.FAILED
                || tool.status() == AgentToolCallStatus.REJECTED
                || tool.status() == AgentToolCallStatus.EXPIRED
                || tool.status() == AgentToolCallStatus.CANCELLED) {
            throw failure("AGENT_TOOL_TERMINAL");
        }
        if (tool.status() == AgentToolCallStatus.SUCCEEDED
                && (!clock.instant().isBefore(tool.resultRetentionExpiresAt())
                        || tool.storedResult().isRedacted()))
            throw failure("AGENT_TOOL_RESULT_EXPIRED");
        tool = consumeApproved(invocation, tool, args);
        Instant expiresAt = tool.createdAt().plus(release.content().timingPolicy().approvalTtl());
        if (expiresAt.isAfter(invocation.run().deadlineAt()))
            expiresAt = invocation.run().deadlineAt();
        return new Prepared(
                tool,
                new CapabilityDispatchCommand(
                        current,
                        invocation.run().id(),
                        invocation.run().asyncJobId(),
                        tool.stepId(),
                        tool.id(),
                        release.id(),
                        ref.capabilityCode(),
                        ref.capabilityVersion(),
                        args,
                        expiresAt,
                        tool.idempotencyKey(),
                        invocation.run().executionPurpose()),
                new ExpectedCapabilityBinding(
                        ExpectedCapabilityBinding.AGENT_CAPABILITY_FAMILY,
                        1,
                        capability.scope().appId(),
                        capability.scope().tenantId(),
                        capability.capabilityId(),
                        capability.id(),
                        ref.capabilityCode(),
                        ref.capabilityVersion(),
                        capability.contentHash()));
    }

    private AgentToolCall consumeApproved(
            AgentScopeInvocation invocation, AgentToolCall tool, JsonNode args) {
        if (tool.status() != AgentToolCallStatus.WAITING_APPROVAL
                && tool.status() != AgentToolCallStatus.APPROVED) return tool;
        var approval =
                approvals
                        .findByIdForUpdate(tool.scope(), tool.approvalId())
                        .orElseThrow(() -> failure("AGENT_TOOL_APPROVAL_MISSING"));
        if (!approval.runId().equals(tool.runId())
                || !approval.stepId().equals(tool.stepId())
                || !approval.toolCallId().equals(tool.id())
                || !approval.asyncJobId().equals(invocation.run().asyncJobId())
                || !approval.frozenArgumentFingerprint()
                        .equals(
                                payloadCodec.fingerprint(
                                        AgentPayloadContexts.approvalFrozenArguments(
                                                tool.scope(), approval.id()),
                                        args))) {
            throw failure("AGENT_TOOL_APPROVAL_MISMATCH");
        }
        if (!clock.instant().isBefore(approval.expiresAt())
                || approval.storedFrozenArguments().isRedacted())
            throw failure("AGENT_APPROVAL_EXPIRED");
        if (approval.status() == AgentApprovalStatus.PENDING
                && tool.status() == AgentToolCallStatus.WAITING_APPROVAL) return tool;
        if (approval.status() == AgentApprovalStatus.CONSUMED
                && tool.status() == AgentToolCallStatus.APPROVED) return tool;
        if (approval.status() != AgentApprovalStatus.APPROVED
                || tool.status() != AgentToolCallStatus.WAITING_APPROVAL)
            throw failure("AGENT_APPROVAL_REJECTED");
        var consumed = approval.consume(clock.instant());
        var approved = tool.approve(clock.instant());
        if (!approvals.updateIfVersionMatches(consumed, approval.versionNo())
                || !tools.updateIfVersionMatches(approved, tool.versionNo())) {
            throw failure("AGENT_TOOL_RECEIPT_CONFLICT");
        }
        return approved;
    }

    private io.saasforge.security.SecurityContext requireIdentity(
            AgentScopeInvocation invocation) {
        var current = security.resolve(invocation.run().identitySnapshot());
        invocation.requireCurrentIdentity(current);
        return current;
    }

    private AgentRelease requireRelease(AgentScopeInvocation invocation) {
        var release =
                releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(metadataScope(invocation)), invocation.run().agentReleaseId())
                        .orElseThrow(() -> failure("AGENT_RELEASE_NOT_FOUND"));
        if (release.status() != AgentReleaseStatus.ACTIVE
                && !(release.status() == AgentReleaseStatus.STAGED
                        && invocation.run().executionPurpose() != AgentExecutionPurpose.PRODUCTION))
            throw failure("AGENT_RELEASE_NOT_ACTIVE");
        return release;
    }

    private AgentCapabilityVersion requireCapability(
            AgentScopeInvocation invocation, AgentRelease release, AgentCapabilityRef ref) {
        var binding =
                release.capabilityBindings().stream()
                        .filter(value -> value.capabilityRef().equals(ref))
                        .findFirst()
                        .orElseThrow(() -> failure("AGENT_TOOL_NOT_ALLOWED"));
        var capability =
                capabilities
                        .findVisibleVersionById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(metadataScope(invocation)), binding.capabilityVersionId())
                        .orElseThrow(() -> failure("AGENT_TOOL_BINDING_UNAVAILABLE"));
        if (!capability.ref().equals(ref)
                || capability.status() != AgentCapabilityVersionStatus.ACTIVE)
            throw failure("AGENT_TOOL_BINDING_UNAVAILABLE");
        return capability;
    }

    private static MetadataOwner metadataScope(AgentScopeInvocation invocation) {
        return MetadataOwner.tenant(
                invocation.run().scope().sourceAppId(), invocation.run().scope().tenantId());
    }

    private void markUnknown(AgentScopeInvocation invocation, Long toolId) {
        var tool = tools.findById(invocation.run().scope(), toolId).orElseThrow();
        if (tool.status() == AgentToolCallStatus.EXECUTING)
            tools.updateIfVersionMatches(
                    tool.markUnknown("AGENT_TOOL_OUTCOME_UNKNOWN", null, clock.instant()),
                    tool.versionNo());
    }

    private void observe(
            AgentScopeInvocation invocation, AgentToolCall tool, CapabilityDispatchResult result) {
        leases.withActiveLease(
                invocation.lease(),
                () -> {
                    var step = steps.findById(tool.scope(), tool.stepId()).orElseThrow();
                    if (step.status().isTerminal()) return null;
                    AgentRunStep next =
                            result instanceof CapabilityExecuted executed
                                    ? executed.budgetOverrun()
                                            ? step.fail(
                                                    "AGENT_USAGE_LIMIT_EXCEEDED", clock.instant())
                                            : step.succeed(clock.instant())
                                    : result instanceof CapabilityRejected rejected
                                            ? step.fail(rejected.policyCode(), clock.instant())
                                            : result instanceof CapabilityApprovalRequired
                                                            && step.status()
                                                                    == io.saasforge.agent.core.run
                                                                            .AgentRunStepStatus
                                                                            .RUNNING
                                                    ? step.waitForExternal(clock.instant())
                                                    : step;
                    if (next != step && !steps.updateIfVersionMatches(next, step.versionNo()))
                        throw failure("AGENT_TOOL_OBSERVATION_CONFLICT");
                    return null;
                });
    }

    private static AgentRuntimePolicyException failure(String code) {
        return new AgentRuntimePolicyException(code);
    }

    private record Prepared(
            AgentToolCall tool,
            CapabilityDispatchCommand command,
            ExpectedCapabilityBinding binding) {}
}

package io.saasforge.agent.application.runtime;


import io.saasforge.agent.core.approval.AgentApproval;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.budget.AgentUsageDelta;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.payload.AgentPayloadContexts;
import io.saasforge.agent.core.policy.AgentPolicyContent;
import io.saasforge.agent.core.run.AgentExecutionPurpose;
import io.saasforge.agent.core.run.AgentToolCall;
import io.saasforge.agent.core.run.AgentToolCallStatus;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.port.AgentMetrics;
import io.saasforge.agent.port.AgentTraceAttributes;
import io.saasforge.agent.port.AgentTracePort;
import io.saasforge.agent.port.AgentTraceScope;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
import io.saasforge.agent.port.runtime.CapabilityApprovalRequired;
import io.saasforge.agent.port.runtime.CapabilityDispatchCommand;
import io.saasforge.agent.port.runtime.CapabilityDispatchResult;
import io.saasforge.agent.port.runtime.CapabilityExecuted;
import io.saasforge.agent.port.runtime.CapabilityExecutionCommand;
import io.saasforge.agent.port.runtime.CapabilityExecutionAuthority;
import io.saasforge.agent.port.runtime.CapabilityExecutor;
import io.saasforge.agent.port.runtime.CapabilityGateway;
import io.saasforge.agent.port.runtime.CapabilityInProgress;
import io.saasforge.agent.port.runtime.CapabilityRejected;
import io.saasforge.agent.port.runtime.ExpectedCapabilityBinding;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

public final class DefaultCapabilityGateway implements CapabilityGateway {

    private static final String CAPABILITY_NOT_FOUND = "AGENT_CAPABILITY_NOT_FOUND";
    private static final String CAPABILITY_NOT_ACTIVE = "AGENT_CAPABILITY_NOT_ACTIVE";
    private static final String CAPABILITY_KIND_UNSUPPORTED = "AGENT_CAPABILITY_KIND_UNSUPPORTED";
    private static final String CAPABILITY_PERMISSION_DENIED = "AGENT_CAPABILITY_PERMISSION_DENIED";
    private static final String CAPABILITY_PRINCIPAL_DENIED = "AGENT_CAPABILITY_PRINCIPAL_DENIED";
    private static final String CAPABILITY_AUTH_DENIED = "AGENT_CAPABILITY_AUTH_DENIED";
    private static final String CAPABILITY_INPUT_TOO_LARGE = "AGENT_CAPABILITY_INPUT_TOO_LARGE";
    private static final String CAPABILITY_APPROVAL_UNAVAILABLE =
            "AGENT_CAPABILITY_APPROVAL_UNAVAILABLE";
    private static final String CAPABILITY_EXECUTOR_UNAVAILABLE =
            "AGENT_CAPABILITY_EXECUTOR_UNAVAILABLE";
    private static final String CAPABILITY_EXECUTOR_AMBIGUOUS =
            "AGENT_CAPABILITY_EXECUTOR_AMBIGUOUS";
    private static final String CAPABILITY_RESULT_MISMATCH = "AGENT_CAPABILITY_RESULT_MISMATCH";
    private static final String CAPABILITY_OUTPUT_TOO_LARGE = "AGENT_CAPABILITY_OUTPUT_TOO_LARGE";
    private static final String CAPABILITY_OUTPUT_DIGEST_MISMATCH =
            "AGENT_CAPABILITY_OUTPUT_DIGEST_MISMATCH";
    private static final String CAPABILITY_BINDING_MISMATCH = "AGENT_CAPABILITY_BINDING_MISMATCH";
    private static final String PREVIEW_WRITE_CAPABILITY_FORBIDDEN =
            "AGENT_PREVIEW_WRITE_CAPABILITY_FORBIDDEN";

    private final AgentSessionLeaseRepository leases;
    private final AgentCurrentSecurityContextResolver currentSecurity;
    private final AgentCapabilityRepository capabilities;
    private final List<CapabilityExecutor> executors;
    private final AgentToolCallRepository toolCalls;
    private final AgentPayloadCodec payloadPayloadCodec;
    private final AgentApprovalRepository approvals;
    private final Supplier<Long> idSupplier;
    private final TransactionOperations transactions;
    private final Clock clock;
    private final AgentMetrics metrics;
    private final AgentTracePort tracePort;
    private final EffectiveAgentPolicyResolver policies;
    private final AgentReleaseRepository releases;
    private final AgentRuntimeBudgetGuard budgetGuard;

    DefaultCapabilityGateway(
            AgentCapabilityRepository capabilities,
            List<CapabilityExecutor> executors
    ) {
        this(capabilities, executors, null, null, Clock.systemUTC());
    }

    public DefaultCapabilityGateway(
            AgentCapabilityRepository capabilities,
            List<CapabilityExecutor> executors,
            AgentToolCallRepository toolCalls,
            AgentPayloadCodec payloadPayloadCodec,
            Clock clock
    ) {
        this(
                capabilities,
                executors,
                toolCalls,
                payloadPayloadCodec,
                null,
                null,
                null,
                clock,
                AgentMetrics.noop(),
                AgentTracePort.noop()
        );
    }

    public DefaultCapabilityGateway(
            AgentCapabilityRepository capabilities,
            List<CapabilityExecutor> executors,
            AgentToolCallRepository toolCalls,
            AgentPayloadCodec payloadPayloadCodec,
            Clock clock,
            AgentMetrics metrics,
            AgentTracePort tracePort
    ) {
        this(
                capabilities,
                executors,
                toolCalls,
                payloadPayloadCodec,
                null,
                null,
                null,
                clock,
                metrics,
                tracePort
        );
    }

    public DefaultCapabilityGateway(
            AgentCapabilityRepository capabilities,
            List<CapabilityExecutor> executors,
            AgentToolCallRepository toolCalls,
            AgentPayloadCodec payloadPayloadCodec,
            AgentApprovalRepository approvals,
            Supplier<Long> idSupplier,
            Clock clock,
            AgentMetrics metrics,
            AgentTracePort tracePort
    ) {
        this(
                capabilities,
                executors,
                toolCalls,
                payloadPayloadCodec,
                approvals,
                idSupplier,
                null,
                clock,
                metrics,
                tracePort
        );
    }

    public DefaultCapabilityGateway(
            AgentCapabilityRepository capabilities,
            List<CapabilityExecutor> executors,
            AgentToolCallRepository toolCalls,
            AgentPayloadCodec payloadPayloadCodec,
            AgentApprovalRepository approvals,
            Supplier<Long> idSupplier,
            TransactionOperations transactions,
            Clock clock,
            AgentMetrics metrics,
            AgentTracePort tracePort
    ) {
        this(capabilities, executors, toolCalls, payloadPayloadCodec, approvals, idSupplier, transactions, clock,
                metrics, tracePort, null, null, null);
    }

    public DefaultCapabilityGateway(AgentCapabilityRepository capabilities, List<CapabilityExecutor> executors,
            AgentToolCallRepository toolCalls, AgentPayloadCodec payloadPayloadCodec,
            AgentApprovalRepository approvals, Supplier<Long> idSupplier, TransactionOperations transactions,
            Clock clock, AgentMetrics metrics, AgentTracePort tracePort, EffectiveAgentPolicyResolver policies,
            AgentReleaseRepository releases, AgentRuntimeBudgetGuard budgetGuard) {
        this(
                capabilities,
                executors,
                toolCalls,
                payloadPayloadCodec,
                approvals,
                idSupplier,
                transactions,
                clock,
                metrics,
                tracePort,
                policies,
                releases,
                budgetGuard,
                null,
                null);
    }

    public DefaultCapabilityGateway(
            AgentCapabilityRepository capabilities,
            List<CapabilityExecutor> executors,
            AgentToolCallRepository toolCalls,
            AgentPayloadCodec payloadPayloadCodec,
            AgentApprovalRepository approvals,
            Supplier<Long> idSupplier,
            TransactionOperations transactions,
            Clock clock,
            AgentMetrics metrics,
            AgentTracePort tracePort,
            EffectiveAgentPolicyResolver policies,
            AgentReleaseRepository releases,
            AgentRuntimeBudgetGuard budgetGuard,
            AgentSessionLeaseRepository leases,
            AgentCurrentSecurityContextResolver currentSecurity) {
        this.leases = leases;
        this.currentSecurity = currentSecurity;
        this.policies = policies;
        this.releases = releases;
        this.budgetGuard = budgetGuard;
        this.capabilities = Objects.requireNonNull(capabilities, "capabilities must not be null");
        this.executors =
                AgentContracts.copyList(executors == null ? List.of() : executors, "executors");
        this.toolCalls = toolCalls;
        this.payloadPayloadCodec = payloadPayloadCodec;
        this.approvals = approvals;
        this.idSupplier = idSupplier;
        this.transactions = transactions;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.metrics = Objects.requireNonNull(metrics, "metrics must not be null");
        this.tracePort = Objects.requireNonNull(tracePort, "tracePort must not be null");
        if ((toolCalls == null) != (payloadPayloadCodec == null)) {
            throw new IllegalArgumentException(
                    "toolCalls and payloadPayloadCodec must be provided together");
        }
        if ((approvals == null) != (idSupplier == null)) {
            throw new IllegalArgumentException(
                    "approvals and idSupplier must be provided together");
        }
        if (approvals != null && !persistsToolCalls()) {
            throw new IllegalArgumentException(
                    "approval gating requires toolCalls and payloadPayloadCodec");
        }
    }

    @Override
    public CapabilityDispatchResult dispatch(CapabilityDispatchCommand command) {
        Objects.requireNonNull(command, "command");
        return observedDispatch(command, () -> dispatchChecked(command, null));
    }

    @Override
    public CapabilityDispatchResult dispatch(
            CapabilityDispatchCommand command, ExpectedCapabilityBinding expected) {
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(expected, "expected");
        return observedDispatch(command, () -> dispatchChecked(command, expected));
    }

    @Override
    public CapabilityDispatchResult dispatch(
            CapabilityDispatchCommand command,
            ExpectedCapabilityBinding expected,
            AgentScopeInvocation invocation) {
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(expected, "expected");
        Objects.requireNonNull(invocation, "invocation");
        return observedDispatch(
                command, () -> dispatchNativeChecked(command, expected, invocation));
    }

    private CapabilityDispatchResult observedDispatch(
            CapabilityDispatchCommand command, Supplier<CapabilityDispatchResult> action) {
        Instant startedAt = clock.instant();
        AgentTraceScope traceScope = tracePort.start("tool.call", traceAttributes(command));
        try {
            CapabilityDispatchResult result = action.get();
            recordTelemetry(command, result, startedAt, traceScope);
            return result;
        } catch (RuntimeException failure) {
            metrics.recordToolCall(command.capabilityCode(), "failure", elapsedSince(startedAt));
            traceScope.fail("AGENT_CAPABILITY_GATEWAY_FAILURE");
            throw failure;
        } finally {
            traceScope.close();
        }
    }

    private CapabilityDispatchResult dispatchNativeChecked(
            CapabilityDispatchCommand command,
            ExpectedCapabilityBinding expected,
            AgentScopeInvocation invocation) {
        if (leases == null || currentSecurity == null || budgetGuard == null) {
            throw new AgentRuntimePolicyException("AGENT_NATIVE_TOOL_GATEWAY_UNAVAILABLE");
        }
        DispatchAdmission admission =
                leases.withActiveLease(
                        invocation.lease(),
                        () -> {
                            SecurityContext current =
                                    currentSecurity.resolve(invocation.run().identitySnapshot());
                            invocation.requireCurrentIdentity(current);
                            if (!invocation.run().id().equals(command.runId())
                                    || !invocation.run().asyncJobId().equals(command.asyncJobId())
                                    || !invocation
                                            .run()
                                            .agentReleaseId()
                                            .equals(command.agentReleaseId())
                                    || !runtimeScope(current)
                                            .equals(runtimeScope(command.context()))) {
                                throw new AgentRuntimePolicyException(
                                        "AGENT_TOOL_INVOCATION_MISMATCH");
                            }
                            if (leases.directoryBlocked(invocation.lease())) {
                                return DispatchAdmission.result(reject(command, "AGENT_DIRECTORY_DEPENDENCY_UNAVAILABLE"));
                            }
                            CapabilityDispatchCommand fresh =
                                    new CapabilityDispatchCommand(
                                            current,
                                            command.runId(),
                                            command.asyncJobId(),
                                            command.stepId(),
                                            command.toolCallId(),
                                            command.agentReleaseId(),
                                            command.capabilityCode(),
                                            command.capabilityVersion(),
                                            command.proposedArguments(),
                                            command.approvalExpiresAt(),
                                            command.idempotencyKey(),
                                            invocation.run().executionPurpose());
                            return prepareDispatch(fresh, Objects.requireNonNull(expected));
                        });
        // The short fenced admission commits before any network or side effect begins.
        return execute(admission, invocation, null);
    }

    private CapabilityDispatchResult dispatchChecked(
            CapabilityDispatchCommand command, ExpectedCapabilityBinding expected) {
        return execute(prepareDispatch(command, expected), null, null);
    }

    public CapabilityDispatchResult dispatchExternal(CapabilityDispatchCommand command, CapabilityExecutionAuthority authority) {
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(authority, "authority");
        return observedDispatch(command, () -> execute(prepareDispatch(command, null), null, authority));
    }

    private record DispatchAdmission(
            CapabilityDispatchCommand command,
            AgentCapabilityVersion capability,
            CapabilityExecutor executor,
            CapabilityDispatchResult result) {
        static DispatchAdmission result(CapabilityDispatchResult result) {
            return new DispatchAdmission(null, null, null, result);
        }
    }

    private DispatchAdmission prepareDispatch(
            CapabilityDispatchCommand requiredCommand, ExpectedCapabilityBinding expected) {
        AgentCapabilityRef ref = AgentCapabilityRef.of(
                requiredCommand.capabilityCode(),
                requiredCommand.capabilityVersion()
        );
        AgentCapabilityVersion capability = capabilities.findVisibleVersionByRef(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(metadataScope(requiredCommand.context())),
                        ref
                )
                .orElse(null);
        if (capability == null) {
            return DispatchAdmission.result(reject(requiredCommand, CAPABILITY_NOT_FOUND));
        }
        if (expected != null && !matchesExpectedBinding(requiredCommand, ref, capability, expected)) {
            return DispatchAdmission.result(bindingMismatch(requiredCommand));
        }
        if (requiredCommand.executionPurpose() == AgentExecutionPurpose.PREVIEW
                && capability.riskLevel() != AgentCapabilityRiskLevel.READ_ONLY) {
            return DispatchAdmission.result(
                    reject(requiredCommand, PREVIEW_WRITE_CAPABILITY_FORBIDDEN));
        }
        String policyFailure = policyFailure(requiredCommand, capability);
        if (policyFailure != null) {
            return DispatchAdmission.result(reject(requiredCommand, policyFailure));
        }
        AgentPolicyContent effective = null;
        if (policies != null) {
            var release = releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(metadataScope(requiredCommand.context())), requiredCommand.agentReleaseId())
                    .orElseThrow(() -> new AgentRuntimePolicyException("AGENT_RELEASE_NOT_FOUND"));
            if (release.capabilityBindings().stream().noneMatch(binding -> binding.capabilityVersionId().equals(capability.id())
                    && binding.capabilityRef().equals(capability.ref()))) {
                return DispatchAdmission.result(reject(requiredCommand, "AGENT_TOOL_NOT_ALLOWED"));
            }
            effective = policies.resolve(runtimeScope(requiredCommand.context()), release, capability);
            if (!effective.executionEnabled()) {
                return DispatchAdmission.result(
                        reject(requiredCommand, "AGENT_EXECUTION_DISABLED"));
            }
        }
        if (persistsToolCalls()) {
            CapabilityDispatchResult admitted =
                    admittedResult(requiredCommand, requireToolCall(requiredCommand), effective);
            if (admitted != null) {
                return DispatchAdmission.result(admitted);
            }
        }
        AgentApprovalMode approvalMode = effective == null ? capability.minimumApprovalMode() : effective.minimumApprovalMode();
        var riskLevel = effective == null ? capability.riskLevel() : effective.minimumRiskLevel();
        CapabilityDispatchResult approvalBoundary = approvalBoundary(requiredCommand, capability, approvalMode, riskLevel);
        if (approvalBoundary != null) {
            return DispatchAdmission.result(approvalBoundary);
        }
        List<CapabilityExecutor> matchedExecutors = executors.stream()
                .filter(executor -> executor.executionTarget() == capability.executionTarget())
                .filter(executor -> executor.supports(capability))
                .toList();
        if (matchedExecutors.isEmpty()) {
            return DispatchAdmission.result(
                    reject(requiredCommand, CAPABILITY_EXECUTOR_UNAVAILABLE));
        }
        if (matchedExecutors.size() > 1) {
            return DispatchAdmission.result(reject(requiredCommand, CAPABILITY_EXECUTOR_AMBIGUOUS));
        }

        if (budgetGuard != null) {
            var dispatchPolicy = effective;
            CapabilityDispatchResult admitted =
                    transactions.execute(
                            status -> {
                                budgetGuard.lockRun(
                                        runtimeScope(requiredCommand.context()),
                                        requiredCommand.runId());
                                AgentToolCall current = requireToolCall(requiredCommand);
                                CapabilityDispatchResult existing =
                                        admittedResult(requiredCommand, current, dispatchPolicy);
                                if (existing != null) return existing;
                                try {
                                    budgetGuard.reserveToolInTransaction(
                                            runtimeScope(requiredCommand.context()),
                                            requiredCommand.runId(),
                                            requiredCommand.toolCallId(),
                                            dispatchPolicy);
                                } catch (AgentRuntimePolicyException failure) {
                                    if ("AGENT_TOOL_OUTCOME_UNKNOWN".equals(failure.getMessage())) {
                                        return new CapabilityRejected(
                                                requiredCommand.toolCallId(),
                                                failure.getMessage(),
                                                failure.getMessage());
                                    }
                                    // Policy rejection occurs before reservation writes. Handle it
                                    // inside this
                                    // transaction so nested TransactionTemplate cannot mark the
                                    // root rollback-only.
                                    return reject(requiredCommand, failure.getMessage());
                                }
                                ensureExecutingToolCall(requiredCommand, current);
                                return null;
                            });
            if (admitted != null) return DispatchAdmission.result(admitted);
        } else if (persistsToolCalls()) {
            ensureExecutingToolCall(requiredCommand, requireToolCall(requiredCommand));
        }
        return new DispatchAdmission(
                requiredCommand, capability, matchedExecutors.getFirst(), null);
    }

    private CapabilityDispatchResult execute(DispatchAdmission admission, AgentScopeInvocation invocation, CapabilityExecutionAuthority authority) {
        if (admission.result() != null) return admission.result();
        CapabilityDispatchCommand requiredCommand = admission.command();
        AgentCapabilityVersion capability = admission.capability();
        CapabilityDispatchResult result =
                Objects.requireNonNull(
                        admission
                                .executor()
                                .execute(
                                        new CapabilityExecutionCommand(
                                                requiredCommand.context(),
                                                capability,
                                                requiredCommand.runId(),
                                                requiredCommand.stepId(),
                                                requiredCommand.toolCallId(),
                                                requiredCommand.agentReleaseId(),
                                                requiredCommand.proposedArguments(),
                                                requiredCommand.idempotencyKey(), invocation, authority)),
                        "capability executor result must not be null");
        String resultFailure = resultFailure(requiredCommand, capability, result);
        if (resultFailure != null) {
            return reject(requiredCommand, resultFailure);
        }
        return persistResultForRunnerAcceptance(requiredCommand, result);
    }

    private CapabilityDispatchResult admittedResult(
            CapabilityDispatchCommand command,
            AgentToolCall current,
            AgentPolicyContent effective) {
        if (current.status() == AgentToolCallStatus.SUCCEEDED && current.storedResult() != null) {
            return new CapabilityExecuted(
                    current.id(),
                    payloadPayloadCodec.decode(
                            AgentPayloadContexts.toolResult(
                                    runtimeScope(command.context()), current.id()),
                            current.storedResult()),
                    current.resultFingerprint().digest(),
                    new AgentUsageDelta(Map.of()),
                    current.sdkToolCallId() != null
                            && budgetGuard != null
                            && effective != null
                            && budgetGuard.exceedsBudget(
                                    current.scope(), current.runId(), effective));
        }
        if (current.status() == AgentToolCallStatus.EXECUTING) {
            return new CapabilityInProgress(current.id());
        }
        if (current.status() == AgentToolCallStatus.UNKNOWN) {
            return new CapabilityRejected(
                    current.id(), "AGENT_TOOL_OUTCOME_UNKNOWN", "AGENT_TOOL_OUTCOME_UNKNOWN");
        }
        return null;
    }

    private static boolean matchesExpectedBinding(
            CapabilityDispatchCommand command,
            AgentCapabilityRef requestedRef,
            AgentCapabilityVersion capability,
            ExpectedCapabilityBinding expected
    ) {
        MetadataOwner capabilityScope = capability.scope();
        AgentCapabilityRef selectedRef = capability.ref();
        return ExpectedCapabilityBinding.AGENT_CAPABILITY_FAMILY.equals(expected.family())
                && expected.bindingVersion() == ExpectedCapabilityBinding.AGENT_CAPABILITY_BINDING_VERSION
                && Objects.equals(expected.appId(), capabilityScope.appId())
                && Objects.equals(expected.tenantId(), capabilityScope.tenantId())
                && Objects.equals(expected.capabilityId(), capability.capabilityId())
                && Objects.equals(expected.capabilityVersionId(), capability.id())
                && Objects.equals(expected.capabilityCode(), selectedRef.capabilityCode())
                && expected.capabilityVersion() == selectedRef.capabilityVersion()
                && Objects.equals(expected.contentHash(), capability.contentHash())
                && Objects.equals(capabilityScope.appId(), command.context().appId())
                && (capabilityScope.tenantId() == null || Objects.equals(capabilityScope.tenantId(), command.context().tenantId()))
                && Objects.equals(selectedRef, requestedRef);
    }

    private void recordTelemetry(
            CapabilityDispatchCommand command,
            CapabilityDispatchResult result,
            Instant startedAt,
            AgentTraceScope traceScope
    ) {
        if (result instanceof CapabilityExecuted) {
            metrics.recordToolCall(command.capabilityCode(), "success", elapsedSince(startedAt));
            traceScope.succeed();
            return;
        }
        if (result instanceof CapabilityRejected rejected) {
            metrics.recordToolCall(command.capabilityCode(), "rejected", elapsedSince(startedAt));
            traceScope.fail(rejected.policyCode());
            return;
        }
        if (result instanceof CapabilityInProgress) {
            metrics.recordToolCall(
                    command.capabilityCode(), "in_progress", elapsedSince(startedAt));
            traceScope.succeed();
            return;
        }
        if (result instanceof CapabilityApprovalRequired) {
            metrics.recordToolCall(
                    command.capabilityCode(), "approval_required", elapsedSince(startedAt));
            traceScope.succeed();
        }
    }

    private Duration elapsedSince(Instant startedAt) {
        return Duration.between(startedAt, clock.instant());
    }

    private static AgentTraceAttributes traceAttributes(CapabilityDispatchCommand command) {
        return new AgentTraceAttributes(
                command.context().appId(),
                command.context().tenantId(),
                command.context().traceId(),
                command.runId().toString(),
                null,
                null,
                null,
                command.capabilityCode(),
                null
        );
    }

    private static MetadataOwner metadataScope(SecurityContext context) {
        return MetadataOwner.tenant(context.appId(), context.tenantId());
    }

    private static String policyFailure(
            CapabilityDispatchCommand command,
            AgentCapabilityVersion capability
    ) {
        if (capability.status() != AgentCapabilityVersionStatus.ACTIVE) {
            return CAPABILITY_NOT_ACTIVE;
        }
        if (capability.kind() != AgentCapabilityKind.TOOL) {
            return CAPABILITY_KIND_UNSUPPORTED;
        }
        if (!hasRequiredPermissions(command.context(), capability)) {
            return CAPABILITY_PERMISSION_DENIED;
        }
        PrincipalType principalType = command.context().actor().actorType();
        if (!capability.allowedPrincipalTypes().contains(principalType)) {
            return CAPABILITY_PRINCIPAL_DENIED;
        }
        AuthenticationMethod authMethod = command.context().authMethod();
        if (!capability.allowedAuthenticationMethods().contains(authMethod)) {
            return CAPABILITY_AUTH_DENIED;
        }
        if (AgentCanonicalJson.canonicalBytes(command.proposedArguments()).length > capability.maxInputBytes()) {
            return CAPABILITY_INPUT_TOO_LARGE;
        }
        return null;
    }

    private CapabilityDispatchResult approvalBoundary(
            CapabilityDispatchCommand command,
            AgentCapabilityVersion capability,
            AgentApprovalMode approvalMode,
            AgentCapabilityRiskLevel riskLevel
    ) {
        if (approvalMode == AgentApprovalMode.NONE) {
            return null;
        }
        if (!persistsApprovalBoundary()) {
            return reject(command, CAPABILITY_APPROVAL_UNAVAILABLE);
        }
        if (transactions == null) {
            return createApprovalBoundary(command, capability, approvalMode, riskLevel);
        }
        return transactions.execute(status -> createApprovalBoundary(command, capability, approvalMode, riskLevel));
    }

    private CapabilityDispatchResult createApprovalBoundary(
            CapabilityDispatchCommand command,
            AgentCapabilityVersion capability,
            AgentApprovalMode approvalMode,
            AgentCapabilityRiskLevel riskLevel
    ) {
        AgentRuntimeScope scope = runtimeScope(command.context());
        AgentToolCall current = requireToolCall(command);
        if (current.status() == AgentToolCallStatus.APPROVED) {
            if (policies != null) {
                AgentApproval approval = approvals.findById(scope, current.approvalId()).orElseThrow();
                if (approval.mode().tightestWith(approvalMode) != approval.mode()
                        || approval.riskLevel().tightestWith(riskLevel) != approval.riskLevel()) {
                    return reject(command, "AGENT_APPROVAL_POLICY_CHANGED");
                }
            }
            return null;
        }
        if (current.status() == AgentToolCallStatus.WAITING_APPROVAL && current.approvalId() != null) {
            AgentApproval approval =
                    approvals
                            .findById(scope, current.approvalId())
                            .orElseThrow(
                                    () ->
                                            new IllegalStateException(
                                                    "agent approval not found for waiting tool"
                                                        + " call"));
            return new CapabilityApprovalRequired(current.id(), approval.id(), approval.expiresAt());
        }
        if (current.status() != AgentToolCallStatus.PROPOSED) {
            throw new IllegalStateException(
                    "approval required capability cannot dispatch from " + current.status());
        }
        Long approvalId = idSupplier.get();
        AgentStoredPayload storedFrozenArguments = payloadPayloadCodec.encode(
                AgentPayloadContexts.approvalFrozenArguments(scope, approvalId),
                command.proposedArguments()
        );
        AgentPayloadDigest frozenArgumentFingerprint = new AgentPayloadDigest(storedFrozenArguments.digest()
        );
        AgentApproval approval = AgentApproval.create(
                approvalId,
                scope,
                command.runId(),
                command.stepId(),
                command.toolCallId(),
                command.asyncJobId(),
                approvalMode,
                riskLevel,
                storedFrozenArguments,
                frozenArgumentFingerprint,
                command.approvalExpiresAt(),
                clock.instant()
        );
        AgentToolCall waiting = current.waitForApproval(approval.id(), clock.instant());
        approvals.insert(approval);
        updateToolCall(waiting, current.versionNo());
        return new CapabilityApprovalRequired(command.toolCallId(), approval.id(), approval.expiresAt());
    }

    private static boolean hasRequiredPermissions(SecurityContext context, AgentCapabilityVersion capability) {
        return capability.requiredPermissions().stream().allMatch(context::hasPermission);
    }

    private static String resultFailure(
            CapabilityDispatchCommand command,
            AgentCapabilityVersion capability,
            CapabilityDispatchResult result
    ) {
        if (!Objects.equals(resultToolCallId(result), command.toolCallId())) {
            return CAPABILITY_RESULT_MISMATCH;
        }
        if (result instanceof CapabilityExecuted executed) {
            if (AgentCanonicalJson.canonicalBytes(executed.output()).length > capability.maxOutputBytes()) {
                return CAPABILITY_OUTPUT_TOO_LARGE;
            }
            if (!AgentCanonicalJson.sha256Hex(executed.output()).equals(executed.outputDigest())) {
                return CAPABILITY_OUTPUT_DIGEST_MISMATCH;
            }
        }
        return null;
    }

    private static Long resultToolCallId(CapabilityDispatchResult result) {
        if (result instanceof CapabilityExecuted executed) {
            return executed.toolCallId();
        }
        if (result instanceof CapabilityApprovalRequired approvalRequired) {
            return approvalRequired.toolCallId();
        }
        if (result instanceof CapabilityRejected rejected) {
            return rejected.toolCallId();
        }
        if (result instanceof CapabilityInProgress inProgress) {
            return inProgress.toolCallId();
        }
        throw new IllegalStateException(
                "unsupported capability result type: " + result.getClass().getName());
    }

    private CapabilityDispatchResult persistResultForRunnerAcceptance(
            CapabilityDispatchCommand command,
            CapabilityDispatchResult result
    ) {
        if (!persistsToolCalls()) {
            return result;
        }
        if (result instanceof CapabilityExecuted executed) {
            return persistExecuted(command, executed);
        }
        if (result instanceof CapabilityRejected rejected) {
            persistRejected(command, rejected.policyCode());
        }
        return result;
    }

    private CapabilityExecuted persistExecuted(
            CapabilityDispatchCommand command,
            CapabilityExecuted executed
    ) {
        if (transactions != null && budgetGuard != null) {
            return transactions.execute(
                    status -> {
                        budgetGuard.lockRun(runtimeScope(command.context()), command.runId());
                        return persistExecutedInTransaction(command, executed);
                    });
        }
        return persistExecutedInTransaction(command, executed);
    }

    private CapabilityExecuted persistExecutedInTransaction(
            CapabilityDispatchCommand command, CapabilityExecuted executed) {
        AgentToolCall executing = ensureExecutingToolCall(command, requireToolCall(command));
        boolean overrun = executed.budgetOverrun();
        if (executing.sdkToolCallId() != null && budgetGuard != null) {
            budgetGuard.recordNativeToolUsage(
                    executing.scope(), executing.runId(), executing.id(), executed.usage());
            var release =
                    releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(metadataScope(command.context())), command.agentReleaseId())
                            .orElseThrow();
            var capability =
                    capabilities
                            .findVisibleVersionById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(metadataScope(command.context())),
                                    executing.capabilityVersionId())
                            .orElseThrow();
            overrun |=
                    budgetGuard.exceedsBudget(
                            executing.scope(),
                            executing.runId(),
                            policies.resolve(executing.scope(), release, capability));
        }
        AgentStoredPayload storedResult = payloadPayloadCodec.encode(
                AgentPayloadContexts.toolResult(runtimeScope(command.context()), command.toolCallId()),
                executed.output()
        );
        AgentPayloadDigest resultFingerprint = new AgentPayloadDigest(storedResult.digest()
        );
        AgentToolCall succeeded = executing.succeed(
                storedResult,
                resultFingerprint,
                executing.argumentsRetentionExpiresAt(),
                clock.instant()
        );
        updateToolCall(succeeded, executing.versionNo());
        return new CapabilityExecuted(
                executed.toolCallId(),
                executed.output(),
                resultFingerprint.digest(),
                executed.usage(),
                overrun);
    }

    private AgentToolCall ensureExecutingToolCall(
            CapabilityDispatchCommand command,
            AgentToolCall current
    ) {
        if (current.status() == AgentToolCallStatus.EXECUTING) {
            return current;
        }
        if (current.status() != AgentToolCallStatus.PROPOSED && current.status() != AgentToolCallStatus.APPROVED) {
            throw new IllegalStateException(
                    "agent tool call cannot be executed from " + current.status());
        }
        AgentToolCall executing = current.startExecution(command.idempotencyKey(), clock.instant());
        updateToolCall(executing, current.versionNo());
        return executing;
    }

    private void persistRejected(CapabilityDispatchCommand command, String policyCode) {
        if (!persistsToolCalls()) {
            return;
        }
        AgentToolCall current = requireToolCall(command);
        if (current.status() == AgentToolCallStatus.FAILED || current.status() == AgentToolCallStatus.REJECTED) {
            if (!policyCode.equals(current.safeErrorCode())) {
                throw new IllegalStateException(
                        "agent tool call terminal error does not match capability rejection");
            }
            return;
        }
        AgentToolCall executing = ensureExecutingToolCall(command, current);
        AgentToolCall failed = executing.fail(policyCode, null, clock.instant());
        updateToolCall(failed, executing.versionNo());
    }

    private AgentToolCall requireToolCall(CapabilityDispatchCommand command) {
        return toolCalls
                .findById(runtimeScope(command.context()), command.toolCallId())
                .filter(toolCall -> toolCall.runId().equals(command.runId()))
                .filter(toolCall -> toolCall.stepId().equals(command.stepId()))
                .orElseThrow(
                        () ->
                                new IllegalStateException(
                                        "agent tool call not found for capability dispatch"));
    }

    private void updateToolCall(AgentToolCall next, long expectedVersionNo) {
        if (!toolCalls.updateIfVersionMatches(next, expectedVersionNo)) {
            throw new IllegalStateException("agent tool call update lost the persistence race");
        }
    }

    private boolean persistsToolCalls() {
        return toolCalls != null;
    }

    private boolean persistsApprovalBoundary() {
        return approvals != null;
    }

    private static AgentRuntimeScope runtimeScope(SecurityContext context) {
        return new AgentRuntimeScope(context.tenantId(), context.appId());
    }

    private CapabilityRejected reject(CapabilityDispatchCommand command, String policyCode) {
        persistRejected(command, policyCode);
        return new CapabilityRejected(command.toolCallId(), policyCode, policyCode);
    }

    private static CapabilityRejected bindingMismatch(CapabilityDispatchCommand command) {
        return new CapabilityRejected(command.toolCallId(), CAPABILITY_BINDING_MISMATCH, CAPABILITY_BINDING_MISMATCH);
    }
}

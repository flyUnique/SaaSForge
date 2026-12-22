package io.saasforge.agent.adapter.agentscope;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.adapter.agentscope.tool.AgentScopeCapabilityTool;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.AgentNativeOutputMapper;
import io.saasforge.agent.application.runtime.AgentRunHostService;
import io.saasforge.agent.application.runtime.AgentRunResultAcceptanceService;
import io.saasforge.agent.application.runtime.AgentRuntimePolicyException;
import io.saasforge.agent.core.approval.AgentApprovalStatus;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.run.AgentToolCallStatus;
import io.saasforge.agent.core.run.AgentTurnSuspension;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.port.execution.AgentExecutionCommand;
import io.saasforge.agent.port.execution.AgentExecutionPort;
import io.saasforge.agent.port.execution.AgentExecutionResult;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
import io.saasforge.agent.port.runtime.AgentTurnCompletionRepository;
import io.saasforge.agent.port.runtime.AgentTurnSuspensionRepository;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;

import io.agentscope.core.message.GenerateReason;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.util.MessageUtils;

import org.springframework.dao.TransientDataAccessException;

import reactor.core.publisher.Mono;

import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Sole runtime host. AgentScope owns the reasoning/tool loop and persisted conversation. */
public final class AgentScopeRuntimeAdapter implements AgentExecutionPort {
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();

    private record Key(AgentRuntimeScope scope, Long run) {}

    private final ConcurrentHashMap<Key, AgentScopeExecutionSupervisor> active =
            new ConcurrentHashMap<>();
    private final AgentRunHostService host;
    private final AgentScopeExecutionSession.Factory sessions;
    private final AgentRunResultAcceptanceService acceptance;
    private final AgentTurnCompletionRepository completions;
    private final AgentTurnSuspensionRepository suspensions;
    private final AgentSessionLeaseRepository leases;
    private final AgentRunRepository runs;
    private final AgentToolCallRepository tools;
    private final AgentApprovalRepository approvals;
    private final AgentNativeOutputMapper receipts;
    private final Clock clock;

    public AgentScopeRuntimeAdapter(
            AgentRunHostService host,
            AgentScopeExecutionSession.Factory sessions,
            AgentRunResultAcceptanceService acceptance,
            AgentTurnCompletionRepository completions,
            AgentTurnSuspensionRepository suspensions,
            AgentSessionLeaseRepository leases,
            AgentRunRepository runs,
            AgentToolCallRepository tools,
            AgentApprovalRepository approvals,
            AgentNativeOutputMapper receipts,
            Clock clock) {
        this.host = host;
        this.sessions = sessions;
        this.acceptance = acceptance;
        this.completions = completions;
        this.suspensions = suspensions;
        this.leases = leases;
        this.runs = runs;
        this.tools = tools;
        this.approvals = approvals;
        this.receipts = receipts;
        this.clock = clock;
    }

    @Override
    public AgentExecutionResult execute(AgentExecutionCommand command) {
        var admission = host.admit(command);
        if (admission.outcome() != null) return admission.outcome();
        var invocation = admission.invocation();
        boolean completed = false;
        var key = new Key(command.scope(), command.runId());
        var supervisor = new AgentScopeExecutionSupervisor(invocation, runs, leases, clock);
        try (supervisor) {
            active.put(key, supervisor);
            var saved = completions.findCompleted(invocation);
            if (saved.isPresent()) {
                completed = true;
                acceptance.accept(invocation, saved.orElseThrow().turnId());
                return outcome(invocation);
            }
            var suspended = suspensions.findSuspended(invocation).orElse(null);
            if (invocation.run().status() != AgentRunStatus.QUEUED && suspended == null)
                throw new AgentRuntimePolicyException("AGENT_RUNTIME_OUTCOME_UNKNOWN");
            if (suspended != null) {
                var last = receipts.latest(command.scope(), command.runId());
                if (last == null
                        || !last.observationId().equals(suspended.modelObservationId())
                        || !receipts.current(
                                command.scope(),
                                command.runId(),
                                last.observationId(),
                                last.invocationId(),
                                last.attemptNo()))
                    throw new AgentRuntimePolicyException("AGENT_RUNTIME_OUTCOME_UNKNOWN");
                if (!approvalsReady(invocation, suspended.pendingToolIds())) {
                    return host.outcome(host.waitForApproval(invocation, suspensions));
                }
            }
            invocation = host.start(invocation);
            var runningInvocation = invocation;
            var opening =
                    Mono.fromCallable(() -> sessions.open(runningInvocation, suspended == null))
                            .doOnDiscard(
                                    AgentScopeExecutionSession.class,
                                    AgentScopeExecutionSession::close);
            try (var session = supervisor.await(opening)) {
                Mono<List<Msg>> inputs =
                        suspended == null
                                ? Mono.just(session.input())
                                : Mono.fromSupplier(
                                        () -> {
                                            verifySuspendedTools(session, runningInvocation, suspended);
                                            // An empty input resumes directly at acting.
                                            return List.of();
                                        });
                var answer =
                        supervisor.await(
                                inputs.flatMap(
                                        messages ->
                                                session.harness()
                                                        .prepareCall(messages, session.context())
                                                        .stream()
                                                        .singleOrEmpty()));
                if (answer == null)
                    throw new AgentRuntimePolicyException("AGENT_NATIVE_RESULT_MISSING");
                var receipt = receipts.latest(command.scope(), command.runId());
                if (receipt == null
                        || !receipts.current(
                                command.scope(),
                                command.runId(),
                                receipt.observationId(),
                                receipt.invocationId(),
                                receipt.attemptNo()))
                    throw new AgentRuntimePolicyException("AGENT_NATIVE_OBSERVATION_MISSING");
                if (answer.getGenerateReason() == GenerateReason.TOOL_SUSPENDED) {
                    var pending = pendingIds(invocation);
                    session.store()
                            .commitSuspended(
                                    receipt.observationId(),
                                    pending,
                                    () ->
                                            session.harness()
                                                    .getDelegate()
                                                    .saveAgentState(session.context()));
                    return host.outcome(host.waitForApproval(invocation, suspensions));
                }
                if (answer.getGenerateReason() != GenerateReason.MODEL_STOP
                        && answer.getGenerateReason() != GenerateReason.STRUCTURED_OUTPUT)
                    throw new AgentRuntimePolicyException("AGENT_NATIVE_TURN_INCOMPLETE");
                var content =
                        session.structuredOutput()
                                ? AgentScopeStructuredOutput.decode(answer.getTextContent())
                                : JSON.createObjectNode().put("text", answer.getTextContent());
                var completion =
                        session.store()
                                .commitCompleted(
                                        UUID.randomUUID().toString(),
                                        receipt.observationId(),
                                        content,
                                        () ->
                                                session.harness()
                                                        .getDelegate()
                                                        .saveAgentState(session.context()));
                completed = true;
                acceptance.accept(invocation, completion.turnId());
                return outcome(invocation);
            }
        } catch (RuntimeException failure) {
            var persisted = runs.findById(command.scope(), command.runId()).orElseThrow();
            if (AgentRunHostService.terminal(persisted.status())) return host.outcome(persisted);
            if (persisted.status() == AgentRunStatus.CANCEL_REQUESTED)
                return host.outcome(
                        host.cancel(command.scope(), command.runId(), "AGENT_RUN_CANCELLED"));
            if (!persisted.deadlineAt().isAfter(clock.instant())
                    || "AGENT_RUN_TIMEOUT".equals(failure.getMessage()))
                return host.outcome(
                        host.expire(command.scope(), command.runId(), "AGENT_RUN_TIMEOUT"));
            if (completed && failure instanceof TransientDataAccessException)
                return new AgentExecutionResult.RetryableFailure(
                        command.runId(), "AGENT_RESULT_ACCEPTANCE_RETRY");
            try {
                leases.requireActive(invocation.lease());
            } catch (RuntimeException lost) {
                if (leases.isInvalidated(invocation.lease().key()))
                    return host.outcome(
                            host.fail(
                                    command.scope(),
                                    command.runId(),
                                    "AGENT_SESSION_SOURCE_UNAVAILABLE"));
                return new AgentExecutionResult.RetryableFailure(
                        command.runId(), "AGENT_SESSION_CONFLICT");
            }
            String reported =
                    failure instanceof AgentRuntimePolicyException
                            ? failure.getMessage()
                            : failure
                                            instanceof
                                            io.saasforge.error.ApplicationException application
                                    ? application.errorCode()
                                    : null;
            var code =
                    reported != null && reported.matches("AGENT_[A-Z0-9_]{1,93}")
                            ? reported
                            : "AGENT_NATIVE_EXECUTION_FAILED";
            return host.outcome(host.failOwned(invocation, code));
        } finally {
            active.remove(key, supervisor);
            try {
                leases.release(invocation.lease());
            } catch (RuntimeException unavailable) {
                // Ownership is time-bounded. Cleanup cannot replace a committed canonical result
                // or turn an ambiguous dispatched attempt into a fresh provider call.
                org.slf4j.LoggerFactory.getLogger(AgentScopeRuntimeAdapter.class)
                        .warn(
                                "Agent lease cleanup deferred to expiry: {}",
                                unavailable.getClass().getSimpleName());
            }
        }
    }

    private AgentExecutionResult outcome(AgentScopeInvocation invocation) {
        return host.outcome(
                runs.findById(invocation.run().scope(), invocation.run().id()).orElseThrow());
    }

    private Set<String> pendingIds(AgentScopeInvocation invocation) {
        if (tools.hasUncertainCall(invocation.run().scope(), invocation.run().id()))
            throw new AgentRuntimePolicyException("AGENT_TOOL_OUTCOME_UNKNOWN");
        var pending = tools.findPendingByRunId(invocation.run().scope(), invocation.run().id());
        Set<String> ids = new HashSet<>();
        for (var tool : pending) {
            if (tool.sdkToolCallId() == null
                    || tool.approvalId() == null
                    || (tool.status() != AgentToolCallStatus.WAITING_APPROVAL
                            && tool.status() != AgentToolCallStatus.APPROVED))
                throw new AgentRuntimePolicyException("AGENT_TOOL_EXECUTION_STOPPED");
            ids.add(tool.sdkToolCallId());
        }
        if (ids.isEmpty()) throw new AgentRuntimePolicyException("AGENT_TOOL_EXECUTION_STOPPED");
        approvalsReady(invocation, ids);
        return Set.copyOf(ids);
    }

    private boolean approvalsReady(AgentScopeInvocation invocation, Set<String> ids) {
        boolean ready = true;
        for (String id : ids) {
            var tool =
                    tools.findBySdkToolCallId(invocation.run().scope(), invocation.run().id(), id)
                            .orElseThrow();
            if (tool.status() == AgentToolCallStatus.SUCCEEDED) continue;
            if (tool.status() == AgentToolCallStatus.EXECUTING
                    || tool.status() == AgentToolCallStatus.UNKNOWN)
                throw new AgentRuntimePolicyException("AGENT_TOOL_OUTCOME_UNKNOWN");
            if (tool.approvalId() == null
                    || (tool.status() != AgentToolCallStatus.WAITING_APPROVAL
                            && tool.status() != AgentToolCallStatus.APPROVED))
                throw new AgentRuntimePolicyException("AGENT_APPROVAL_INVALID");
            var approval =
                    approvals.findById(invocation.run().scope(), tool.approvalId()).orElseThrow();
            if (!approval.runId().equals(invocation.run().id())
                    || !approval.toolCallId().equals(tool.id())
                    || !approval.expiresAt().isAfter(clock.instant()))
                throw new AgentRuntimePolicyException("AGENT_APPROVAL_EXPIRED");
            if (approval.status() == AgentApprovalStatus.PENDING) ready = false;
            else if (approval.status() != AgentApprovalStatus.APPROVED)
                throw new AgentRuntimePolicyException("AGENT_APPROVAL_REJECTED");
        }
        return ready;
    }

    private void verifySuspendedTools(
            AgentScopeExecutionSession session,
            AgentScopeInvocation invocation,
            AgentTurnSuspension suspension) {
        var key = invocation.lease().key();
        var state = session.store()
                .get(key.userKey(), key.sessionKey(), "agent_state", AgentState.class)
                .orElseThrow(() -> new AgentRuntimePolicyException("AGENT_SUSPENSION_STATE_MISMATCH"));
        var delegate = session.harness().getDelegate();
        var pending = MessageUtils.extractPendingToolCalls(state.getContext(), delegate.getName());
        if (pending.size() != suspension.pendingToolIds().size()
                || !MessageUtils.pendingToolUseIds(state.getContext()).equals(suspension.pendingToolIds())
                || pending.stream().anyMatch(ToolUseBlock::hasMalformedArguments)) {
            throw new AgentRuntimePolicyException("AGENT_SUSPENSION_STATE_MISMATCH");
        }
        for (var block : pending) {
            if (!(delegate.getToolkit().getTool(block.getName()) instanceof AgentScopeCapabilityTool)) {
                throw new AgentRuntimePolicyException("AGENT_TOOL_BINDING_MISMATCH");
            }
        }
    }

    @Override
    public void cancel(AgentRuntimeScope scope, Long runId) {
        host.cancel(scope, runId, "AGENT_RUN_CANCELLED");
        var supervisor = active.get(new Key(scope, runId));
        if (supervisor != null) supervisor.stop("AGENT_RUN_CANCELLED");
    }
}

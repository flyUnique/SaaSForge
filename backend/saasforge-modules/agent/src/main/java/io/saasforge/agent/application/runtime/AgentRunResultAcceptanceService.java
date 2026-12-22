package io.saasforge.agent.application.runtime;

import tools.jackson.databind.node.JsonNodeFactory;
import io.saasforge.agent.application.telemetry.AgentRunTelemetry;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import io.saasforge.agent.core.payload.AgentPayloadContexts;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.agent.core.run.AgentExecutionPurpose;
import io.saasforge.agent.core.run.AgentRunEvent;
import io.saasforge.agent.core.run.AgentRunEventTypes;
import io.saasforge.agent.core.run.AgentRunResult;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.run.AgentRunStepStatus;
import io.saasforge.agent.core.run.AgentRunStepType;
import io.saasforge.agent.core.run.AgentTurnCompletion;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.core.thread.AgentMessage;
import io.saasforge.agent.core.thread.AgentMessageRole;
import io.saasforge.agent.port.context.AgentAcceptedOutput;
import io.saasforge.agent.port.context.AgentOutputAcceptancePort;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.governance.AgentBudgetRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.AgentFinalResponsePolicy;
import io.saasforge.agent.port.runtime.AgentFinalResponseReferencePolicy;
import io.saasforge.agent.port.runtime.AgentMessageRepository;
import io.saasforge.agent.port.runtime.AgentRunEventRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentRunResultRepository;
import io.saasforge.agent.port.runtime.AgentRunStepRepository;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
import io.saasforge.agent.port.runtime.AgentTurnCompletionRepository;
import io.saasforge.security.PrincipalType;

import java.time.Clock;
import java.util.List;
import java.util.function.Supplier;

/** Final output acceptance only. Model/tool iteration and history belong to the native SDK. */
public final class AgentRunResultAcceptanceService {
    private final AgentRunRepository runs;
    private final AgentThreadRepository threads;
    private final AgentMessageRepository messages;
    private final AgentRunResultRepository results;
    private final AgentTurnCompletionRepository completions;
    private final AgentRunStepRepository steps;
    private final AgentReleaseRepository releases;
    private final AgentCurrentSecurityContextResolver identities;
    private final EffectiveAgentPolicyResolver policies;
    private final AgentFinalResponseValidator validator;
    private final AgentPayloadCodec payloadCodec;
    private final List<AgentOutputAcceptancePort> hooks;
    private final AgentBudgetRepository budgets;
    private final AgentToolCallRepository tools;
    private final AgentApprovalRepository approvals;
    private final AgentRunEventRepository events;
    private final Supplier<Long> ids;
    private final Clock clock;
    private final AgentRunTelemetry telemetry;

    public AgentRunResultAcceptanceService(
            AgentRunRepository runs,
            AgentThreadRepository threads,
            AgentMessageRepository messages,
            AgentRunResultRepository results,
            AgentTurnCompletionRepository completions,
            AgentRunStepRepository steps,
            AgentReleaseRepository releases,
            AgentCurrentSecurityContextResolver identities,
            EffectiveAgentPolicyResolver policies,
            AgentFinalResponseValidator validator,
            AgentPayloadCodec payloadCodec,
            List<AgentOutputAcceptancePort> hooks,
            AgentBudgetRepository budgets,
            AgentToolCallRepository tools,
            AgentApprovalRepository approvals,
            AgentRunEventRepository events,
            Supplier<Long> ids,
            Clock clock,
            AgentRunTelemetry telemetry) {
        this.telemetry = java.util.Objects.requireNonNull(telemetry);
        this.runs = runs;
        this.threads = threads;
        this.messages = messages;
        this.results = results;
        this.completions = completions;
        this.steps = steps;
        this.releases = releases;
        this.identities = identities;
        this.policies = policies;
        this.validator = validator;
        this.payloadCodec = payloadCodec;
        this.hooks = List.copyOf(hooks);
        this.budgets = budgets;
        this.tools = tools;
        this.approvals = approvals;
        this.events = events;
        this.ids = ids;
        this.clock = clock;
    }

    public AgentRunResult accept(AgentScopeInvocation invocation, String turnId) {
        invocation.requireCurrentIdentity(identities.resolve(invocation.run().identitySnapshot()));
        var prior = results.findByRunId(invocation.run().scope(), invocation.run().id());
        if (prior.isPresent()) return sameTurn(prior.get(), turnId);
        return completions.withCompleted(
                invocation, completion -> acceptLocked(invocation, turnId, completion));
    }

    private AgentRunResult acceptLocked(
            AgentScopeInvocation invocation, String turnId, AgentTurnCompletion completion) {
        if (!turnId.equals(completion.turnId())) throw mismatch();
        var scope = invocation.run().scope();
        var run = runs.findByIdForUpdate(scope, invocation.run().id()).orElseThrow();
        var prior = results.findByRunId(scope, run.id());
        if (prior.isPresent()) {
            var accepted = sameTurn(prior.get(), turnId);
            if (!accepted.finalDigest().equals(completion.finalDigest())) throw mismatch();
            return accepted;
        }
        invocation.requireCurrentIdentity(identities.resolve(run.identitySnapshot()));
        var now = clock.instant();
        if (run.status() != AgentRunStatus.RUNNING || !run.deadlineAt().isAfter(now))
            throw new AgentRuntimePolicyException("AGENT_RESULT_RUN_NOT_ACTIVE");
        var step = steps.findById(scope, completion.modelObservationId()).orElseThrow();
        if (!step.runId().equals(run.id())
                || step.type() != AgentRunStepType.MODEL
                || step.status() != AgentRunStepStatus.SUCCEEDED)
            throw new AgentRuntimePolicyException("AGENT_RESULT_MODEL_NOT_COMPLETED");
        if (steps.listByRunId(scope, run.id(), step.stepNo(), 500).stream()
                .anyMatch(s -> s.type() == AgentRunStepType.MODEL))
            throw new AgentRuntimePolicyException("AGENT_RESULT_MODEL_STALE");
        var release =
                releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(
                                        scope.sourceAppId(), scope.tenantId())),
                                run.agentReleaseId())
                        .orElseThrow();
        if (release.status() != AgentReleaseStatus.ACTIVE
                && !(release.status() == AgentReleaseStatus.STAGED
                        && run.executionPurpose() != AgentExecutionPurpose.PRODUCTION))
            throw new AgentRuntimePolicyException("AGENT_RELEASE_NOT_EXECUTABLE");
        var policy = policies.resolve(scope, release, null);
        if (!policy.executionEnabled()
                || !run.createdAt().plusMillis(policy.maxWallClockMillis()).isAfter(now))
            throw new AgentRuntimePolicyException("AGENT_RUNTIME_POLICY_DENIED");
        var validated =
                validator.validate(
                        new AgentFinalResponsePolicy(
                                AgentCanonicalJson.canonicalString(
                                        release.content().outputSchema()),
                                policy.maxOutputBytes(),
                                release.content().outputMessageClassification(),
                                AgentFinalResponseReferencePolicy.INLINE_ONLY,
                                AgentCanonicalJson.sha256Hex(release.content().outputSchema())),
                        completion.finalContent());
        if (!validated.outputDigest().equals(completion.finalDigest())) throw mismatch();
        var thread = threads.findByIdForUpdate(scope, run.threadId()).orElseThrow();
        var sequence =
                threads.advanceMessageSequence(
                                scope,
                                thread.id(),
                                thread.versionNo(),
                                thread.lastMessageSequence(),
                                now)
                        .orElseThrow();
        Long messageId = ids.get();
        var payload =
                payloadCodec.encode(
                        AgentPayloadContexts.messageContent(scope, messageId),
                        completion.finalContent());
        var expiry = now.plus(release.content().retentionPolicy().messageContent());
        if (completion.expiresAt().isBefore(expiry)) expiry = completion.expiresAt();
        if (!expiry.isAfter(now)) throw new AgentRuntimePolicyException("AGENT_RESULT_EXPIRED");
        var message =
                AgentMessage.create(
                        messageId,
                        scope,
                        run.threadId(),
                        run.id(),
                        sequence.messageSequence(),
                        AgentMessageRole.ASSISTANT,
                        release.content().outputMessageClassification(),
                        payload,
                        new AgentPayloadDigest(payload.digest()),
                        "Agent answer",
                        expiry,
                        PrincipalType.SYSTEM,
                        null,
                        now);
        var acceptedOutput =
                new AgentAcceptedOutput(
                        run, step.id(), messageId, completion.finalContent(), expiry);
        hooks.forEach(hook -> hook.accept(acceptedOutput));
        messages.insert(message);
        var accepted =
                results.insert(
                        new AgentRunResult(
                                ids.get(),
                                scope,
                                run.id(),
                                messageId,
                                step.id(),
                                completion.sessionId(),
                                completion.stateRevision(),
                                turnId,
                                completion.finalDigest(),
                                now,
                                PrincipalType.SYSTEM,
                                null,
                                run.asyncJobId()));
        steps.cancelAllActiveForRun(scope, run.id(), now);
        tools.terminalizeAllActiveForRun(scope, run.id(), now, "AGENT_RUN_SUCCEEDED");
        budgets.releaseAllReservedForRun(scope, run.id(), now);
        approvals.cancelAllPendingForRun(scope, run.id(), now);
        var body =
                JsonNodeFactory.instance
                        .objectNode()
                        .put("runId", run.id().toString())
                        .put("finalMessageId", messageId.toString())
                        .put("modelObservationId", step.id().toString())
                        .put("observationId", step.id().toString())
                        .put("finalDigest", completion.finalDigest())
                        .put("resultId", accepted.id().toString())
                        .put("turnId", turnId);
        // This terminal projection references the accepted canonical message; it does not copy
        // answer text.
        var complete =
                new AgentRunEvent(
                        ids.get(),
                        scope,
                        run.id(),
                        run.lastEventSequence() + 1,
                        "ANSWER_COMPLETE",
                        body,
                        now);
        var succeeded =
                new AgentRunEvent(
                        ids.get(),
                        scope,
                        run.id(),
                        run.lastEventSequence() + 2,
                        AgentRunEventTypes.RUN_SUCCEEDED,
                        body,
                        now);
        events.appendAll(List.of(complete, succeeded));
        var acceptedAt = clock.instant();
        if (!run.deadlineAt().isAfter(acceptedAt)
                || !expiry.isAfter(acceptedAt)
                || !run.createdAt().plusMillis(policy.maxWallClockMillis()).isAfter(acceptedAt))
            throw new AgentRuntimePolicyException("AGENT_RESULT_EXPIRED");
        var terminal = run.succeed(null, now).withLastEventSequence(succeeded.sequence());
        if (!runs.updateIfVersionMatches(terminal, run.versionNo()))
            throw new IllegalStateException("AGENT_RESULT_RUN_CONFLICT");
        telemetry.transition(
                terminal, AgentRunEventTypes.RUN_SUCCEEDED, null);
        return accepted;
    }

    private static AgentRunResult sameTurn(AgentRunResult result, String turnId) {
        if (!result.turnId().equals(turnId)) throw mismatch();
        return result;
    }

    private static IllegalStateException mismatch() {
        return new IllegalStateException("AGENT_RESULT_IDENTITY_MISMATCH");
    }
}

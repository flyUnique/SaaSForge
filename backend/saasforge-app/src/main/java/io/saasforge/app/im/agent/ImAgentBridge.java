package io.saasforge.app.im.agent;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.AgentRunSubmissionService;
import io.saasforge.agent.application.SubmitAgentRunCommand;
import io.saasforge.agent.application.query.AgentRuntimeViews;
import io.saasforge.agent.application.runtime.AgentRunCancellationService;
import io.saasforge.agent.application.security.AgentRunIdentitySnapshotFactory;
import io.saasforge.agent.application.thread.AgentThreadCommands;
import io.saasforge.agent.application.thread.AgentThreadService;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.payload.AgentPayloadContexts;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.thread.AgentMessageRole;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.runtime.AgentMessageRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentRunResultRepository;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.im.application.ImAccess;
import io.saasforge.im.application.ImSubmissionGuard;
import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImAgentState;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImDispatch;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImExecutionIdentity;
import io.saasforge.im.core.ImMessageRole;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.port.ImAgentPort;
import io.saasforge.im.port.ImIdentityPort;
import io.saasforge.im.port.ImMessageRepository;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;

/**
 * Registers actual Agent rows while the IM submission fence is held; external preflight precedes
 * the fence.
 */
public final class ImAgentBridge implements ImAgentPort {
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();
    private final ImIdentityPort identities;
    private final ImApplicationPolicy policy;
    private final ImSubmissionGuard guard;
    private final TransactionOperations agentTransactions;
    private final AgentThreadService threadService;
    private final AgentRunSubmissionService submissions;
    private final AgentRunCancellationService cancellations;
    private final AgentThreadRepository threads;
    private final AgentRunRepository runs;
    private final AgentRunResultRepository results;
    private final AgentMessageRepository messages;
    private final ImMessageRepository inputs;
    private final AgentPayloadCodec payloads;
    private final ImAccess access;
    private final BiFunction<ImScope, Long, ImDispatch> associations;
    private final Clock clock;
    private final BiConsumer<ImScope, Long> scheduleCard;

    @FunctionalInterface
    public interface CitationProjection {
        ImContent project(
                AgentRun run, Long modelStep, Long messageId, String outputDigest, ImContent text);
    }

    private final CitationProjection citations;

    @FunctionalInterface
    public interface ResultAuthorization {
        void authorize(SecurityContext context, AgentRun run, Long modelStep);
    }

    private final ResultAuthorization resultAuthorization;

    public ImAgentBridge(
            ImIdentityPort identities,
            ImApplicationPolicy policy,
            ImSubmissionGuard guard,
            TransactionOperations agentTransactions,
            AgentThreadService threadService,
            AgentRunSubmissionService submissions,
            AgentRunCancellationService cancellations,
            AgentThreadRepository threads,
            AgentRunRepository runs,
            AgentRunResultRepository results,
            AgentMessageRepository messages,
            ImMessageRepository inputs,
            AgentPayloadCodec payloads,
            ImAccess access,
            BiFunction<ImScope, Long, ImDispatch> associations,
            Clock clock) {
        this(
                identities,
                policy,
                guard,
                agentTransactions,
                threadService,
                submissions,
                cancellations,
                threads,
                runs,
                results,
                messages,
                inputs,
                payloads,
                access,
                associations,
                clock,
                (r, s, m, d, c) -> c,
                (c, r, s) -> {},
                (scope, dispatch) -> {});
    }

    public ImAgentBridge(
            ImIdentityPort identities,
            ImApplicationPolicy policy,
            ImSubmissionGuard guard,
            TransactionOperations agentTransactions,
            AgentThreadService threadService,
            AgentRunSubmissionService submissions,
            AgentRunCancellationService cancellations,
            AgentThreadRepository threads,
            AgentRunRepository runs,
            AgentRunResultRepository results,
            AgentMessageRepository messages,
            ImMessageRepository inputs,
            AgentPayloadCodec payloads,
            ImAccess access,
            BiFunction<ImScope, Long, ImDispatch> associations,
            Clock clock,
            CitationProjection citations,
            ResultAuthorization resultAuthorization,
            BiConsumer<ImScope, Long> scheduleCard) {
        this.resultAuthorization = resultAuthorization;
        this.citations = citations;
        this.identities = identities;
        this.policy = policy;
        this.guard = guard;
        this.agentTransactions = agentTransactions;
        this.threadService = threadService;
        this.submissions = submissions;
        this.cancellations = cancellations;
        this.threads = threads;
        this.runs = runs;
        this.results = results;
        this.messages = messages;
        this.inputs = inputs;
        this.payloads = payloads;
        this.access = access;
        this.associations = associations;
        this.clock = clock;
        this.scheduleCard = scheduleCard;
    }

    @Override
    public Run submit(Submission request) {
        SecurityContext context = identities.validate(request.identity());
        request.identity().matches(ImActor.from(context));
        policy.requireSend(context);
        ImRules.require(
                request.scope().equals(ImActor.from(context).scope())
                        && request.senderId().equals(context.actor().actorId()),
                "IM_SUBMISSION_MISMATCH");
        // Only DB metadata, JSON storage and durable Agent/AsyncJob registration occur in the
        // callback.
        return guard.register(
                request,
                agentTransactions,
                () -> {
                    // The guard has acquired conversation/dispatch locks. Resolve the exact
                    // identity again
                    // here; current IAM admission is part of the joining database registration
                    // boundary.
                    var fresh = identities.validate(request.identity());
                    request.identity().matches(ImActor.from(fresh));
                    policy.requireSend(fresh);
                    var thread =
                            threadService.create(
                                    fresh,
                                    new AgentThreadCommands.CreateThread(
                                            request.definitionId(),
                                            request.alias(),
                                            threadKey(
                                                    request.conversationId(), request.senderId())));
                    ImRules.require(
                            request.threadId() == null
                                    || request.threadId().equals(thread.threadId()),
                            "IM_THREAD_MISMATCH");
                    var accepted = submissions.submit(command(fresh, thread, request));
                    scheduleCard.accept(request.scope(), request.dispatchId());
                    return new Run(
                            accepted.threadId(),
                            accepted.runId(),
                            state(accepted.status()),
                            null,
                            null);
                });
    }

    @Override
    public Optional<Run> findByExecutionKey(ImScope scope, String executionKey) {
        ImRules.require(
                executionKey != null && executionKey.matches("im:[1-9][0-9]{0,18}"),
                "IM_EXECUTION_KEY_INVALID");
        Long messageId;
        try {
            messageId = Long.valueOf(executionKey.substring(3));
        } catch (NumberFormatException failure) {
            throw new ImException("IM_EXECUTION_KEY_INVALID");
        }
        var input = inputs.findMessage(scope, messageId);
        if (input == null) {
            return Optional.empty();
        }
        ImRules.require(
                input.role() == ImMessageRole.USER && input.senderId() != null,
                "IM_EXECUTION_KEY_INVALID");
        var runtimeScope = runtime(scope);
        return threads.findByCreatorAndIdempotencyKey(
                        runtimeScope,
                        PrincipalType.SYS_USER,
                        input.senderId(),
                        threadKey(input.conversationId(), input.senderId()))
                .flatMap(
                        thread ->
                                runs.findByThreadAndIdempotencyKey(
                                        runtimeScope, thread.id(), executionKey))
                .map(this::view);
    }

    @Override
    public Run status(ImScope scope, Long runId) {
        return view(
                runs.findById(runtime(scope), runId)
                        .orElseThrow(() -> new ImException("IM_AGENT_RUN_NOT_FOUND")));
    }

    @Override
    public void authorizeResult(SecurityContext context, ImScope scope, Long runId) {
        var run =
                runs.findById(runtime(scope), runId)
                        .orElseThrow(() -> new ImException("IM_AGENT_RESULT_UNAVAILABLE"));
        var result = acceptedResult(run);
        resultAuthorization.authorize(context, run, result.modelObservationId());
    }

    @Override
    public void cancel(ImScope scope, ImExecutionIdentity identity, Long runId) {
        SecurityContext current = identities.validate(identity);
        identity.matches(ImActor.from(current));
        policy.require(current, "im:message:cancel");
        ImRules.require(scope.equals(identity.scope()), "IM_IDENTITY_MISMATCH");
        ImDispatch dispatch = associations.apply(scope, runId);
        ImRules.require(
                dispatch != null
                        && dispatch.cancelRequested()
                        && identity.principalId().equals(dispatch.cancelRequestedBy())
                        && identity.sessionId().equals(dispatch.cancelSessionId()),
                "IM_CANCELLATION_DENIED");
        var actor = ImActor.from(current);
        access.member(actor, dispatch.conversationId());
        if (!dispatch.requestedBy().equals(actor.principalId())) {
            access.requireHandler(current, actor, dispatch.conversationId());
        }
        cancellations.request(current, runId, "im-cancel:" + dispatch.id());
    }

    private SubmitAgentRunCommand command(
            SecurityContext context, AgentRuntimeViews.ThreadView thread, Submission request) {
        JsonNode content = JSON.valueToTree(request.content());
        var identity = new AgentRunIdentitySnapshotFactory().snapshot(context);
        var hash =
                JSON.createObjectNode()
                        .put("tenantId", context.tenantId())
                        .put("sourceAppId", context.appId())
                        .put("threadId", thread.threadId())
                        .put("agentDefinitionId", thread.agentDefinitionId())
                        .put("agentReleaseId", thread.agentReleaseId())
                        .put("principalType", context.actor().actorType().name())
                        .put("principalId", context.actor().actorId())
                        .put("authenticationMethod", context.authMethod().name())
                        .put("idempotencyKey", request.executionKey());
        hash.set("content", content);
        var now = clock.instant();
        return new SubmitAgentRunCommand(
                runtime(request.scope()),
                thread.threadId(),
                thread.agentDefinitionId(),
                thread.agentReleaseId(),
                context.actor().actorType(),
                context.actor().actorId(),
                context.authMethod(),
                context.sessionId(),
                context.appCode(),
                context.appContext().appName(),
                context.appContext().appVersion(),
                context.traceId(),
                Map.of("source", "IM", "imMessageId", request.messageId().toString()),
                identity.roleDigest(),
                identity.permissionDigest(),
                identity.dataScopeDigest(),
                identity.orgContextDigest(),
                request.executionKey(),
                AgentCanonicalJson.sha256Hex(hash),
                content,
                thread.inputMessageClassification(),
                "IM_USER_MESSAGE",
                now.plus(thread.messageRetention()),
                now.plus(thread.runDeadline()));
    }

    private Run view(AgentRun run) {
        ImAgentState state = state(run.status());
        if (run.status() != AgentRunStatus.SUCCEEDED) {
            return new Run(run.threadId(), run.id(), state, null, null);
        }
        try {
            return canonicalResult(run);
        } catch (ImException unavailable) {
            return new Run(
                    run.threadId(), run.id(), ImAgentState.FAILED, null, null, unavailable.code());
        }
    }

    private Run canonicalResult(AgentRun run) {
        var result = acceptedResult(run);
        Long id = result.finalMessageId();
        var message =
                messages.findById(run.scope(), id)
                        .filter(
                                row ->
                                        row.threadId().equals(run.threadId())
                                                && run.id().equals(row.runId())
                                                && row.role() == AgentMessageRole.ASSISTANT)
                        .orElseThrow(() -> new ImException("IM_AGENT_RESULT_UNAVAILABLE"));
        ImRules.require(
                !message.storedContent().isRedacted()
                        && message.retentionExpiresAt().isAfter(clock.instant()),
                "IM_AGENT_RESULT_UNAVAILABLE");
        JsonNode content =
                payloads.decode(AgentPayloadContexts.messageContent(run.scope(), message.id()), message.storedContent());
        ImRules.require(
                AgentCanonicalJson.sha256Hex(content).equals(result.finalDigest()),
                "IM_AGENT_RESULT_UNAVAILABLE");
        String text =
                content.isTextual()
                        ? content.asText()
                        : content.path("text").isTextual()
                                ? content.path("text").asText()
                                : content.toString();
        ImRules.require(!text.isBlank() && text.length() <= 32000, "IM_AGENT_RESULT_UNSUPPORTED");
        return new Run(
                run.threadId(),
                run.id(),
                ImAgentState.SUCCEEDED,
                "agent-message:" + id,
                citations.project(
                        run,
                        result.modelObservationId(),
                        id,
                        AgentCanonicalJson.sha256Hex(content),
                        ImContent.text(text)));
    }

    private io.saasforge.agent.core.run.AgentRunResult acceptedResult(AgentRun run) {
        ImRules.require(run.status() == AgentRunStatus.SUCCEEDED, "IM_AGENT_RESULT_UNAVAILABLE");
        return results.findByRunId(run.scope(), run.id())
                .filter(
                        result ->
                                result.scope().equals(run.scope())
                                        && result.runId().equals(run.id())
                                        && result.asyncJobId().equals(run.asyncJobId()))
                .orElseThrow(() -> new ImException("IM_AGENT_RESULT_UNAVAILABLE"));
    }

    private static AgentRuntimeScope runtime(ImScope scope) {
        return new AgentRuntimeScope(scope.tenantId(), scope.sourceAppId());
    }

    private static String threadKey(Long conversationId, Long senderId) {
        return "im-thread:" + conversationId + ":" + senderId;
    }

    private static ImAgentState state(AgentRunStatus status) {
        return switch (status) {
            case QUEUED, RUNNING -> ImAgentState.RUNNING;
            case WAITING_APPROVAL -> ImAgentState.WAITING_APPROVAL;
            case CANCEL_REQUESTED -> ImAgentState.CANCEL_REQUESTED;
            case SUCCEEDED -> ImAgentState.SUCCEEDED;
            case CANCELLED -> ImAgentState.CANCELLED;
            case FAILED, EXPIRED -> ImAgentState.FAILED;
        };
    }
}

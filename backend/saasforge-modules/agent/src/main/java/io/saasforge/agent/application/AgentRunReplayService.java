package io.saasforge.agent.application;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.application.query.AgentRuntimeQueryService;
import io.saasforge.agent.application.query.AgentRuntimeViews;
import io.saasforge.agent.application.security.AgentRunIdentitySnapshotFactory;
import io.saasforge.agent.application.thread.AgentThreadService;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.idempotency.AgentIdempotencyConflictException;
import io.saasforge.agent.core.run.AgentRunReplay;
import io.saasforge.agent.core.run.AgentRunReplayMode;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.port.runtime.AgentRunReplayRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

public final class AgentRunReplayService {

    private static final Set<AgentRunStatus> TERMINAL = Set.of(
            AgentRunStatus.CANCELLED, AgentRunStatus.SUCCEEDED, AgentRunStatus.FAILED, AgentRunStatus.EXPIRED);
    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    private final AgentRuntimeQueryService queries;
    private final AgentThreadService threads;
    private final AgentRunSubmissionService submissions;
    private final AgentRunReplayRepository replays;
    private final TransactionOperations transactions;
    private final Supplier<Long> idSupplier;
    private final Clock clock;
    private final AgentRunIdentitySnapshotFactory identitySnapshots = new AgentRunIdentitySnapshotFactory();

    public AgentRunReplayService(
            AgentRuntimeQueryService queries,
            AgentThreadService threads,
            AgentRunSubmissionService submissions,
            AgentRunReplayRepository replays,
            TransactionOperations transactions,
            Supplier<Long> idSupplier,
            Clock clock
    ) {
        this.queries = Objects.requireNonNull(queries, "queries must not be null");
        this.threads = Objects.requireNonNull(threads, "threads must not be null");
        this.submissions = Objects.requireNonNull(submissions, "submissions must not be null");
        this.replays = Objects.requireNonNull(replays, "replays must not be null");
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public AgentRunReplayResult replay(SecurityContext context, Long sourceRunId, AgentRunReplayCommand command) {
        return transactions.execute(status -> replayInTransaction(
                Objects.requireNonNull(context, "context must not be null"),
                Objects.requireNonNull(sourceRunId, "sourceRunId must not be null"),
                Objects.requireNonNull(command, "command must not be null")
        ));
    }

    public List<AgentRunReplay> list(SecurityContext context, Long runId) {
        var run = queries.getRunSummary(context, runId);
        return replays.findByRun(scope(context), run.runId());
    }

    public Optional<AgentRunReplay> findReceipt(SecurityContext context, Long sourceRunId, String idempotencyKey) {
        String key = AgentContracts.requireNonBlank(idempotencyKey, "idempotencyKey");
        var source = queries.getRunSummary(context, sourceRunId);
        return replays.findBySourceAndIdempotencyKey(scope(context), source.runId(), key)
                .filter(replay -> requestedBy(context, replay));
    }

    private static boolean requestedBy(SecurityContext context, AgentRunReplay replay) {
        return replay.requestedByType() == context.actor().actorType()
                && replay.requestedById().equals(context.actor().actorId());
    }

    private AgentRunReplayResult replayInTransaction(
            SecurityContext context,
            Long sourceRunId,
            AgentRunReplayCommand command
    ) {
        AgentRuntimeScope scope = scope(context);
        AgentRuntimeViews.RunSummary source = queries.getRunSummary(context, sourceRunId);
        JsonNode content = command.content();
        AgentRunReplayMode mode = content == null ? AgentRunReplayMode.REPLAY : AgentRunReplayMode.FORK;
        AgentRunReplay existing = replays.findBySourceAndIdempotencyKey(scope, sourceRunId, command.idempotencyKey())
                .orElse(null);
        if (existing != null) {
            // A replay has no replacement content. Never re-read a possibly expired source message on retry.
            if (!requestedBy(context, existing) || existing.mode() != mode
                    || (mode == AgentRunReplayMode.FORK && !submissions.matchesRequest(
                            scope, existing.replayRunId(), command.idempotencyKey(),
                            requestHash(context, source, command.idempotencyKey(), content)))) {
                throw new AgentIdempotencyConflictException(
                        command.idempotencyKey(), "agent replay key is already used by another request");
            }
            return new AgentRunReplayResult(existing, null);
        }

        if (!TERMINAL.contains(source.status())) {
            throw new ApplicationException(ErrorType.BUSINESS, "AGENT_REPLAY_SOURCE_NOT_TERMINAL",
                    "agent replay source run must be terminal");
        }
        AgentRuntimeViews.ThreadView sourceThread = threads.get(context, source.threadId());
        if (content == null) {
            try {
                content = threads.getMessage(context, source.threadId(), source.inputMessageId()).content();
            } catch (ApplicationException exception) {
                if ("AGENT_PAYLOAD_REDACTED".equals(exception.errorCode())) {
                    throw new ApplicationException(ErrorType.BUSINESS, "AGENT_REPLAY_INPUT_REDACTED",
                            "agent replay source input has been redacted");
                }
                throw exception;
            }
        }
        Instant now = clock.instant();
        var identity = identitySnapshots.snapshot(context);
        SubmitAgentRunResult submitted = submissions.submit(new SubmitAgentRunCommand(
                scope,
                null,
                sourceThread.agentDefinitionId(),
                source.agentReleaseId(),
                context.actor().actorType(),
                context.actor().actorId(),
                context.authMethod(),
                context.sessionId(),
                context.appCode(),
                context.appContext().appName(),
                context.appContext().appVersion(),
                context.traceId(),
                Map.of("source", "AGENT_DEBUG_REPLAY", "sourceRunId", sourceRunId.toString()),
                identity.roleDigest(),
                identity.permissionDigest(),
                identity.dataScopeDigest(),
                identity.orgContextDigest(),
                command.idempotencyKey(),
                requestHash(context, source, command.idempotencyKey(), content),
                content,
                sourceThread.inputMessageClassification(),
                safeSummary(content),
                now.plus(sourceThread.messageRetention()),
                now.plus(sourceThread.runDeadline())
        ));
        if (submitted.idempotentReplay()) {
            // A concurrent transaction committed the thread, run and replay link after the initial lookup.
            AgentRunReplay winner = replays.findBySourceAndIdempotencyKey(scope, sourceRunId, command.idempotencyKey())
                    .filter(item -> requestedBy(context, item) && item.mode() == mode)
                    .filter(item -> item.replayRunId().equals(submitted.runId()))
                    .orElseThrow(() -> new AgentIdempotencyConflictException(
                            command.idempotencyKey(), "agent replay receipt does not match the accepted run"));
            return new AgentRunReplayResult(winner, null);
        }
        AgentRunReplay replay = new AgentRunReplay(idSupplier.get(), scope, sourceRunId, submitted.runId(), mode,
                command.idempotencyKey(), context.actor().actorType(),
                context.actor().actorId(), now);
        replays.insert(replay);
        return new AgentRunReplayResult(replay, submitted);
    }

    private String requestHash(SecurityContext context, AgentRuntimeViews.RunSummary source,
            String idempotencyKey, JsonNode content) {
        ObjectNode node = OBJECT_MAPPER.createObjectNode();
        node.put("tenantId", context.tenantId());
        node.put("sourceAppId", context.appId());
        node.put("sourceRunId", source.runId());
        node.put("agentReleaseId", source.agentReleaseId());
        node.put("principalType", context.actor().actorType().name());
        node.put("principalId", context.actor().actorId());
        node.put("authenticationMethod", context.authMethod().name());
        node.put("idempotencyKey", idempotencyKey);
        node.set("content", content);
        return AgentCanonicalJson.sha256Hex(node);
    }

    private static String safeSummary(JsonNode content) {
        String raw = "USER_MESSAGE";
        if (content.isTextual()) raw = content.asText();
        else if (content.isObject() && content.path("text").isTextual()) raw = content.path("text").asText();
        String normalized = raw.replaceAll("\\s+", " ").trim();
        if (normalized.isBlank()) return "USER_MESSAGE";
        return normalized.length() <= 120 ? normalized : normalized.substring(0, 120);
    }

    private static AgentRuntimeScope scope(SecurityContext context) {
        return new AgentRuntimeScope(context.tenantId(), context.appId());
    }
}

package io.saasforge.agent.application.thread;

import io.saasforge.agent.application.security.AgentCallerContexts;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.application.query.AgentRuntimeViews;
import io.saasforge.agent.application.runtime.AgentRuntimePolicyException;
import io.saasforge.agent.application.runtime.AgentRunHostService;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.payload.AgentPayloadContexts;
import io.saasforge.agent.core.definition.AgentAlias;
import io.saasforge.agent.core.definition.AgentAliasStatus;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.agent.core.idempotency.AgentIdempotencyConflictException;
import io.saasforge.agent.core.scope.AgentMetadataNotFoundException;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.session.AgentSessionKey;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.core.thread.AgentMessageRole;
import io.saasforge.agent.core.thread.AgentThread;
import io.saasforge.agent.port.context.AgentSessionSourcePolicy;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.runtime.AgentMessageRepository;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;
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
import java.util.function.Supplier;

public final class AgentThreadService {

    private static final int MAX_PAGE_SIZE = 500;
    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    private final AgentAliasRepository aliases;
    private final AgentReleaseRepository releases;
    private final AgentThreadRepository threads;
    private final AgentMessageRepository messages;
    private final AgentPayloadCodec payloadPayloadCodec;
    private final TransactionOperations transactions;
    private final Supplier<Long> idSupplier;
    private final Clock clock;
    private final Supplier<AgentSessionSourcePolicy> sourcePolicy;
    private final AgentSessionLeaseRepository leases;

    public AgentThreadService(
            AgentAliasRepository aliases,
            AgentReleaseRepository releases,
            AgentThreadRepository threads,
            AgentMessageRepository messages,
            AgentPayloadCodec payloadPayloadCodec,
            TransactionOperations transactions,
            Supplier<Long> idSupplier,
            Clock clock,
            Supplier<AgentSessionSourcePolicy> sourcePolicy,
            AgentSessionLeaseRepository leases) {
        this.aliases = Objects.requireNonNull(aliases, "aliases must not be null");
        this.releases = Objects.requireNonNull(releases, "releases must not be null");
        this.threads = Objects.requireNonNull(threads, "threads must not be null");
        this.messages = Objects.requireNonNull(messages, "messages must not be null");
        this.payloadPayloadCodec =
                Objects.requireNonNull(payloadPayloadCodec, "payloadPayloadCodec must not be null");
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.sourcePolicy = Objects.requireNonNull(sourcePolicy, "sourcePolicy");
        this.leases = Objects.requireNonNull(leases, "leases");
    }

    public AgentRuntimeViews.ThreadView create(
            SecurityContext context, AgentThreadCommands.CreateThread command) {
        AgentCallerContexts.requireAuthenticated(context);
        SecurityContext requiredContext =
                Objects.requireNonNull(context, "context must not be null");
        AgentThreadCommands.CreateThread requiredCommand =
                Objects.requireNonNull(command, "command must not be null");
        return transactions.execute(
                status -> createWithinTransaction(requiredContext, requiredCommand));
    }

    /** Only inspect the original creation. Do not resolve today's alias or open a new thread. */
    public Optional<AgentRuntimeViews.ThreadView> findCreationReceipt(
            SecurityContext context, AgentThreadCommands.CreateThread command) {
        AgentCallerContexts.requireAuthenticated(context);
        Objects.requireNonNull(command, "command must not be null");
        return findCreatedThread(context, command.idempotencyKey(), threadRequestHash(context, command))
                .map(thread -> toThreadView(thread, true));
    }

    public AgentRuntimeViews.ThreadPage list(
            SecurityContext context, long beforeThreadId, int limit) {
        Objects.requireNonNull(context, "context must not be null");
        int pageSize = boundedLimit(limit);
        long before = AgentContracts.requireNonNegative(beforeThreadId, "beforeThreadId");
        List<AgentThread> rows =
                threads.listByCreator(
                        runtimeScope(context),
                        context.actor().actorType(),
                        context.actor().actorId(),
                        before,
                        pageSize + 1);
        List<AgentRuntimeViews.ThreadView> items =
                rows.stream().limit(pageSize).map(row -> toThreadView(row, false)).toList();
        return new AgentRuntimeViews.ThreadPage(
                items,
                rows.size() > pageSize && !items.isEmpty() ? items.getLast().threadId() : null);
    }

    public AgentRuntimeViews.ThreadView get(SecurityContext context, Long threadId) {
        SecurityContext requiredContext =
                Objects.requireNonNull(context, "context must not be null");
        AgentThread thread = visibleThread(requiredContext, threadId);
        return toThreadView(thread, false, pinnedRelease(requiredContext, thread))
                .withRuntimeState(
                        threads.findLatestRunId(runtimeScope(requiredContext), thread.id())
                                .orElse(null),
                        continuation(thread).blockCode());
    }

    public AgentRuntimeViews.MessagePage listMessages(
            SecurityContext context, Long threadId, long beforeSequenceExclusive, int limit) {
        AgentThread thread = visibleThread(context, threadId);
        int pageSize = boundedLimit(limit);
        long before = AgentMessageWindow.before(thread, beforeSequenceExclusive);
        var page = messagePage(thread, before, pageSize);
        Instant now = clock.instant();
        return new AgentRuntimeViews.MessagePage(
                page.items().stream().map(row -> toMessageSummary(row, row.contentAvailableAt(now))).toList(),
                page.nextBeforeSequenceExclusive());
    }

    private AgentMessageWindow<AgentMessageRepository.Summary> messagePage(
            AgentThread thread, long before, int limit) {
        var rows = messages.findRecentSummariesBefore(thread.scope(), thread.id(), before, limit + 1);
        return AgentMessageWindow.latest(rows, limit, AgentMessageRepository.Summary::messageSequence);
    }

    record Continuation(String blockCode, boolean assistantSourceUnavailable) {}

    Continuation continuation(AgentThread thread) {
        return leases.findContinuationStatus(AgentSessionKey.forThread(thread))
                .map(status -> new Continuation(
                        AgentRunHostService.continuationBlockCode(status.executionBlocked(),
                                status.invalidated() || status.directoryUnavailable()),
                        status.invalidated()))
                .orElseGet(() -> new Continuation(null, false));
    }

    ConversationMessages conversationMessages(
            SecurityContext context, AgentThread thread, long beforeSequence, int limit) {
        var page = messagePage(thread, beforeSequence, limit);
        Instant now = clock.instant();
        if (page.items().stream().noneMatch(row -> row.role() == AgentMessageRole.ASSISTANT
                && row.contentAvailableAt(now))) {
            return readContents(thread, page, AssistantAccess.NOT_NEEDED);
        }
        var sources = sourcePolicy.get();
        if (sources != null) {
            try {
                return sources.withAccessible(context, AgentSessionKey.forThread(thread),
                        () -> readContents(thread, page, AssistantAccess.ALLOWED));
            } catch (AgentRuntimePolicyException denied) {
                // Source validation owns session invalidation. Deliver only authorized content.
            }
        }
        return readContents(thread, page, AssistantAccess.UNAVAILABLE);
    }

    private enum AssistantAccess { NOT_NEEDED, ALLOWED, UNAVAILABLE }

    private ConversationMessages readContents(
            AgentThread thread, AgentMessageWindow<AgentMessageRepository.Summary> page, AssistantAccess access) {
        boolean includeAssistant = access == AssistantAccess.ALLOWED;
        Instant now = clock.instant();
        var ids = page.items().stream()
                .filter(row -> (row.role() == AgentMessageRole.USER || includeAssistant) && row.contentAvailableAt(now))
                .map(AgentMessageRepository.Summary::id)
                .toList();
        Map<Long, AgentStoredPayload> bodies = ids.isEmpty() ? Map.of()
                : messages.findAvailableContents(thread.scope(), thread.id(), ids, now, includeAssistant);
        Instant revealAt = clock.instant();
        return new ConversationMessages(page.items().stream().map(row -> {
            var body = (row.role() == AgentMessageRole.USER || includeAssistant) && row.contentAvailableAt(revealAt)
                    ? bodies.get(row.id()) : null;
            var summary = toMessageSummary(row, body != null);
            var content = body == null ? null : payloadPayloadCodec.decode(
                    AgentPayloadContexts.messageContent(thread.scope(), row.id()), body);
            return new AgentConversationViews.Message(summary, content);
        }).toList(), page.nextBeforeSequenceExclusive(), access == AssistantAccess.UNAVAILABLE);
    }

    record ConversationMessages(
            List<AgentConversationViews.Message> messages,
            Long nextBeforeSequenceExclusive,
            boolean assistantContentUnavailable) {}

    public AgentRuntimeViews.MessageDetail getMessage(
            SecurityContext context, Long threadId, Long messageId) {
        AgentThread thread = visibleThread(context, threadId);
        Long requiredMessageId = AgentContracts.requirePositiveId(messageId, "messageId");
        var message = messages.findSummaryById(thread.scope(), thread.id(), requiredMessageId)
                .orElseThrow(() -> notFound("agent message not found"));
        requirePayloadAvailable(message);
        if (message.role() == AgentMessageRole.USER) return messageDetail(thread, message);
        var sources = sourcePolicy.get();
        if (sources == null) throw sourceUnavailable();
        var key = AgentSessionKey.forThread(thread);
        try {
            return sources.withAccessible(context, key, () -> messageDetail(thread, message));
        } catch (AgentRuntimePolicyException denied) {
            throw sourceUnavailable();
        }
    }

    private static ApplicationException sourceUnavailable() {
        return new ApplicationException(
                ErrorType.FORBIDDEN,
                "AGENT_SESSION_SOURCE_UNAVAILABLE",
                "agent message sources are unavailable");
    }

    private void requirePayloadAvailable(AgentMessageRepository.Summary message) {
        if (message.redactedAt() != null) {
            throw new ApplicationException(
                    ErrorType.BUSINESS,
                    "AGENT_PAYLOAD_REDACTED",
                    "agent message payload has been redacted");
        }
        if (!message.retentionExpiresAt().isAfter(clock.instant())) {
            throw new ApplicationException(
                    ErrorType.BUSINESS,
                    "AGENT_PAYLOAD_EXPIRED",
                    "agent message payload has expired");
        }
    }

    private AgentRuntimeViews.MessageDetail messageDetail(
            AgentThread thread, AgentMessageRepository.Summary expected) {
        var message = messages.findById(thread.scope(), expected.id())
                .filter(row -> row.threadId().equals(thread.id()) && row.role() == expected.role())
                .orElseThrow(() -> notFound("agent message not found"));
        requirePayloadAvailable(AgentMessageRepository.Summary.from(message));
        return new AgentRuntimeViews.MessageDetail(
                message.id(),
                message.threadId(),
                message.runId(),
                message.messageSequence(),
                message.role(),
                message.dataClassification(),
                message.safeSummary(),
                payloadPayloadCodec.decode(
                        AgentPayloadContexts.messageContent(thread.scope(), message.id()),
                        message.storedContent()),
                message.retentionExpiresAt(),
                message.createdByType(),
                message.createdById(),
                message.createdAt());
    }

    private Optional<AgentThread> findCreatedThread(SecurityContext context, String key, String requestHash) {
        return threads.findByCreatorAndIdempotencyKey(
                        runtimeScope(context), context.actor().actorType(), context.actor().actorId(), key)
                .map(thread -> requireSameRequestHash(thread, key, requestHash));
    }

    private AgentRuntimeViews.ThreadView createWithinTransaction(
            SecurityContext context, AgentThreadCommands.CreateThread command) {
        String requestHash = threadRequestHash(context, command);
        AgentThread existing = findCreatedThread(context, command.idempotencyKey(), requestHash).orElse(null);
        if (existing != null) {
            return toThreadView(existing, true, pinnedRelease(context, existing));
        }

        AgentAlias alias =
                aliases.findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(
                                        context.appId(), context.tenantId())),
                                command.definitionId(),
                                command.aliasCode())
                        .filter(candidate -> candidate.status() == AgentAliasStatus.ACTIVE)
                        .orElseThrow(() -> notFound("agent alias not found"));
        AgentRelease release =
                releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(alias.scope()), alias.releaseId())
                        .filter(
                                candidate ->
                                        candidate.definitionId().equals(command.definitionId()))
                        .filter(candidate -> candidate.status() == AgentReleaseStatus.ACTIVE)
                        .orElseThrow(() -> notFound("active agent release not found"));

        if (!aliases.lockActiveRoute(MetadataOwner.tenant(context.appId(), context.tenantId()), alias)) {
            throw notFound("agent alias not available");
        }
        AgentThread thread =
                AgentThread.create(
                        nextId("threadId"),
                        runtimeScope(context),
                        command.definitionId(),
                        release.id(),
                        context.actor().actorType(),
                        context.actor().actorId(),
                        context.authMethod(),
                        command.idempotencyKey(),
                        requestHash,
                        clock.instant());
        AgentThread persisted = threads.insert(thread);
        if (!persisted.id().equals(thread.id())) {
            return toThreadView(persisted, true, pinnedRelease(context, persisted));
        }
        return toThreadView(persisted, false, release);
    }

    AgentThread visibleThread(SecurityContext context, Long threadId) {
        SecurityContext requiredContext =
                Objects.requireNonNull(context, "context must not be null");
        Long requiredThreadId = AgentContracts.requirePositiveId(threadId, "threadId");
        return threads.findById(runtimeScope(requiredContext), requiredThreadId)
                .filter(
                        thread ->
                                thread.creatorPrincipalType()
                                        == requiredContext.actor().actorType())
                .filter(
                        thread ->
                                thread.creatorPrincipalId()
                                        .equals(requiredContext.actor().actorId()))
                .orElseThrow(() -> notFound("agent thread not found"));
    }

    private AgentRuntimeViews.ThreadView toThreadView(
            AgentThread thread, boolean idempotentReplay) {
        return toThreadView(thread, idempotentReplay, null);
    }

    private AgentRuntimeViews.ThreadView toThreadView(
            AgentThread thread, boolean idempotentReplay, AgentRelease release) {
        if (release == null) {
            return new AgentRuntimeViews.ThreadView(
                    thread.id(),
                    thread.agentDefinitionId(),
                    thread.agentReleaseId(),
                    thread.creatorPrincipalType(),
                    thread.creatorPrincipalId(),
                    thread.authenticationMethod(),
                    thread.lastMessageSequence(),
                    thread.createdAt(),
                    thread.versionNo(),
                    idempotentReplay);
        }
        return new AgentRuntimeViews.ThreadView(
                thread.id(),
                thread.agentDefinitionId(),
                thread.agentReleaseId(),
                thread.creatorPrincipalType(),
                thread.creatorPrincipalId(),
                thread.authenticationMethod(),
                thread.lastMessageSequence(),
                thread.createdAt(),
                thread.versionNo(),
                idempotentReplay,
                release.content().inputMessageClassification(),
                release.content().retentionPolicy().messageContent(),
                java.time.Duration.ofMillis(release.content().maxWallClockMillis()));
    }

    private static AgentRuntimeViews.MessageSummary toMessageSummary(
            AgentMessageRepository.Summary message, boolean available) {
        return new AgentRuntimeViews.MessageSummary(
                message.id(),
                message.threadId(),
                message.runId(),
                message.messageSequence(),
                message.role(),
                message.dataClassification(),
                message.safeSummary(),
                available,
                message.retentionExpiresAt(),
                message.redactedAt(),
                message.createdByType(),
                message.createdById(),
                message.createdAt());
    }

    private static AgentThread requireSameRequestHash(
            AgentThread existing, String idempotencyKey, String requestHash) {
        if (!existing.requestHash().equals(requestHash)) {
            throw new AgentIdempotencyConflictException(
                    idempotencyKey,
                    "agent thread idempotency key is already used by another request");
        }
        return existing;
    }

    private static String threadRequestHash(
            SecurityContext context, AgentThreadCommands.CreateThread command) {
        ObjectNode node = OBJECT_MAPPER.createObjectNode();
        node.put("tenantId", context.tenantId());
        node.put("sourceAppId", context.appId());
        node.put("principalType", context.actor().actorType().name());
        node.put("principalId", context.actor().actorId());
        node.put("authenticationMethod", context.authMethod().name());
        node.put("definitionId", command.definitionId());
        node.put("aliasCode", command.aliasCode());
        node.put("idempotencyKey", command.idempotencyKey());
        return AgentCanonicalJson.sha256Hex(node);
    }

    private static AgentRuntimeScope runtimeScope(SecurityContext context) {
        return new AgentRuntimeScope(context.tenantId(), context.appId());
    }

    private AgentRelease pinnedRelease(SecurityContext context, AgentThread thread) {
        return releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(context.appId(), context.tenantId())),
                        thread.agentReleaseId())
                .or(
                        () ->
                                releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.app(context.appId())),
                                        thread.agentReleaseId()))
                .orElseThrow(() -> notFound("agent release not found"));
    }

    private static int boundedLimit(int limit) {
        if (limit < 1) {
            return 20;
        }
        return Math.min(limit, MAX_PAGE_SIZE);
    }

    private Long nextId(String field) {
        return AgentContracts.requirePositiveId(
                Objects.requireNonNull(idSupplier.get(), field + " must not be null"), field);
    }

    private static AgentMetadataNotFoundException notFound(String message) {
        return new AgentMetadataNotFoundException(message);
    }
}

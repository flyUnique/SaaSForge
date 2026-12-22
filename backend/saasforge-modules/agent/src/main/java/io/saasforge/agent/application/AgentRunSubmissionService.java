package io.saasforge.agent.application;

import io.saasforge.agent.application.runtime.AgentRunHostService;
import io.saasforge.agent.application.security.AgentCallerContexts;
import io.saasforge.agent.core.run.AgentExecutionPurpose;
import io.saasforge.agent.core.session.AgentSessionKey;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.SecurityContext;
import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.payload.AgentPayloadContexts;
import io.saasforge.agent.core.idempotency.AgentIdempotencyConflictException;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.core.run.AgentThreadBusyException;
import io.saasforge.agent.core.scope.AgentMetadataNotFoundException;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.core.thread.AgentMessage;
import io.saasforge.agent.core.thread.AgentMessageRole;
import io.saasforge.agent.core.thread.AgentMessageSequenceAllocation;
import io.saasforge.agent.core.thread.AgentThread;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.execution.AgentRunDispatchPort;
import io.saasforge.agent.port.execution.AgentRunDispatchRequest;
import io.saasforge.agent.port.execution.AgentRunDispatchResult;
import io.saasforge.agent.port.runtime.AgentMessageRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

public class AgentRunSubmissionService {

    private final AgentThreadRepository threads;
    private final AgentMessageRepository messages;
    private final AgentRunRepository runs;
    private final AgentPayloadCodec payloadPayloadCodec;
    private final AgentRunDispatchPort dispatcher;
    private final TransactionOperations transactions;
    private final Supplier<Long> idSupplier;
    private final Clock clock;
    private final AgentSessionLeaseRepository leases;
    private final AgentSkillReleaseRepository skills;

    public AgentRunSubmissionService(
            AgentThreadRepository threads,
            AgentMessageRepository messages,
            AgentRunRepository runs,
            AgentPayloadCodec payloadPayloadCodec,
            AgentRunDispatchPort dispatcher,
            TransactionOperations transactions,
            Supplier<Long> idSupplier,
            Clock clock,
            AgentSessionLeaseRepository leases,
            AgentSkillReleaseRepository skills) {
        this.threads = Objects.requireNonNull(threads, "threads must not be null");
        this.messages = Objects.requireNonNull(messages, "messages must not be null");
        this.runs = Objects.requireNonNull(runs, "runs must not be null");
        this.payloadPayloadCodec = Objects.requireNonNull(payloadPayloadCodec, "payloadPayloadCodec must not be null");
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher must not be null");
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.leases = Objects.requireNonNull(leases, "leases");
        this.skills = Objects.requireNonNull(skills, "skills");
    }

    public SubmitAgentRunResult submit(SubmitAgentRunCommand command) {
        return submit(command, false);
    }

    public SubmitAgentRunResult submitInteractive(SubmitAgentRunCommand command) {
        return submit(command, true);
    }

    private SubmitAgentRunResult submit(SubmitAgentRunCommand command, boolean checkContinuation) {
        Objects.requireNonNull(command, "command");
        return transactions.execute(status -> submitWithinTransaction(command, checkContinuation));
    }

    boolean matchesRequest(AgentRuntimeScope scope, Long runId, String idempotencyKey, String requestHash) {
        return runs.findById(scope, runId)
                .filter(run -> run.idempotencyKey().equals(idempotencyKey))
                .filter(run -> run.requestHash().equals(requestHash))
                .isPresent();
    }

    public Optional<SubmitAgentRunResult> findThreadReceipt(
            SecurityContext context, Long threadId, String idempotencyKey) {
        return findReceipt(context, AgentContracts.requirePositiveId(threadId, "threadId"), null,
                idempotencyKey, AgentExecutionPurpose.PRODUCTION);
    }

    public Optional<SubmitAgentRunResult> findPreviewReceipt(
            SecurityContext context, Long definitionId, Long threadId, String idempotencyKey) {
        return findReceipt(context, threadId, AgentContracts.requirePositiveId(definitionId, "definitionId"),
                idempotencyKey, AgentExecutionPurpose.PREVIEW);
    }

    private Optional<SubmitAgentRunResult> findReceipt(
            SecurityContext context, Long threadId, Long definitionId, String idempotencyKey,
            AgentExecutionPurpose purpose) {
        AgentCallerContexts.requireAuthenticated(context);
        String key = AgentContracts.requireNonBlank(idempotencyKey, "idempotencyKey");
        AgentRuntimeScope scope = new AgentRuntimeScope(context.tenantId(), context.appId());
        var actor = context.actor();
        var candidate = threadId == null
                ? threads.findByCreatorAndIdempotencyKey(scope, actor.actorType(), actor.actorId(), key)
                : threads.findById(scope, AgentContracts.requirePositiveId(threadId, "threadId"));
        return candidate
                .filter(thread -> thread.creatorPrincipalType() == actor.actorType()
                        && thread.creatorPrincipalId().equals(actor.actorId())
                        && thread.executionPurpose() == purpose
                        && (definitionId == null || definitionId.equals(thread.agentDefinitionId())))
                .flatMap(thread -> runs.findByThreadAndIdempotencyKey(scope, thread.id(), key))
                .filter(run -> run.identitySnapshot().principalType() == actor.actorType()
                        && run.identitySnapshot().principalId().equals(actor.actorId())
                        && run.executionPurpose() == purpose)
                .map(this::receipt);
    }

    private SubmitAgentRunResult submitWithinTransaction(SubmitAgentRunCommand command, boolean checkContinuation) {
        AgentRuntimeScope scope = command.scope();
        Instant now = clock.instant();
        requireFuture(command.retentionExpiresAt(), now, "retentionExpiresAt");
        requireFuture(command.deadlineAt(), now, "deadlineAt");
        ThreadResolution thread = command.threadId() == null
                ? findOrCreateThread(command, now)
                : new ThreadResolution(findExistingThread(scope, command.threadId()), false);
        requireThreadMatchesCommand(thread.thread(), command);

        SubmitAgentRunResult replay = findReplayResult(command, thread.thread());
        if (replay != null) {
            return replay;
        }
        runs.findActiveByThreadId(scope, thread.thread().id())
                .ifPresent(active -> {
                    throw AgentThreadBusyException.forThread(thread.thread().id());
                });

        // The terminal transition and session block commit together. Reading the block
        // after checking for an active Run also covers a concurrent terminal commit.
        if (checkContinuation && !thread.created()) {
            String block = AgentRunHostService.continuationBlockCode(
                    leases, AgentSessionKey.forThread(thread.thread()));
            if (block != null) {
                throw new ApplicationException(ErrorType.CONFLICT, block, "agent session cannot be continued");
            }
        }

        // PREVIEW may pin a STAGED Agent release. Protect its skills before dispatch, but
        // allow idempotent receipts for previous runs even after a later retirement.
        skills.lockRunDependencies(MetadataOwner.tenant(scope.sourceAppId(), scope.tenantId()), command.agentReleaseId());
        AgentMessageSequenceAllocation allocation = threads.advanceMessageSequence(
                        scope,
                        thread.thread().id(),
                        thread.thread().versionNo(),
                        thread.thread().lastMessageSequence(),
                        now
                )
                .orElseThrow(() -> new IllegalStateException("agent thread message sequence allocation failed"));
        Long messageId = nextId("messageId");
        AgentStoredPayload storedContent = payloadPayloadCodec.encode(
                AgentPayloadContexts.messageContent(scope, messageId),
                command.userMessageContent()
        );
        AgentPayloadDigest contentFingerprint = new AgentPayloadDigest(storedContent.digest()
        );
        AgentMessage message = AgentMessage.create(
                messageId,
                scope,
                thread.thread().id(),
                null,
                allocation.messageSequence(),
                AgentMessageRole.USER,
                command.dataClassification(),
                storedContent,
                contentFingerprint,
                command.safeSummary(),
                command.retentionExpiresAt(),
                command.principalType(),
                command.principalId(),
                now
        );
        messages.insert(message);

        Long runId = nextId("runId");
        AgentRunDispatchResult dispatchResult = dispatchRun(command, thread.thread().id(), runId, now);
        AgentRun run = AgentRun.queue(
                runId,
                scope,
                thread.thread().id(),
                command.agentReleaseId(),
                message.id(),
                dispatchResult.asyncJobId(),
                command.idempotencyKey(),
                command.requestHash(),
                identitySnapshot(command),
                now,
                command.deadlineAt(),
                command.executionPurpose()
        );
        runs.insert(run);

        return new SubmitAgentRunResult(
                thread.thread().id(),
                message.id(),
                run.id(),
                run.asyncJobId(),
                allocation.messageSequence(),
                run.status(),
                thread.created(),
                false
        );
    }

    private AgentRunDispatchResult dispatchRun(
            SubmitAgentRunCommand command,
            Long threadId,
            Long runId,
            Instant now
    ) {
        AgentRunDispatchResult result = dispatcher.dispatch(new AgentRunDispatchRequest(
                command.scope(),
                threadId,
                runId,
                command.principalType(),
                command.principalId(),
                command.idempotencyKey(),
                command.traceId(),
                command.asyncJobMetadata(),
                Duration.between(now, command.deadlineAt())
        ));
        if (result.deadlineAt().isBefore(command.deadlineAt())) {
            throw new IllegalStateException("agent async job deadline is earlier than run deadline");
        }
        return result;
    }

    private ThreadResolution findOrCreateThread(SubmitAgentRunCommand command, Instant now) {
        return threads.findByCreatorAndIdempotencyKey(
                        command.scope(),
                        command.principalType(),
                        command.principalId(),
                        command.idempotencyKey()
                )
                .map(existing -> requireSameRequestHash(existing, command.idempotencyKey(), command.requestHash()))
                .map(existing -> new ThreadResolution(findExistingThread(command.scope(), existing.id()), false))
                .orElseGet(() -> createThread(command, now));
    }

    private ThreadResolution createThread(SubmitAgentRunCommand command, Instant now) {
        Long threadId = nextId("threadId");
        AgentThread thread = AgentThread.create(
                threadId,
                command.scope(),
                command.agentDefinitionId(),
                command.agentReleaseId(),
                command.principalType(),
                command.principalId(),
                command.authenticationMethod(),
                command.idempotencyKey(),
                command.requestHash(),
                command.executionPurpose(),
                now
        );
        AgentThread persisted = threads.insert(thread);
        if (persisted.id().equals(threadId)) return new ThreadResolution(persisted, true);
        return new ThreadResolution(findExistingThread(command.scope(), persisted.id()), false);
    }

    private AgentThread findExistingThread(AgentRuntimeScope scope, Long threadId) {
        return threads.findByIdForUpdate(scope, threadId)
                .orElseThrow(() -> new AgentMetadataNotFoundException("agent thread not found"));
    }

    private SubmitAgentRunResult findReplayResult(SubmitAgentRunCommand command, AgentThread thread) {
        return runs.findByThreadAndIdempotencyKey(command.scope(), thread.id(), command.idempotencyKey())
                .map(existing -> requireSameRequestHash(existing, command.idempotencyKey(), command.requestHash()))
                .map(this::receipt)
                .orElse(null);
    }

    private SubmitAgentRunResult receipt(AgentRun existing) {
        AgentMessage inputMessage = messages.findById(existing.scope(), existing.inputMessageId())
                .orElseThrow(() -> new IllegalStateException("agent run input message is missing"));
        return new SubmitAgentRunResult(
                existing.threadId(),
                existing.inputMessageId(),
                existing.id(),
                existing.asyncJobId(),
                inputMessage.messageSequence(),
                existing.status(),
                false,
                true
        );
    }

    private static AgentThread requireSameRequestHash(
            AgentThread existing,
            String idempotencyKey,
            String requestHash
    ) {
        if (!existing.requestHash().equals(requestHash)) {
            throw new AgentIdempotencyConflictException(
                    idempotencyKey,
                    "agent thread idempotency key is already used by another request"
            );
        }
        return existing;
    }

    private static AgentRun requireSameRequestHash(
            AgentRun existing,
            String idempotencyKey,
            String requestHash
    ) {
        if (!existing.requestHash().equals(requestHash)) {
            throw new AgentIdempotencyConflictException(
                    idempotencyKey,
                    "agent run idempotency key is already used by another request"
            );
        }
        return existing;
    }

    private static void requireThreadMatchesCommand(AgentThread thread, SubmitAgentRunCommand command) {
        if (thread.creatorPrincipalType() != command.principalType()
                || !thread.creatorPrincipalId().equals(command.principalId())) {
            throw new AgentMetadataNotFoundException("agent thread not found");
        }
        if (!thread.agentDefinitionId().equals(command.agentDefinitionId())
                || !thread.agentReleaseId().equals(command.agentReleaseId())
                || thread.executionPurpose() != command.executionPurpose()) {
            throw new IllegalArgumentException("agent thread release does not match submission command");
        }
    }

    private static AgentRunIdentitySnapshot identitySnapshot(SubmitAgentRunCommand command) {
        return new AgentRunIdentitySnapshot(
                command.scope().sourceAppId(),
                command.appCode(),
                command.appName(),
                command.appVersion(),
                command.scope().tenantId(),
                command.principalType(),
                command.principalId(),
                command.authenticationMethod(),
                command.sessionId(),
                command.traceId(),
                command.roleDigest(),
                command.permissionDigest(),
                command.dataScopeDigest(),
                command.orgContextDigest()
        );
    }

    private Long nextId(String field) {
        return AgentContracts.requirePositiveId(
                Objects.requireNonNull(idSupplier.get(), field + " must not be null"),
                field
        );
    }

    private static void requireFuture(Instant value, Instant now, String field) {
        if (!value.isAfter(now)) {
            throw new IllegalArgumentException(field + " must be after now");
        }
    }

    private record ThreadResolution(AgentThread thread, boolean created) {
        private ThreadResolution {
            Objects.requireNonNull(thread, "thread must not be null");
        }
    }
}

package io.saasforge.asynctask.core;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobResultWritebackHandler;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenService;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonValues;
import io.saasforge.security.ExecutionScope;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

public final class AsyncJobResultWritebackProcessor {

    private final AsyncJobRepository repository;
    private final Map<String, AsyncJobResultWritebackHandler> handlers;
    private final AsyncJobResultTransitionService transitionService;
    private final Supplier<AsyncJobWritebackTokenService> tokens;
    private final ObjectMapper mapper;
    private final Clock clock;

    public AsyncJobResultWritebackProcessor(
            AsyncJobRepository repository,
            List<AsyncJobResultWritebackHandler> handlers,
            AsyncJobResultTransitionService transitionService
    ) {
        this(repository, handlers, transitionService, () -> null, null, Clock.systemUTC());
    }

    public AsyncJobResultWritebackProcessor(AsyncJobRepository repository, List<AsyncJobResultWritebackHandler> handlers,
            AsyncJobResultTransitionService transitionService, Supplier<AsyncJobWritebackTokenService> tokens,
            ObjectMapper mapper, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.handlers = indexHandlers(handlers);
        this.transitionService = Objects.requireNonNull(transitionService, "transitionService must not be null");
        this.tokens = Objects.requireNonNull(tokens);
        this.mapper = mapper;
        this.clock = Objects.requireNonNull(clock);
    }

    public Authenticated authenticateResult(String bearer, Long jobId, Map<String, Object> rawPayload) {
        var now = clock.instant();
        var service = tokens.get();
        if (service == null || mapper == null || bearer == null || bearer.isBlank())
            throw failure(AsyncJobWritebackFailure.UNAUTHORIZED, "authenticated result writeback required");
        AsyncJobWritebackContext context;
        try {
            context = service.verify(bearer, now);
        } catch (RuntimeException invalid) {
            throw failure(AsyncJobWritebackFailure.UNAUTHORIZED, "invalid async job writeback token");
        }
        if (!context.jobId().equals(jobId) || !context.allowedOperations().contains(AsyncJobWritebackOperation.RESULT))
            throw failure(AsyncJobWritebackFailure.FORBIDDEN, "writeback token does not authorize this result");
        try {
            JsonNode wire = mapper.valueToTree(rawPayload);
            var canonical = canonicalize(wire);
            String digest = "sha256:" + Sha256Digests.bytes(mapper.writeValueAsString(canonical).getBytes(StandardCharsets.UTF_8));
            var payload = mapper.convertValue(wire, new TypeReference<Map<String, Object>>() { });
            return new Authenticated(this, new AsyncJobWritebackCommand(context,
                    JsonValues.immutableMap(payload, "resultPayload"), digest, now));
        } catch (RuntimeException invalid) {
            throw new IllegalArgumentException("resultPayload cannot be serialized", invalid);
        }
    }

    private JsonNode canonicalize(JsonNode node) {
        if (node.isObject()) {
            var sorted = new TreeMap<String, JsonNode>();
            node.properties().forEach(entry -> sorted.put(entry.getKey(), canonicalize(entry.getValue())));
            var result = mapper.createObjectNode();
            sorted.forEach(result::set);
            return result;
        }
        if (node.isArray()) {
            var result = mapper.createArrayNode();
            node.forEach(value -> result.add(canonicalize(value)));
            return result;
        }
        return node;
    }

    public AsyncJob writeResult(AsyncJobWritebackCommand command) {
        WritebackAttempt attempt = writeResultAttempt(command, null, null);
        if (attempt.verification() != null) {
            throw new IllegalStateException("Async job writeback requires external verification");
        }
        return attempt.job();
    }

    public WritebackAttempt writeResultAttempt(AsyncJobWritebackCommand command, Authenticated authenticated, Verified verified) {
        Objects.requireNonNull(command, "command must not be null");
        if (authenticated != null) authenticated.require(this, command);
        AsyncJob job = requireCurrentJob(
                command.context(),
                AsyncJobWritebackOperation.RESULT,
                command.receivedAt()
        );
        long expectedVersionNo = job.versionNo();
        AsyncJobResultWritebackHandler handler = handlers.get(job.jobType());
        if (handler == null) {
            throw failure(
                    AsyncJobWritebackFailure.HANDLER_NOT_FOUND,
                    "no async job result writeback handler is registered"
            );
        }

        boolean external = handler.requiresExternalVerification(command);
        if (external && authenticated == null)
            throw failure(AsyncJobWritebackFailure.UNAUTHORIZED, "external verification requires authenticated result writeback");
        String evidenceStepName = requireEvidenceStepName(handler.evidenceStepName(command.context()));
        if (external) {
            if (hasCommittedExternalResult(handler, command)) return new WritebackAttempt(job, null);
        } else {
            var evidence = findStep(job, evidenceStepName);
            if (evidence != null) {
                requireSameDigest(command, evidence.resultPayload().get("writebackDigest"));
                return new WritebackAttempt(job, null);
            }
        }

        if (isExpired(job, command.receivedAt()) || isTerminal(job.status())) {
            throw failure(AsyncJobWritebackFailure.GONE, "async job writeback is no longer available");
        }
        if (job.status() == AsyncJobStatus.RUNNING) {
            throw failure(AsyncJobWritebackFailure.CALLBACK_NOT_READY, "async job is not waiting for callback yet");
        }
        if (job.status() != AsyncJobStatus.WAITING_CALLBACK) {
            throw failure(AsyncJobWritebackFailure.STATE_CONFLICT, "async job state does not accept result writeback");
        }

        if (external && verified == null) {
            var authority = new Preflight(authenticated, job);
            var preparation = Objects.requireNonNull(handler.prepareVerification(job, command, authority));
            return new WritebackAttempt(job, new Verification(handler, authority, preparation));
        }
        AsyncJobWritebackDecision decision;
        Commit authority = null;
        if (verified == null) {
            decision = handler.handle(job, command);
        } else {
            if (!external || verified.original.handler != handler || verified.original.authority.authentication != authenticated)
                throw new IllegalStateException("External verification does not match async job writeback");
            authority = new Commit(verified.original.authority, job);
            try {
                decision = verified.result.complete(job, command, authority);
            } finally {
                authority.active = false;
            }
        }
        Objects.requireNonNull(decision, "writeback decision must not be null");
        Map<String, Object> evidence = new LinkedHashMap<>(decision.safeEvidence());
        evidence.put("invocationCode", command.context().invocationCode());
        evidence.put("writebackDigest", command.writebackDigest());
        evidence.put("writtenBackAt", command.receivedAt());
        job.updateStepResult(
                evidenceStepName,
                AsyncJobStepStatus.SUCCEEDED,
                evidence,
                null,
                command.receivedAt()
        );
        if (decision.continuesExecution() && job.status() != AsyncJobStatus.WAITING_CALLBACK) {
            throw failure(AsyncJobWritebackFailure.STATE_CONFLICT, "async job is not waiting for callback");
        }
        transitionService.applyWithoutHookDispatch(job, decision.jobResult());
        if (!repository.updateIfVersionMatches(job, expectedVersionNo)) {
            throw new org.springframework.dao.OptimisticLockingFailureException("async job changed concurrently");
        }
        transitionService.dispatchHooksAfterPersistence(job, decision.jobResult());
        if (authority != null) authority.persisted = true;
        return new WritebackAttempt(job, null);
    }

    /** An authenticated verifier may have lost to an original result whose continuation already started. */
    public Optional<AsyncJob> findCommittedResult(Authenticated authenticated, Verification verification) {
        var command = authenticated.command();
        authenticated.require(this, command);
        if (verification.authority.authentication != authenticated || !verification.authority.verificationFinished)
            throw invalidAuthority();
        var job = lockScopedJob(command.context());
        var handler = handlers.get(job.jobType());
        if (handler != verification.handler) throw invalidAuthority();
        if (hasCommittedExternalResult(handler, command)) return Optional.of(job);
        requireCurrentJob(job, command.context(), AsyncJobWritebackOperation.RESULT, clock.instant());
        return Optional.empty();
    }

    public Optional<AsyncJob> findCommittedResult(Authenticated authenticated, Verified verified) {
        return findCommittedResult(authenticated, verified.original);
    }

    private static boolean hasCommittedExternalResult(AsyncJobResultWritebackHandler handler, AsyncJobWritebackCommand command) {
        var digest = handler.findCommittedExternalDigest(command.context());
        if (digest.isEmpty()) return false;
        requireSameDigest(command, digest.orElseThrow());
        return true;
    }

    private static void requireSameDigest(AsyncJobWritebackCommand command, Object storedDigest) {
        if (!command.writebackDigest().equals(storedDigest))
            throw failure(AsyncJobWritebackFailure.DIGEST_CONFLICT, "writeback digest conflicts");
    }

    public record WritebackAttempt(AsyncJob job, Verification verification) { }

    public static final class Authenticated {
        private final AsyncJobResultWritebackProcessor issuer;
        private final AsyncJobWritebackCommand command;

        private Authenticated(AsyncJobResultWritebackProcessor issuer, AsyncJobWritebackCommand command) {
            this.issuer = issuer;
            this.command = command;
        }

        public AsyncJobWritebackCommand command() {
            return command;
        }

        private void require(AsyncJobResultWritebackProcessor expected, AsyncJobWritebackCommand original) {
            if (issuer != expected || command != original) throw invalidAuthority();
        }
    }

    public static final class Preflight {
        private final Authenticated authentication;
        private final AsyncJob job;
        private final WritebackTransaction transaction = new WritebackTransaction(new TransactionSynchronization() { });
        private final AtomicBoolean verificationStarted = new AtomicBoolean();
        private volatile Thread verifier;
        private volatile boolean verificationFinished;

        private Preflight(Authenticated authentication, AsyncJob job) {
            this.authentication = authentication;
            this.job = job;
        }

        public void requirePreparing(AsyncJob current, AsyncJobWritebackCommand command) {
            transaction.requireActive();
            if (job != current || authentication.command != command) throw invalidAuthority();
        }

        public void requireVerifying(AsyncJobResultWritebackProcessor issuer, AsyncJobWritebackContext context) {
            if (verifier != Thread.currentThread()) throw invalidAuthority();
            requireContext(issuer, context);
        }

        private void requireContext(AsyncJobResultWritebackProcessor issuer, AsyncJobWritebackContext context) {
            if (authentication.issuer != issuer || authentication.command.context() != context) throw invalidAuthority();
        }

        private AsyncJobResultWritebackHandler.VerifiedWriteback verify(AsyncJobResultWritebackHandler.ExternalVerification action) {
            if (TransactionSynchronizationManager.isActualTransactionActive() || !verificationStarted.compareAndSet(false, true))
                throw invalidAuthority();
            verifier = Thread.currentThread();
            try {
                return Objects.requireNonNull(action.verify());
            } finally {
                verifier = null;
                verificationFinished = true;
            }
        }
    }

    public static final class Commit {
        private final Preflight original;
        private final AsyncJob job;
        private final WritebackTransaction transaction;
        private boolean active = true;
        private boolean persisted;

        private Commit(Preflight original, AsyncJob job) {
            this.original = original;
            this.job = job;
            this.transaction = new WritebackTransaction(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if (!persisted) throw invalidAuthority();
                }
            });
        }

        public void requirePublishing(Preflight preflight, AsyncJob current, AsyncJobWritebackCommand command) {
            requireActive(preflight);
            if (job != current || original.authentication.command != command) throw invalidAuthority();
        }

        public void requirePublishing(Preflight preflight, AsyncJobResultWritebackProcessor issuer, AsyncJobWritebackContext context) {
            requireActive(preflight);
            original.requireContext(issuer, context);
        }

        private void requireActive(Preflight preflight) {
            transaction.requireActive();
            if (!active || original != preflight) throw invalidAuthority();
        }
    }

    private static final class WritebackTransaction {
        private final TransactionSynchronization marker;

        private WritebackTransaction(TransactionSynchronization marker) {
            this.marker = marker;
            if (!TransactionSynchronizationManager.isActualTransactionActive()
                    || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                    || !TransactionSynchronizationManager.isSynchronizationActive()) throw invalidAuthority();
            TransactionSynchronizationManager.registerSynchronization(marker);
        }

        private void requireActive() {
            if (!TransactionSynchronizationManager.isActualTransactionActive()
                    || !TransactionSynchronizationManager.isSynchronizationActive()
                    || !TransactionSynchronizationManager.getSynchronizations().contains(marker)) throw invalidAuthority();
        }
    }

    private static IllegalStateException invalidAuthority() {
        return new IllegalStateException("Exact authenticated result writeback authority required");
    }

    public static final class Verification {
        private final AsyncJobResultWritebackHandler handler;
        private final Preflight authority;
        private final AsyncJobResultWritebackHandler.ExternalVerification preparation;

        private Verification(AsyncJobResultWritebackHandler handler, Preflight authority,
                AsyncJobResultWritebackHandler.ExternalVerification preparation) {
            this.handler = handler;
            this.authority = authority;
            this.preparation = preparation;
        }

        public Verified verify() {
            return new Verified(this, authority.verify(preparation));
        }
    }

    public static final class Verified {
        private final Verification original;
        private final AsyncJobResultWritebackHandler.VerifiedWriteback result;

        private Verified(Verification original, AsyncJobResultWritebackHandler.VerifiedWriteback result) {
            this.original = original;
            this.result = result;
        }
    }

    public AsyncJobInvocationLease prepareLocalExecution(Long tenantId, Long sourceAppId, Long jobId,
            String invocationCode, Instant now) {
        ExecutionScope.APP.validate(tenantId, sourceAppId);
        AsyncJob job = repository.findByIdForUpdate(tenantId, sourceAppId, jobId)
                .orElseThrow(() -> failure(AsyncJobWritebackFailure.GONE, "async job does not exist"));
        if (job.status() != AsyncJobStatus.RUNNING || job.timeoutAt() == null || !now.isBefore(job.timeoutAt())) {
            throw failure(AsyncJobWritebackFailure.STATE_CONFLICT, "local execution requires a running job with a future timeout");
        }
        AsyncJobInvocationLease lease = new AsyncJobInvocationLease(tenantId, sourceAppId, jobId,
                job.attempts(), invocationCode, now, job.timeoutAt());
        AsyncJobInvocationFence.requireIdentity(job, lease, now);
        return lease;
    }

    public AsyncJob completeLocalExecution(AsyncJobInvocationLease lease, AsyncJobResult result, Instant now) {
        Objects.requireNonNull(lease, "lease must not be null");
        Objects.requireNonNull(result, "result must not be null");
        if (result.outcome() != AsyncJobResultOutcome.SUCCEEDED && result.outcome() != AsyncJobResultOutcome.FAILED) {
            throw new IllegalArgumentException("local completion only accepts success or failure");
        }
        AsyncJob job = repository.findByIdForUpdate(lease.tenantId(), lease.sourceAppId(), lease.jobId())
                .orElseThrow(() -> failure(AsyncJobWritebackFailure.GONE, "async job does not exist"));
        AsyncJobInvocationFence.requireIdentity(job, lease, now);
        if (!lease.expiresAt().equals(job.timeoutAt())
                || job.status() != AsyncJobStatus.RUNNING && job.status() != AsyncJobStatus.WAITING_CALLBACK) {
            throw failure(AsyncJobWritebackFailure.STATE_CONFLICT, "local execution lease or state is no longer current");
        }
        long expectedVersionNo = job.versionNo();
        transitionService.applyWithoutHookDispatch(job, result);
        if (!repository.updateIfVersionMatches(job, expectedVersionNo)) {
            throw new org.springframework.dao.OptimisticLockingFailureException("async job changed concurrently");
        }
        try {
            transitionService.dispatchHooksAfterPersistence(job, result);
        } catch (RuntimeException exception) {
            throw new AsyncJobCompletionHookException(exception);
        }
        return job;
    }

    public AsyncJob requireCurrentJob(
            AsyncJobWritebackContext context,
            AsyncJobWritebackOperation requiredOperation,
            Instant receivedAt
    ) {
        var job = lockScopedJob(context);
        requireCurrentJob(job, context, requiredOperation, receivedAt);
        return job;
    }

    private AsyncJob lockScopedJob(AsyncJobWritebackContext context) {
        if (context == null) throw failure(AsyncJobWritebackFailure.UNAUTHORIZED, "writeback context is required");
        var job = repository.findByIdForUpdate(context.tenantId(), context.sourceAppId(), context.jobId())
                .orElseThrow(() -> failure(AsyncJobWritebackFailure.GONE, "async job does not exist"));
        if (job.executionScope() != ExecutionScope.APP || !context.tenantId().equals(job.tenantId())
                || !context.sourceAppId().equals(job.sourceAppId()) || !context.jobId().equals(job.jobId()))
            throw failure(AsyncJobWritebackFailure.FORBIDDEN, "async job writeback scope mismatch");
        return job;
    }

    private static void requireCurrentJob(AsyncJob job, AsyncJobWritebackContext context,
            AsyncJobWritebackOperation requiredOperation, Instant receivedAt) {
        Objects.requireNonNull(requiredOperation, "requiredOperation must not be null");
        Objects.requireNonNull(receivedAt, "receivedAt must not be null");
        AsyncJobInvocationFence.requireIdentity(job, new AsyncJobInvocationLease(context.tenantId(),
                context.sourceAppId(), context.jobId(), context.attempt(), context.invocationCode(),
                context.issuedAt(), context.expiresAt()), receivedAt);
        if (!context.allowedOperations().contains(requiredOperation)) {
            throw failure(AsyncJobWritebackFailure.FORBIDDEN, "writeback operation is not allowed");
        }
    }

    private static Map<String, AsyncJobResultWritebackHandler> indexHandlers(
            List<AsyncJobResultWritebackHandler> handlers
    ) {
        Map<String, AsyncJobResultWritebackHandler> indexed = new LinkedHashMap<>();
        for (AsyncJobResultWritebackHandler handler : List.copyOf(Objects.requireNonNull(
                handlers,
                "handlers must not be null"
        ))) {
            String jobType = requireText(handler.jobType(), "handler jobType");
            if (indexed.putIfAbsent(jobType, handler) != null) {
                throw new IllegalArgumentException("duplicate async job result writeback handler for " + jobType);
            }
        }
        return Map.copyOf(indexed);
    }

    private static AsyncJobStep findStep(AsyncJob job, String stepName) {
        return job.steps().stream()
                .filter(step -> step.stepName().equals(stepName))
                .findFirst()
                .orElse(null);
    }

    private static boolean isExpired(AsyncJob job, Instant now) {
        return job.timeoutAt() != null && !job.timeoutAt().isAfter(now);
    }

    private static boolean isTerminal(AsyncJobStatus status) {
        return status == AsyncJobStatus.SUCCEEDED
                || status == AsyncJobStatus.FAILED
                || status == AsyncJobStatus.CANCELLED
                || status == AsyncJobStatus.TIMEOUT;
    }

    private static String requireEvidenceStepName(String stepName) {
        return requireText(stepName, "evidenceStepName");
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static AsyncJobWritebackException failure(AsyncJobWritebackFailure failure, String message) {
        return new AsyncJobWritebackException(failure, message);
    }
}

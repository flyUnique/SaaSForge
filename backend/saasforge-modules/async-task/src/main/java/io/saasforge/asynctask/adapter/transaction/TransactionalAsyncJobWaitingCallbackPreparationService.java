package io.saasforge.asynctask.adapter.transaction;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobResultOutcome;
import io.saasforge.asynctask.core.AsyncJobResultTransitionService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobStep;
import io.saasforge.asynctask.core.AsyncJobWaitingCallbackPreparation;
import io.saasforge.asynctask.core.AsyncJobWaitingCallbackPreparationRegistry;
import io.saasforge.asynctask.core.AsyncJobWaitingCallbackPrepared;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobWaitingCallbackPreparationCoordinator;
import io.saasforge.asynctask.port.AsyncJobWaitingCallbackPreparationHook;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

public final class TransactionalAsyncJobWaitingCallbackPreparationService
        implements AsyncJobWaitingCallbackPreparationCoordinator {

    private static final int MAX_SAFE_PAYLOAD_BYTES = 16 * 1024;
    private static final Pattern SAFE_CODE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.:-]{0,127}");
    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();
    private static final Set<String> SAFE_TEXT_FIELDS = Set.of(
            "requestcode", "stage", "stagecode", "invocationcode", "receiptcode", "grantcode",
            "filecode", "artifactcode", "artifactrole", "safefilename", "contenttype", "digest",
            "inputdigest", "outputdigest", "checksum", "checksumsha256", "deadline", "deadlineat", "expiresat",
            "processorcode", "processorversion", "functioncode", "invocationmode",
            "profilecode", "profileversion", "contractversion", "idempotencykey"
    );
    private static final Set<String> SAFE_IDENTIFIER_FIELDS = Set.of(
            "requestid", "receiptid", "grantid", "fileid", "artifactid", "profileversionid"
    );
    private static final Set<String> SAFE_INTEGRAL_FIELDS = Set.of(
            "count", "filecount", "artifactcount", "size", "sizebytes", "maximumbytes", "stageattempt",
            "stageorder", "maximumpages", "maximumartifacts", "timeoutseconds", "requestversion"
    );
    private static final Set<String> SAFE_OBJECT_FIELDS = Set.of(
            "artifact", "file", "receipt", "grant", "parameters", "safeparameters"
    );
    private static final Set<String> SAFE_LIST_FIELDS = Set.of(
            "filecodes", "fileids", "artifactcodes", "artifactids", "receipts", "grants", "allowedcontenttypes"
    );

    private final AsyncJobRepository repository;
    private final AsyncJobWaitingCallbackPreparationRegistry registry;
    private final AsyncJobResultTransitionService transitionService;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;

    public TransactionalAsyncJobWaitingCallbackPreparationService(
            AsyncJobRepository repository,
            AsyncJobWaitingCallbackPreparationRegistry registry,
            AsyncJobResultTransitionService transitionService,
            Clock clock,
            TransactionTemplate transactionTemplate
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.registry = Objects.requireNonNull(registry, "registry must not be null");
        this.transitionService = Objects.requireNonNull(transitionService, "transitionService must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.transactionTemplate = Objects.requireNonNull(transactionTemplate, "transactionTemplate must not be null");
    }

    @Override
    public AsyncJob prepare(
            Long tenantId,
            Long jobId,
            int claimedAttempt,
            AsyncJobResult preparedWaitingResult,
            List<AsyncJobStep> handlerSteps
    ) {
        AsyncJob preparedJob = Objects.requireNonNull(transactionTemplate.execute(status -> {
            Instant now = clock.instant();
            AsyncJob job = repository.findByIdForUpdate(
                    Objects.requireNonNull(tenantId, "tenantId must not be null"),
                    Objects.requireNonNull(jobId, "jobId must not be null")
            ).orElseThrow(() -> new IllegalStateException("async job does not exist"));
            long expectedVersionNo = job.versionNo();
            requireCurrentRunningAttempt(job, claimedAttempt, now);
            List<AsyncJobStep> requiredHandlerSteps = List.copyOf(Objects.requireNonNull(
                    handlerSteps,
                    "handlerSteps must not be null"
            ));
            validateHandlerSteps(requiredHandlerSteps);

            if (job.cancellationRequestedAt() != null) {
                AsyncJobWaitingCallbackPrepared.mergeHandlerSteps(job, requiredHandlerSteps, now);
                job.markCancelledAtSafePoint(now);
                if (!repository.updateIfVersionMatches(job, expectedVersionNo)) {
                throw new org.springframework.dao.OptimisticLockingFailureException("async job changed concurrently");
            }
                return job;
            }

            AsyncJobResult requiredResult = Objects.requireNonNull(
                    preparedWaitingResult,
                    "preparedWaitingResult must not be null"
            );
            if (requiredResult.outcome() != AsyncJobResultOutcome.WAITING_CALLBACK
                    || requiredResult.preparation() == null) {
                throw new IllegalArgumentException("prepared result must wait for callback with preparation");
            }
            requireSafePayload(requiredResult.resultPayload(), "resultPayload");
            AsyncJobWaitingCallbackPreparation preparation = requiredResult.preparation();
            requireSafeCode(preparation.preparationCode(), "preparationCode");
            requirePayloadSize(preparation.safePayload(), "preparation safePayload");
            AsyncJobWaitingCallbackPreparationHook hook = registry.resolve(job.jobType());
            hook.validatePreparation(preparation, payload -> validateSafePayloadObject(payload, "preparation safePayload"));
            AsyncJobWaitingCallbackPrepared prepared = Objects.requireNonNull(
                    hook.prepare(job, preparation, now),
                    "preparation hook result must not be null"
            );
            requireSafeCode(prepared.evidenceStepName(), "evidenceStepName");
            requireSafePayload(prepared.safeEvidence(), "prepare evidence");

            AsyncJobWaitingCallbackPrepared.mergeHandlerSteps(job, requiredHandlerSteps, now);
            prepared.mergeEvidence(job, now);
            transitionService.apply(job, requiredResult);
            if (!repository.updateIfVersionMatches(job, expectedVersionNo)) {
                throw new org.springframework.dao.OptimisticLockingFailureException("async job changed concurrently");
            }
            return job;
        }), "transaction returned no async job");
        if (preparedJob.status() == AsyncJobStatus.CANCELLED) {
            transitionService.dispatchCancelledAfterPersistence(preparedJob);
        }
        return preparedJob;
    }

    private static void requireCurrentRunningAttempt(AsyncJob job, int claimedAttempt, Instant now) {
        if (job.status() != AsyncJobStatus.RUNNING) {
            throw new IllegalStateException("async job is not running");
        }
        if (job.attempts() != claimedAttempt) {
            throw new IllegalStateException("async job attempt is not current");
        }
        if (job.timeoutAt() == null) {
            throw new IllegalStateException("async job timeout is required");
        }
        if (!job.timeoutAt().isAfter(now)) {
            throw new IllegalStateException("async job has timed out");
        }
    }

    private static void validateHandlerSteps(List<AsyncJobStep> handlerSteps) {
        for (AsyncJobStep step : handlerSteps) {
            AsyncJobStep requiredStep = Objects.requireNonNull(step, "handler step must not be null");
            requireSafeCode(requiredStep.stepName(), "handler step name");
            requireSafePayload(requiredStep.resultPayload(), "handler step payload");
        }
    }

    private static void requireSafeCode(String value, String name) {
        if (value == null || !SAFE_CODE.matcher(value).matches()) {
            throw new IllegalArgumentException(name + " must match " + SAFE_CODE.pattern());
        }
    }

    private static void requireSafePayload(Map<String, Object> payload, String name) {
        Objects.requireNonNull(payload, name + " must not be null");
        validateSafePayloadObject(payload, name);
        requirePayloadSize(payload, name);
    }

    private static void requirePayloadSize(Map<String, Object> payload, String name) {
        try {
            if (OBJECT_MAPPER.writeValueAsBytes(payload).length > MAX_SAFE_PAYLOAD_BYTES) {
                throw new IllegalArgumentException(name + " must not exceed " + MAX_SAFE_PAYLOAD_BYTES + " bytes");
            }
        } catch (JacksonException exception) {
            throw new IllegalArgumentException(name + " must be JSON serializable", exception);
        }
    }

    private static void validateSafePayloadObject(Map<?, ?> payload, String location) {
        for (Map.Entry<?, ?> entry : payload.entrySet()) {
            if (!(entry.getKey() instanceof String key) || key.isBlank()) {
                throw unsafePayload(location);
            }
            String normalizedKey = key.toLowerCase(java.util.Locale.ROOT);
            Object value = entry.getValue();
            String fieldLocation = location + "." + key;
            if (SAFE_TEXT_FIELDS.contains(normalizedKey)) {
                if (!(value instanceof String)) {
                    throw unsafePayload(fieldLocation);
                }
                continue;
            }
            if (SAFE_IDENTIFIER_FIELDS.contains(normalizedKey)) {
                if (!(value instanceof String) && !isIntegral(value)) {
                    throw unsafePayload(fieldLocation);
                }
                continue;
            }
            if (SAFE_INTEGRAL_FIELDS.contains(normalizedKey)) {
                if (!isIntegral(value)) {
                    throw unsafePayload(fieldLocation);
                }
                continue;
            }
            if (SAFE_OBJECT_FIELDS.contains(normalizedKey)) {
                if (!(value instanceof Map<?, ?> nested)) {
                    throw unsafePayload(fieldLocation);
                }
                validateSafePayloadObject(nested, fieldLocation);
                continue;
            }
            if (SAFE_LIST_FIELDS.contains(normalizedKey)) {
                if (!(value instanceof Collection<?> values)) {
                    throw unsafePayload(fieldLocation);
                }
                for (Object item : values) {
                    validateSafeListItem(item, fieldLocation);
                }
                continue;
            }
            throw unsafePayload(fieldLocation);
        }
    }

    private static void validateSafeListItem(Object item, String location) {
        if (item instanceof String || isIntegral(item)) {
            return;
        }
        if (item instanceof Map<?, ?> nested) {
            validateSafePayloadObject(nested, location);
            return;
        }
        throw unsafePayload(location);
    }

    private static boolean isIntegral(Object value) {
        return value instanceof Byte
                || value instanceof Short
                || value instanceof Integer
                || value instanceof Long
                || value instanceof java.math.BigInteger;
    }

    private static IllegalArgumentException unsafePayload(String location) {
        return new IllegalArgumentException(location + " contains an unsafe field or value");
    }
}

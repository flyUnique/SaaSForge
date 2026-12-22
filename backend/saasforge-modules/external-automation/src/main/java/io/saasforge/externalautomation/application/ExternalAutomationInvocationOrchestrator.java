package io.saasforge.externalautomation.application;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.core.AsyncJobStep;
import io.saasforge.asynctask.core.AsyncJobStepStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.externalautomation.adapter.managedfunction.ExternalSiteOperationDefinitionProvider;
import io.saasforge.externalautomation.port.ExternalAutomationExecutionRequest;
import io.saasforge.externalautomation.port.ExternalAutomationExecutionResult;
import io.saasforge.externalautomation.port.ExternalAutomationInvocationPort;
import io.saasforge.externalautomation.port.ExternalAutomationInvocationOutcome;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeCommand;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeResult;
import io.saasforge.managedfunction.application.ManagedFunctionRoutePlan;
import io.saasforge.managedfunction.application.ManagedFunctionRouteSelector;
import io.saasforge.managedfunction.application.ManagedFunctionRouteSource;
import io.saasforge.managedfunction.application.ManagedFunctionService;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.InvocationMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Delegates external-automation invocations to {@link ManagedFunctionService} while preserving
 * async-job submission evidence: a prepare step is always persisted before the managed-function
 * call, and a submit step records the terminal outcome. Site fields never appear outside the
 * managed {@code input} map.
 *
 * <p>Routing itself is fully owned by {@link ManagedFunctionService}; this class independently
 * recomputes the same route plan (deterministic function of functionCode + invocationCode) only
 * to record target evidence before the network call happens.</p>
 */
public final class ExternalAutomationInvocationOrchestrator implements ExternalAutomationInvocationPort {

    public static final String FUNCTION_CODE = ExternalSiteOperationDefinitionProvider.FUNCTION_CODE;

    private static final Logger log = LoggerFactory.getLogger(ExternalAutomationInvocationOrchestrator.class);
    private static final Base64.Encoder BASE64_URL = Base64.getUrlEncoder().withoutPadding();

    private final AsyncJobRepository jobRepository;
    private final AsyncJobProgressService progressService;
    private final ManagedFunctionService managedFunctionService;
    private final ManagedFunctionRouteSource routeSource;
    private final ManagedFunctionRouteSelector managedFunctionRouteSelector;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final SecureRandom secureRandom;

    public ExternalAutomationInvocationOrchestrator(
            AsyncJobRepository jobRepository,
            AsyncJobProgressService progressService,
            ManagedFunctionService managedFunctionService,
            ManagedFunctionRouteSource routeSource,
            ManagedFunctionRouteSelector managedFunctionRouteSelector,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this(
                jobRepository,
                progressService,
                managedFunctionService,
                routeSource,
                managedFunctionRouteSelector,
                objectMapper,
                clock,
                new SecureRandom()
        );
    }

    ExternalAutomationInvocationOrchestrator(
            AsyncJobRepository jobRepository,
            AsyncJobProgressService progressService,
            ManagedFunctionService managedFunctionService,
            ManagedFunctionRouteSource routeSource,
            ManagedFunctionRouteSelector managedFunctionRouteSelector,
            ObjectMapper objectMapper,
            Clock clock,
            SecureRandom secureRandom
    ) {
        this.jobRepository = Objects.requireNonNull(jobRepository, "jobRepository must not be null");
        this.progressService = Objects.requireNonNull(progressService, "progressService must not be null");
        this.managedFunctionService = Objects.requireNonNull(managedFunctionService, "managedFunctionService must not be null");
        this.routeSource = Objects.requireNonNull(routeSource, "routeSource must not be null");
        this.managedFunctionRouteSelector = Objects.requireNonNull(managedFunctionRouteSelector, "managedFunctionRouteSelector must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.secureRandom = Objects.requireNonNull(secureRandom, "secureRandom must not be null");
    }

    @Override
    public ExternalAutomationInvocationOutcome invoke(AsyncJob job, ExternalAutomationExecutionRequest executionRequest) {
        Objects.requireNonNull(job, "job must not be null");
        Objects.requireNonNull(executionRequest, "executionRequest must not be null");

        AsyncJob current = jobRepository.findByIdForUpdate(job.tenantId(), job.jobId())
                .orElseThrow(() -> new IllegalStateException("async job does not exist"));
        int attempt = current.attempts();
        if (attempt < 1) {
            throw new IllegalStateException("external automation invocation requires a running async job attempt");
        }

        Map<String, Object> input = toInput(executionRequest);
        String requestDigest = requestDigest(input);
        String prepareStepName = prepareStepName(attempt);
        String submitStepName = submitStepName(attempt);
        AsyncJobStep prepareStep = findStep(current, prepareStepName);

        if (prepareStep != null) {
            String existingDigest = textValue(prepareStep.resultPayload(), "requestDigest");
            if (!requestDigest.equals(existingDigest)) {
                throw new IllegalStateException("request digest conflicts with existing attempt evidence");
            }
            AsyncJobStep submitStep = findStep(current, submitStepName);
            if (submitStep != null) {
                ExternalAutomationInvocationOutcome recovered = recoverTerminalOutcome(submitStep);
                logRecoveredOutcome(current, submitStepName, recovered);
                return recovered;
            }
            return recordAcceptanceUnknownForUnmatchedPrepare(current, submitStepName, prepareStep);
        }

        // Defends the "prepare before network" invariant across naming-scheme changes: if any
        // other prepare-cloud-function step exists for this attempt (e.g. left over from a prior
        // routing/candidate scheme), we cannot be certain the network call was never sent, so we
        // must not invoke again.
        AsyncJobStep unmatchedPrepareStep = findStepByPrefix(current, preparePrefix(attempt), prepareStepName);
        if (unmatchedPrepareStep != null) {
            String derivedSubmitStepName = toSubmitStepName(unmatchedPrepareStep.stepName());
            return recordAcceptanceUnknownForUnmatchedPrepare(current, derivedSubmitStepName, unmatchedPrepareStep);
        }

        Long sourceAppId = current.sourceAppId();
        if (sourceAppId == null) {
            throw new IllegalStateException("external automation invocation requires sourceAppId");
        }
        String invocationCode = newInvocationCode();
        long appId = sourceAppId;
        List<ManagedFunctionTargetSnapshot> targets = routeSource.targetSnapshots(appId, FUNCTION_CODE);
        ManagedFunctionRoutePlan routePlan = managedFunctionRouteSelector.select(FUNCTION_CODE, invocationCode, targets);
        ManagedFunctionTargetSnapshot target = routePlan.primary();

        progressService.updateStepResult(
                current,
                prepareStepName,
                AsyncJobStepStatus.SUCCEEDED,
                evidencePayload(invocationCode, requestDigest, target),
                null
        );
        log.info(
                "externalAutomationPrepared tenantId={} jobId={} attempt={} functionCode={} targetCode={} invocationMode={} traceId={}",
                current.tenantId(),
                current.jobId(),
                attempt,
                FUNCTION_CODE,
                target.code(),
                target.invocationMode(),
                current.traceId()
        );

        ManagedFunctionInvokeCommand command = new ManagedFunctionInvokeCommand(
                FUNCTION_CODE,
                target.invocationMode(),
                input,
                invocationCode,
                String.valueOf(current.jobId()),
                String.valueOf(current.tenantId()),
                String.valueOf(appId),
                current.traceId()
        );

        ExternalAutomationInvocationOutcome outcome;
        long startedNanos = System.nanoTime();
        try {
            outcome = toOutcome(managedFunctionService.invokeSelected(command, target), target.invocationMode());
        } catch (IllegalArgumentException exception) {
            outcome = toRejected(exception);
        } catch (RuntimeException exception) {
            outcome = new ExternalAutomationInvocationOutcome.AcceptanceUnknown(
                    "external automation invocation outcome is unknown",
                    target.invocationMode()
            );
        }
        logInvocationOutcome(current, attempt, target, outcome, startedNanos);

        persistSubmitEvidence(current, submitStepName, invocationCode, requestDigest, target, outcome);
        return outcome;
    }

    private ExternalAutomationInvocationOutcome.AcceptanceUnknown recordAcceptanceUnknownForUnmatchedPrepare(
            AsyncJob job,
            String submitStepName,
            AsyncJobStep prepareStep
    ) {
        ExternalAutomationInvocationOutcome.AcceptanceUnknown outcome =
                new ExternalAutomationInvocationOutcome.AcceptanceUnknown(
                        "previous prepared invocation may have been sent",
                        invocationMode(prepareStep)
                );
        Map<String, Object> payload = new LinkedHashMap<>(prepareStep.resultPayload());
        payload.put("submissionState", "ACCEPTANCE_UNKNOWN");
        progressService.updateStepResult(job, submitStepName, AsyncJobStepStatus.FAILED, payload, outcome.safeErrorSummary());
        log.warn(
                "externalAutomationRecovered tenantId={} jobId={} attempt={} functionCode={} submitStepName={} outcome={} invocationMode={} traceId={}",
                job.tenantId(),
                job.jobId(),
                job.attempts(),
                FUNCTION_CODE,
                submitStepName,
                outcomeName(outcome),
                outcome.invocationMode(),
                job.traceId()
        );
        return outcome;
    }

    private static void logRecoveredOutcome(
            AsyncJob job,
            String submitStepName,
            ExternalAutomationInvocationOutcome outcome
    ) {
        log.info(
                "externalAutomationRecovered tenantId={} jobId={} attempt={} functionCode={} submitStepName={} outcome={} invocationMode={} traceId={}",
                job.tenantId(),
                job.jobId(),
                job.attempts(),
                FUNCTION_CODE,
                submitStepName,
                outcomeName(outcome),
                invocationMode(outcome),
                job.traceId()
        );
    }

    private static void logInvocationOutcome(
            AsyncJob job,
            int attempt,
            ManagedFunctionTargetSnapshot target,
            ExternalAutomationInvocationOutcome outcome,
            long startedNanos
    ) {
        long durationMs = (System.nanoTime() - startedNanos) / 1_000_000L;
        if (outcome instanceof ExternalAutomationInvocationOutcome.AcceptanceUnknown
                || outcome instanceof ExternalAutomationInvocationOutcome.Rejected) {
            log.warn(
                    "externalAutomationInvoked tenantId={} jobId={} attempt={} functionCode={} targetCode={} invocationMode={} outcome={} durationMs={} traceId={}",
                    job.tenantId(),
                    job.jobId(),
                    attempt,
                    FUNCTION_CODE,
                    target.code(),
                    target.invocationMode(),
                    outcomeName(outcome),
                    durationMs,
                    job.traceId()
            );
            return;
        }
        log.info(
                "externalAutomationInvoked tenantId={} jobId={} attempt={} functionCode={} targetCode={} invocationMode={} outcome={} durationMs={} traceId={}",
                job.tenantId(),
                job.jobId(),
                attempt,
                FUNCTION_CODE,
                target.code(),
                target.invocationMode(),
                outcomeName(outcome),
                durationMs,
                job.traceId()
        );
    }

    private static String outcomeName(ExternalAutomationInvocationOutcome outcome) {
        if (outcome instanceof ExternalAutomationInvocationOutcome.Completed) {
            return "COMPLETED";
        }
        if (outcome instanceof ExternalAutomationInvocationOutcome.Accepted) {
            return "ACCEPTED";
        }
        if (outcome instanceof ExternalAutomationInvocationOutcome.AcceptanceUnknown) {
            return "ACCEPTANCE_UNKNOWN";
        }
        if (outcome instanceof ExternalAutomationInvocationOutcome.Rejected) {
            return "REJECTED";
        }
        return "UNKNOWN";
    }

    private static InvocationMode invocationMode(ExternalAutomationInvocationOutcome outcome) {
        if (outcome instanceof ExternalAutomationInvocationOutcome.Accepted accepted) {
            return accepted.invocationMode();
        }
        if (outcome instanceof ExternalAutomationInvocationOutcome.AcceptanceUnknown unknown) {
            return unknown.invocationMode();
        }
        return InvocationMode.SYNC;
    }

    private ExternalAutomationInvocationOutcome toOutcome(
            ManagedFunctionInvokeResult result,
            InvocationMode invocationMode
    ) {
        return switch (result.executionStatus()) {
            case COMPLETED -> new ExternalAutomationInvocationOutcome.Completed(toExecutionResult(result.output()));
            case ACCEPTED -> new ExternalAutomationInvocationOutcome.Accepted(
                    result.runtimeRequestId(),
                    Instant.now(clock),
                    invocationMode
            );
            case FAILED -> mapFailed(result.error(), invocationMode);
        };
    }

    private static ExternalAutomationInvocationOutcome mapFailed(
            ManagedFunctionInvokeResult.ManagedFunctionError error,
            InvocationMode invocationMode
    ) {
        if (error.retryable()) {
            return new ExternalAutomationInvocationOutcome.AcceptanceUnknown(error.message(), invocationMode);
        }
        return new ExternalAutomationInvocationOutcome.Rejected(error.code(), error.message());
    }

    private ExternalAutomationExecutionResult toExecutionResult(Map<String, Object> output) {
        return objectMapper.convertValue(output, ExternalAutomationExecutionResult.class);
    }

    private static ExternalAutomationInvocationOutcome.Rejected toRejected(IllegalArgumentException exception) {
        String message = exception.getMessage() == null
                ? "external automation invocation was rejected"
                : exception.getMessage();
        int separator = message.indexOf(':');
        String code = separator > 0 ? message.substring(0, separator).trim() : "MANAGED_FUNCTION_REJECTED";
        return new ExternalAutomationInvocationOutcome.Rejected(code, message);
    }

    private void persistSubmitEvidence(
            AsyncJob job,
            String submitStepName,
            String invocationCode,
            String requestDigest,
            ManagedFunctionTargetSnapshot target,
            ExternalAutomationInvocationOutcome outcome
    ) {
        Map<String, Object> payload = evidencePayload(invocationCode, requestDigest, target);
        String errorMessage = null;
        AsyncJobStepStatus status;
        if (outcome instanceof ExternalAutomationInvocationOutcome.Accepted accepted) {
            payload.put("submissionState", "ACCEPTED");
            putIfNotNull(payload, "providerRequestId", accepted.providerRequestId());
            payload.put("acceptedAt", accepted.acceptedAt().toString());
            status = AsyncJobStepStatus.SUCCEEDED;
        } else if (outcome instanceof ExternalAutomationInvocationOutcome.Completed) {
            payload.put("submissionState", "COMPLETED");
            status = AsyncJobStepStatus.SUCCEEDED;
        } else if (outcome instanceof ExternalAutomationInvocationOutcome.AcceptanceUnknown unknown) {
            payload.put("submissionState", "ACCEPTANCE_UNKNOWN");
            errorMessage = unknown.safeErrorSummary();
            status = AsyncJobStepStatus.FAILED;
        } else if (outcome instanceof ExternalAutomationInvocationOutcome.Rejected rejected) {
            payload.put("submissionState", "REJECTED");
            payload.put("safeErrorCode", rejected.safeErrorCode());
            errorMessage = rejected.safeErrorSummary();
            status = AsyncJobStepStatus.FAILED;
        } else {
            throw new IllegalStateException("unsupported external automation invocation outcome");
        }
        progressService.updateStepResult(job, submitStepName, status, payload, errorMessage);
    }

    private static ExternalAutomationInvocationOutcome recoverTerminalOutcome(AsyncJobStep submitStep) {
        String state = submissionState(submitStep);
        return switch (state) {
            case "ACCEPTED" -> recoverAcceptedOutcome(submitStep);
            case "REJECTED" -> recoverRejectedOutcome(submitStep);
            default -> acceptanceUnknown(submitStep);
        };
    }

    private static ExternalAutomationInvocationOutcome recoverAcceptedOutcome(AsyncJobStep submitStep) {
        Object providerRequestId = submitStep.resultPayload().get("providerRequestId");
        if (providerRequestId != null && !(providerRequestId instanceof String)) {
            return acceptanceUnknown(submitStep);
        }
        try {
            return new ExternalAutomationInvocationOutcome.Accepted(
                    (String) providerRequestId,
                    Instant.parse(textValue(submitStep.resultPayload(), "acceptedAt")),
                    invocationMode(submitStep)
            );
        } catch (RuntimeException exception) {
            return acceptanceUnknown(submitStep);
        }
    }

    private static ExternalAutomationInvocationOutcome recoverRejectedOutcome(AsyncJobStep submitStep) {
        try {
            String safeErrorCode = textValue(submitStep.resultPayload(), "safeErrorCode");
            String safeErrorSummary = submitStep.errorMessage();
            if (safeErrorSummary == null || safeErrorSummary.isBlank()) {
                safeErrorSummary = "external automation invocation was rejected";
            }
            return new ExternalAutomationInvocationOutcome.Rejected(safeErrorCode, safeErrorSummary);
        } catch (RuntimeException exception) {
            return acceptanceUnknown(submitStep);
        }
    }

    private static ExternalAutomationInvocationOutcome.AcceptanceUnknown acceptanceUnknown(AsyncJobStep submitStep) {
        String safeErrorSummary = submitStep.errorMessage();
        if (safeErrorSummary == null || safeErrorSummary.isBlank()) {
            safeErrorSummary = "previous external automation invocation outcome is unknown";
        }
        return new ExternalAutomationInvocationOutcome.AcceptanceUnknown(safeErrorSummary, invocationMode(submitStep));
    }

    private static InvocationMode invocationMode(AsyncJobStep step) {
        Object value = step.resultPayload().get("invocationMode");
        if (value instanceof String text && !text.isBlank()) {
            return InvocationMode.valueOf(text);
        }
        // Evidence without mode predates SYNC/ASYNC distinction; keep writeback-wait semantics.
        return InvocationMode.ASYNC;
    }

    private static String submissionState(AsyncJobStep submitStep) {
        Object value = submitStep.resultPayload().get("submissionState");
        return value instanceof String text && !text.isBlank() ? text : "UNKNOWN";
    }

    private Map<String, Object> toInput(ExternalAutomationExecutionRequest executionRequest) {
        return objectMapper.convertValue(executionRequest, new TypeReference<Map<String, Object>>() { });
    }

    private String requestDigest(Map<String, Object> input) {
        try {
            Map<String, Object> digestSource = new TreeMap<>();
            digestSource.put("functionCode", FUNCTION_CODE);
            digestSource.put("input", canonical(input));
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(objectMapper.writeValueAsBytes(digestSource));
            return "sha256:" + BASE64_URL.encodeToString(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        } catch (Exception exception) {
            throw new IllegalStateException("external automation request digest cannot be calculated", exception);
        }
    }

    private static Object canonical(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> sorted = new TreeMap<>();
            map.forEach((key, nested) -> sorted.put(String.valueOf(key), canonical(nested)));
            return sorted;
        }
        if (value instanceof List<?> list) {
            return list.stream().map(ExternalAutomationInvocationOrchestrator::canonical).toList();
        }
        return value;
    }

    private static Map<String, Object> evidencePayload(
            String invocationCode,
            String requestDigest,
            ManagedFunctionTargetSnapshot target
    ) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("invocationCode", invocationCode);
        payload.put("functionCode", FUNCTION_CODE);
        payload.put("requestDigest", requestDigest);
        payload.put("targetCode", target.code());
        payload.put("transport", target.transport().name());
        payload.put("invocationMode", target.invocationMode().name());
        payload.put("routeConfigVersion", target.routeConfigVersion());
        return payload;
    }

    private String newInvocationCode() {
        byte[] value = new byte[16];
        secureRandom.nextBytes(value);
        return BASE64_URL.encodeToString(value);
    }

    private static String textValue(Map<String, Object> payload, String key) {
        Object value = payload.get(key);
        if (!(value instanceof String text) || text.isBlank()) {
            throw new IllegalStateException("attempt invocation evidence is invalid");
        }
        return text;
    }

    private static void putIfNotNull(Map<String, Object> payload, String key, Object value) {
        if (value != null) {
            payload.put(key, value);
        }
    }

    private static AsyncJobStep findStep(AsyncJob job, String stepName) {
        return job.steps().stream()
                .filter(step -> stepName.equals(step.stepName()))
                .findFirst()
                .orElse(null);
    }

    private static AsyncJobStep findStepByPrefix(AsyncJob job, String prefix, String excludingExactName) {
        return job.steps().stream()
                .filter(step -> step.stepName().startsWith(prefix) && !step.stepName().equals(excludingExactName))
                .findFirst()
                .orElse(null);
    }

    private static String prepareStepName(int attempt) {
        return preparePrefix(attempt) + "1";
    }

    private static String submitStepName(int attempt) {
        return "submit-cloud-function-" + attempt + "-1";
    }

    private static String preparePrefix(int attempt) {
        return "prepare-cloud-function-" + attempt + "-";
    }

    private static String toSubmitStepName(String prepareStepName) {
        return "submit-" + prepareStepName.substring("prepare-".length());
    }
}

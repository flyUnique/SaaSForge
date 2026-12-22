package io.saasforge.ai.adapter.asynctask;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.adapter.provider.ProviderException;
import io.saasforge.ai.application.AiAccessDeniedException;
import io.saasforge.ai.application.AiInvocationClaimResult;
import io.saasforge.ai.application.AiInvocationLifecycleCommands;
import io.saasforge.ai.application.AiInvocationLifecycleService;
import io.saasforge.ai.application.AiOutputValidationException;
import io.saasforge.ai.core.AiInvocation;
import io.saasforge.ai.port.AiInvocationRepository;
import io.saasforge.ai.port.AiMessage;
import io.saasforge.ai.port.AiModelInvocationContext;
import io.saasforge.ai.port.AiModelProfileCapabilityResolver;
import io.saasforge.ai.port.AiModelProvider;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.ai.port.AiOutputValidator;
import io.saasforge.ai.port.AiToolChoiceMode;
import io.saasforge.ai.port.AiResolvedModelProfile;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.port.AsyncJobHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class AiAsyncJobHandler implements AsyncJobHandler {

    private static final Logger log = LoggerFactory.getLogger(AiAsyncJobHandler.class);
    public static final String JOB_TYPE = "ai_invocation";

    public static final class Attempt implements io.saasforge.common.http.ProviderHttpCredentials.Attempt {
        private final AsyncJob job;
        private final AiInvocationClaimResult.Claimed claim;

        private Attempt(AsyncJob job, AiInvocationClaimResult.Claimed claim) {
            this.job = job;
            this.claim = claim;
        }

        public AsyncJob job() { return job; }
        public AiInvocationClaimResult.Claimed claim() { return claim; }
        @Override public Long sourceAppId() { return job.sourceAppId(); }
        @Override public Long tenantId() { return job.tenantId(); }
        @Override public java.time.Instant deadline() { return claim.leaseExpiresAt(); }
    }

    private final AiInvocationRepository invocationRepository;
    private final AiInvocationLifecycleService lifecycleService;
    private final AiModelProfileCapabilityResolver profileResolver;
    private final AiOutputValidator outputValidator;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public AiAsyncJobHandler(
            AiInvocationRepository invocationRepository,
            AiInvocationLifecycleService lifecycleService,
            AiModelProfileCapabilityResolver profileResolver,
            AiOutputValidator outputValidator,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.invocationRepository = Objects.requireNonNull(invocationRepository, "invocationRepository must not be null");
        this.lifecycleService = Objects.requireNonNull(lifecycleService, "lifecycleService must not be null");
        this.profileResolver = Objects.requireNonNull(profileResolver, "profileResolver must not be null");
        this.outputValidator = Objects.requireNonNull(outputValidator, "outputValidator must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public String jobType() {
        return JOB_TYPE;
    }

    @Override
    public AsyncJobResult handle(AsyncJob job) {
        Objects.requireNonNull(job, "job must not be null");
        Long invocationId = AiInvocationJobPayload.invocationId(job);
        AiInvocationClaimResult claimResult = lifecycleService.claimAsyncAttempt(new AiInvocationLifecycleCommands.ClaimAsyncAttempt(
                job.sourceAppId(),
                job.tenantId(),
                invocationId,
                job.jobId(),
                Duration.ofSeconds(90)
        ));
        if (claimResult instanceof AiInvocationClaimResult.Replay replay) {
            return replayResult(replay.invocation().id());
        }
        if (claimResult instanceof AiInvocationClaimResult.RedactedReplay redactedReplay) {
            return replayResult(redactedReplay.invocationId());
        }
        if (claimResult instanceof AiInvocationClaimResult.TerminalFailure terminalFailure) {
            return AsyncJobResult.permanentFailure(nullToDefault(
                    terminalFailure.safeErrorCode(),
                    "AI_INVOCATION_FAILED"
            ));
        }
        if (claimResult instanceof AiInvocationClaimResult.InProgress) {
            return AsyncJobResult.failure("AI_INVOCATION_IN_PROGRESS");
        }
        AiInvocationClaimResult.Claimed claimed = (AiInvocationClaimResult.Claimed) claimResult;
        try {
            AiInvocation invocation = invocationRepository.findById(job.sourceAppId(), job.tenantId(), invocationId)
                    .orElseThrow(() -> new IllegalArgumentException("AI invocation not found"));
            JsonNode input = lifecycleService.revealRequest(invocation);
            String modelProfileCode = requiredText(input, "modelProfileCode");
            AiResolvedModelProfile resolvedProfile = profileResolver.resolve(job.sourceAppId(), modelProfileCode);
            AiModelProvider provider = resolvedProfile.provider();
            AiModelResponse response = provider.generate(new AiModelRequest(
                    modelProfileCode,
                    requiredText(input, "modelName"),
                    List.of(
                            AiMessage.systemText(requiredText(input, "systemPrompt")),
                            AiMessage.userText(requiredText(input, "userPrompt"))
                    ),
                    input.path("temperature").asDouble(),
                    input.path("maxOutputTokens").asInt(),
                    Duration.ofMillis(input.path("timeoutMillis").asLong()),
                    input.path("outputJsonSchema"),
                    List.of(),
                    AiToolChoiceMode.NONE,
                    new AiModelInvocationContext(job.sourceAppId(), job.tenantId(), job.traceId(), new Attempt(job, claimed))
            ));
            outputValidator.validate(response.output(), writeJson(input.path("outputJsonSchema")));
            lifecycleService.complete(new AiInvocationLifecycleCommands.Complete(
                    job.sourceAppId(),
                    job.tenantId(),
                    invocationId,
                    claimed.attemptNo(),
                    response.output(),
                    summary(response),
                    response.providerRequestId()
            ));
            return AsyncJobResult.success(Map.of(
                    "invocationId", invocationId.toString(),
                    "provider", provider.providerCode(),
                    "providerRequestId", nullToEmpty(response.providerRequestId()),
                    "outputFieldCount", response.output().isObject() ? response.output().size() : 1
            ));
        } catch (ProviderException ex) {
            logAiInvocationFailure(job, invocationId, claimed.attemptNo(), ex.code(), ex.retryable(), ex);
            fail(job, invocationId, claimed.attemptNo(), ex.code(), ex.retryable(), ex);
            return ex.retryable()
                    ? AsyncJobResult.failure(failureMessage(ex.code(), ex))
                    : AsyncJobResult.permanentFailure(failureMessage(ex.code(), ex));
        } catch (AiOutputValidationException | AiAccessDeniedException | IllegalArgumentException ex) {
            String code = errorCode(ex);
            logAiInvocationFailure(job, invocationId, claimed.attemptNo(), code, false, ex);
            fail(job, invocationId, claimed.attemptNo(), code, false, ex);
            return AsyncJobResult.permanentFailure(failureMessage(code, ex));
        } catch (RuntimeException ex) {
            String code = "AI_ASYNC_INVOCATION_FAILED";
            logAiInvocationFailure(job, invocationId, claimed.attemptNo(), code, true, ex);
            fail(job, invocationId, claimed.attemptNo(), code, true, ex);
            return AsyncJobResult.failure(failureMessage(code, ex));
        }
    }

    private void fail(
            AsyncJob job,
            Long invocationId,
            int attemptNo,
            String errorCode,
            boolean retryable,
            RuntimeException error
    ) {
        AiInvocationLifecycleCommands.Fail command = new AiInvocationLifecycleCommands.Fail(
                job.sourceAppId(),
                job.tenantId(),
                invocationId,
                attemptNo,
                errorCode,
                failureSummary(errorCode, retryable, error),
                Duration.ofSeconds(30)
        );
        if (retryable) {
            lifecycleService.retryableFailure(command);
        } else {
            lifecycleService.permanentFailure(command);
        }
    }

    private AsyncJobResult replayResult(Long invocationId) {
        return AsyncJobResult.success(Map.of(
                "invocationId", invocationId.toString(),
                "provider", "",
                "providerRequestId", "",
                "outputFieldCount", 0
        ));
    }

    private String summary(AiModelResponse response) {
        tools.jackson.databind.node.ObjectNode summary = objectMapper.createObjectNode();
        summary.put("outputFieldCount", response.output().isObject() ? response.output().size() : 1);
        summary.put("promptTokens", response.promptTokens());
        summary.put("completionTokens", response.completionTokens());
        return writeJson(summary);
    }

    private String failureSummary(String errorCode, boolean retryable, RuntimeException error) {
        tools.jackson.databind.node.ObjectNode summary = objectMapper.createObjectNode();
        summary.put("status", "FAILED");
        summary.put("errorCode", errorCode);
        summary.put("retryable", retryable);
        if (error.getMessage() != null && !error.getMessage().isBlank()) {
            summary.put("errorMessage", error.getMessage());
        }
        summary.put("exceptionType", error.getClass().getName());
        Throwable cause = error.getCause();
        if (cause != null) {
            summary.put("causeType", cause.getClass().getName());
            if (cause.getMessage() != null && !cause.getMessage().isBlank()) {
                summary.put("causeMessage", cause.getMessage());
            }
        }
        return writeJson(summary);
    }

    private static void logAiInvocationFailure(
            AsyncJob job,
            Long invocationId,
            int attemptNo,
            String errorCode,
            boolean retryable,
            RuntimeException error
    ) {
        log.warn(
                "aiAsyncInvocationFailed tenantId={} sourceAppId={} asyncJobId={} invocationId={} "
                        + "attempt={} errorCode={} retryable={} errorMessage={} traceId={}",
                job.tenantId(),
                job.sourceAppId(),
                job.jobId(),
                invocationId,
                attemptNo,
                errorCode,
                retryable,
                error.getMessage(),
                job.traceId(),
                error
        );
    }

    private static String failureMessage(String errorCode, RuntimeException error) {
        String message = normalize(error.getMessage());
        if (message == null) {
            return errorCode;
        }
        String baseMessage = errorCode.equals(message) ? errorCode : errorCode + ": " + message;
        String causeMessage = error.getCause() == null ? null : normalize(error.getCause().getMessage());
        if (isGenericInvocationFailure(errorCode, message)
                && causeMessage != null
                && !causeMessage.equals(message)) {
            return baseMessage + "; cause=" + causeMessage;
        }
        return baseMessage;
    }

    private static boolean isGenericInvocationFailure(String errorCode, String message) {
        return "AI_INVOCATION_FAILED".equals(errorCode) && "AI invocation failed".equals(message);
    }

    private static String normalize(String message) {
        if (message == null || message.isBlank()) {
            return null;
        }
        return message.trim();
    }

    private String writeJson(JsonNode value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException ex) {
            throw new IllegalStateException("AI output cannot be serialized", ex);
        }
    }

    private static String requiredText(JsonNode node, String fieldName) {
        String value = node.path(fieldName).asText(null);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }

    private static String errorCode(RuntimeException error) {
        if (error instanceof AiOutputValidationException validationException) {
            return validationException.errorCode();
        }
        if (error instanceof AiAccessDeniedException accessDeniedException) {
            return accessDeniedException.errorCode();
        }
        return "AI_ASYNC_INPUT_INVALID";
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String nullToDefault(String value, String defaultValue) {
        return value == null || value.isBlank() ? defaultValue : value;
    }
}

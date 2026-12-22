package io.saasforge.ai.application;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.ai.adapter.asynctask.AiAsyncJobHandler;
import io.saasforge.ai.adapter.provider.ProviderException;
import io.saasforge.ai.autoconfigure.AiProperties;
import io.saasforge.ai.core.AiDataClassification;
import io.saasforge.ai.core.AiExecutionMode;
import io.saasforge.ai.core.AiInvocation;
import io.saasforge.ai.core.AiInvocationType;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.core.AiPromptTemplate;
import io.saasforge.ai.core.AiUseCase;
import io.saasforge.ai.port.AiMessage;
import io.saasforge.ai.port.AiModelInvocationContext;
import io.saasforge.ai.port.AiModelProfileCapabilityResolver;
import io.saasforge.ai.port.AiModelProvider;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.ai.port.AiOutputValidator;
import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiResolvedModelProfile;
import io.saasforge.ai.port.AiToolChoiceMode;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class AiExecutionService {

    private static final int MAX_VARIABLE_PAYLOAD_BYTES = 64 * 1024;
    private static final Pattern TEMPLATE_VARIABLE = Pattern.compile("\\{\\{\\s*([A-Za-z][A-Za-z0-9_]*)\\s*}}");
    private static final Logger log = LoggerFactory.getLogger(AiExecutionService.class);

    private final AiUseCaseRepository useCaseRepository;
    private final AiPromptTemplateRepository templateRepository;
    private final AiInvocationLifecycleService lifecycleService;
    private final AiModelProfileCapabilityResolver modelProfileResolver;
    private final AiOutputValidator outputValidator;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final AiProperties properties;
    private final AsyncJobService asyncJobService;

    public AiExecutionService(
            AiUseCaseRepository useCaseRepository,
            AiPromptTemplateRepository templateRepository,
            AiInvocationLifecycleService lifecycleService,
            AiModelProfileCapabilityResolver modelProfileResolver,
            AiOutputValidator outputValidator,
            ObjectMapper objectMapper,
            Clock clock,
            AiProperties properties,
            AsyncJobService asyncJobService
    ) {
        this.useCaseRepository = Objects.requireNonNull(useCaseRepository, "useCaseRepository must not be null");
        this.templateRepository = Objects.requireNonNull(templateRepository, "templateRepository must not be null");
        this.lifecycleService = Objects.requireNonNull(lifecycleService, "lifecycleService must not be null");
        this.modelProfileResolver = Objects.requireNonNull(modelProfileResolver, "modelProfileResolver must not be null");
        this.outputValidator = Objects.requireNonNull(outputValidator, "outputValidator must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.asyncJobService = asyncJobService;
    }

    public AiExecutionResult execute(ExecuteAiUseCaseCommand command) {
        return execute(command, null);
    }

    AiExecutionResult execute(ExecuteAiUseCaseCommand command, SynchronousStructuredAiService.OwnedDispatch dispatch) {
        Objects.requireNonNull(command, "command must not be null");
        Long appId = command.context().appId();
        Long tenantId = command.context().tenantId();
        AiUseCase useCase = useCaseRepository.findEffectiveEnabled(appId, tenantId, command.useCaseCode())
                .orElseThrow(() -> new IllegalArgumentException("AI use case is unavailable"));
        AiPromptTemplate template = templateRepository.findEffectiveActive(
                        appId,
                        tenantId,
                        useCase.useCaseCode(),
                        useCase.activeTemplateVersion()
                )
                .orElseThrow(() -> new IllegalArgumentException("AI prompt template is unavailable"));
        validateVariables(command.variables(), template, useCase, command);
        if (useCase.executionMode() == AiExecutionMode.ASYNC) {
            return executeAsync(command, useCase, template);
        }
        AiResolvedModelProfile resolved = modelProfileResolver.resolve(appId, useCase.modelProfileCode());
        if (dispatch != null && resolved.provider().requiresHttpCredentialProof()) {
            return dispatch.execute(resolved, properties.getRequestTimeout(), owner ->
                    executeSync(command, useCase, template, resolved, owner));
        }
        return executeSync(command, useCase, template, resolved, null);
    }

    private AiExecutionResult executeSync(
            ExecuteAiUseCaseCommand command,
            AiUseCase useCase,
            AiPromptTemplate template,
            AiResolvedModelProfile resolvedProfile,
            io.saasforge.common.http.ProviderHttpCredentials.Attempt owner
    ) {
        AiModelProfile modelProfile = resolvedProfile.profile();
        AiModelProvider modelProvider = resolvedProfile.provider();
        JsonNode storedRequest = requestPayload(command, useCase, template, modelProfile);
        AiInvocationRequestClaim accepted = lifecycleService.claimRequest(new AiInvocationLifecycleCommands.CreateOrClaim(
                command.context().appId(),
                command.context().tenantId(),
                AiInvocationType.STRUCTURED_USE_CASE,
                useCase.useCaseCode(),
                command.bizType(),
                command.bizId(),
                template.templateVersion(),
                modelProvider.providerCode(),
                modelProfile.modelName(),
                command.idempotencyKey(),
                storedRequest,
                leaseDuration()
        ));
        AiInvocationClaimResult claim = accepted.result();
        if (claim instanceof AiInvocationClaimResult.Replay replay) {
            AiInvocation invocation = replay.invocation();
            return new AiExecutionResult(invocation.id(), invocation.asyncJobId(), lifecycleService.revealResponse(invocation), true);
        }
        if (claim instanceof AiInvocationClaimResult.RedactedReplay redactedReplay) {
            throw new IllegalStateException("AI_RESULT_REDACTED: " + redactedReplay.invocationId());
        }
        if (claim instanceof AiInvocationClaimResult.InProgress inProgress) {
            throw new IllegalStateException("AI_INVOCATION_IN_PROGRESS: " + inProgress.invocationId());
        }
        if (claim instanceof AiInvocationClaimResult.TerminalFailure failure) {
            throw new IllegalStateException(failure.safeErrorCode());
        }
        AiInvocationClaimResult.Claimed claimed = (AiInvocationClaimResult.Claimed) claim;
        log.info(
                "aiInvocationStarted sourceAppId={} tenantId={} invocationId={} mode={} useCaseCode={} templateVersion={} providerCode={} bizType={} bizId={} variableCount={} traceId={}",
                command.context().appId(),
                command.context().tenantId(),
                claimed.invocationId(),
                useCase.executionMode(),
                useCase.useCaseCode(),
                template.templateVersion(),
                modelProvider.providerCode(),
                command.bizType(),
                command.bizId(),
                command.variables().size(),
                command.context().traceId()
        );
        try {
            AiModelResponse response = modelProvider.generate(modelRequest(command, accepted.requestPayload()).withAttempt(
                    new AiHttpProviderAttempt(command.context(), claimed, false, owner)));
            outputValidator.validate(response.output(), accepted.requestPayload().path("outputJsonSchema").toString());
            lifecycleService.complete(new AiInvocationLifecycleCommands.Complete(
                    command.context().appId(),
                    command.context().tenantId(),
                    claimed.invocationId(),
                    claimed.attemptNo(),
                    response.output(),
                    completionSummary(response),
                    response.providerRequestId()
            ));
            log.info(
                    "aiInvocationCompleted sourceAppId={} tenantId={} invocationId={} mode={} useCaseCode={} providerCode={} providerRequestId={} promptTokens={} completionTokens={} traceId={}",
                    command.context().appId(),
                    command.context().tenantId(),
                    claimed.invocationId(),
                    useCase.executionMode(),
                    useCase.useCaseCode(),
                    modelProvider.providerCode(),
                    response.providerRequestId(),
                    response.promptTokens(),
                    response.completionTokens(),
                    command.context().traceId()
            );
            return new AiExecutionResult(claimed.invocationId(), null, response.output(), false);
        } catch (RuntimeException ex) {
            lifecycleService.permanentFailure(new AiInvocationLifecycleCommands.Fail(
                    command.context().appId(),
                    command.context().tenantId(),
                    claimed.invocationId(),
                    claimed.attemptNo(),
                    errorCode(ex),
                    failureSummary(),
                    Duration.ZERO
            ));
            throw ex;
        }
    }

    private AiExecutionResult executeAsync(
            ExecuteAiUseCaseCommand command,
            AiUseCase useCase,
            AiPromptTemplate template
    ) {
        if (asyncJobService == null) {
            throw new IllegalStateException("AI asynchronous execution is not configured");
        }
        AiResolvedModelProfile resolvedProfile = modelProfileResolver.resolve(command.context().appId(), useCase.modelProfileCode());
        AiModelProfile modelProfile = resolvedProfile.profile();
        AiModelProvider modelProvider = resolvedProfile.provider();
        AiInvocationRequestClaim accepted = lifecycleService.claimRequest(new AiInvocationLifecycleCommands.CreateOrClaim(
                command.context().appId(),
                command.context().tenantId(),
                AiInvocationType.STRUCTURED_USE_CASE,
                useCase.useCaseCode(),
                command.bizType(),
                command.bizId(),
                template.templateVersion(),
                modelProvider.providerCode(),
                modelProfile.modelName(),
                command.idempotencyKey(),
                requestPayload(command, useCase, template, modelProfile),
                leaseDuration()
        ));
        AiInvocationClaimResult claim = accepted.result();
        if (claim instanceof AiInvocationClaimResult.Replay replay) {
            return new AiExecutionResult(replay.invocation().id(), replay.invocation().asyncJobId(), null, true);
        }
        if (claim instanceof AiInvocationClaimResult.RedactedReplay redactedReplay) {
            return new AiExecutionResult(redactedReplay.invocationId(), null, null, true);
        }
        if (claim instanceof AiInvocationClaimResult.InProgress inProgress) {
            return new AiExecutionResult(inProgress.invocationId(), null, null, true);
        }
        if (claim instanceof AiInvocationClaimResult.TerminalFailure failure) {
            return new AiExecutionResult(failure.invocationId(), null, null, true);
        }
        AiInvocationClaimResult.Claimed claimed = (AiInvocationClaimResult.Claimed) claim;
        AsyncJob job = asyncJobService.submit(new SubmitAsyncJobCommand(
                command.context().tenantId(),
                command.context().appId(),
                AiAsyncJobHandler.JOB_TYPE,
                "ai_invocation",
                claimed.invocationId().toString(),
                Map.of("invocationId", claimed.invocationId().toString()),
                properties.getMaxAttempts(),
                command.idempotencyKey(),
                null,
                0,
                null
        ), new AsyncJobRequester(
                command.context().actor().actorType(),
                command.context().actor().actorId()
        ));
        lifecycleService.attachAsyncJob(new AiInvocationLifecycleCommands.AttachAsyncJob(
                command.context().appId(),
                command.context().tenantId(),
                claimed.invocationId(),
                job.jobId()
        ));
        log.info(
                "aiInvocationSubmitted sourceAppId={} tenantId={} invocationId={} asyncJobId={} mode={} useCaseCode={} templateVersion={} providerCode={} bizType={} bizId={} variableCount={} jobStatus={} traceId={}",
                command.context().appId(),
                command.context().tenantId(),
                claimed.invocationId(),
                job.jobId(),
                useCase.executionMode(),
                useCase.useCaseCode(),
                template.templateVersion(),
                modelProvider.providerCode(),
                command.bizType(),
                command.bizId(),
                command.variables().size(),
                job.status(),
                command.context().traceId()
        );
        return new AiExecutionResult(claimed.invocationId(), job.jobId(), null, false);
    }

    private AiModelRequest modelRequest(ExecuteAiUseCaseCommand command, JsonNode accepted) {
        return new AiModelRequest(
                accepted.path("modelProfileCode").asText(),
                accepted.path("modelName").asText(),
                List.of(AiMessage.systemText(accepted.path("systemPrompt").asText()),
                        AiMessage.userText(accepted.path("userPrompt").asText())),
                accepted.path("temperature").asDouble(),
                accepted.path("maxOutputTokens").asInt(),
                Duration.ofMillis(accepted.path("timeoutMillis").asLong()),
                accepted.path("outputJsonSchema"), List.of(), AiToolChoiceMode.NONE,
                new AiModelInvocationContext(command.context().appId(), command.context().tenantId(), command.context().traceId()));
    }

    private JsonNode requestPayload(
            ExecuteAiUseCaseCommand command,
            AiUseCase useCase,
            AiPromptTemplate template,
            AiModelProfile modelProfile
    ) {
        ObjectNode request = objectMapper.createObjectNode();
        request.put("requestSnapshotVersion", 1);
        request.put("requestedMaxOutputTokens", template.maxOutputTokens());
        request.put("modelProfileCode", modelProfile.code());
        request.put("modelName", modelProfile.modelName());
        request.put("systemPrompt", render(template.systemPromptTemplate(), command.variables()));
        request.put("userPrompt", render(template.userPromptTemplate(), command.variables()));
        request.put("temperature", template.temperature().doubleValue());
        request.put("maxOutputTokens", Math.min(template.maxOutputTokens(), modelProfile.maxOutputTokens()));
        request.put("timeoutMillis", properties.getRequestTimeout().toMillis());
        request.set("outputJsonSchema", readTree(template.outputJsonSchema()));
        request.set("variables", objectMapper.valueToTree(command.variables()));
        return request;
    }

    private Duration leaseDuration() {
        return properties.getRequestTimeout().plusSeconds(30);
    }

    private void validateVariables(
            Map<String, JsonNode> variables,
            AiPromptTemplate template,
            AiUseCase useCase,
            ExecuteAiUseCaseCommand command
    ) {
        JsonNode propertiesNode = schemaProperties(template.variableSchemaJson());
        try {
            if (objectMapper.writeValueAsBytes(variables).length > MAX_VARIABLE_PAYLOAD_BYTES) {
                throw new IllegalArgumentException("AI variables exceed the maximum size");
            }
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("AI variables cannot be serialized");
        }
        outputValidator.validate(objectMapper.valueToTree(variables), template.variableSchemaJson());
        for (Map.Entry<String, JsonNode> variable : variables.entrySet()) {
            JsonNode definition = propertiesNode.get(variable.getKey());
            if (definition == null) {
                throw new IllegalArgumentException("AI variable is not declared by the prompt template");
            }
            if (isRestricted(definition) && !useCase.allowsRawInput(command.context())) {
                throw new AiAccessDeniedException();
            }
        }
        validateTemplateVariables(template.systemPromptTemplate(), propertiesNode);
        validateTemplateVariables(template.userPromptTemplate(), propertiesNode);
    }

    private JsonNode schemaProperties(String variableSchemaJson) {
        JsonNode root = readTree(variableSchemaJson);
        if (root == null || !root.isObject()) {
            throw new IllegalArgumentException("AI variable schema is invalid");
        }
        JsonNode propertiesNode = root.path("properties");
        if (!propertiesNode.isObject()) {
            throw new IllegalArgumentException("AI variable schema must declare properties");
        }
        return propertiesNode;
    }

    private void validateTemplateVariables(String template, JsonNode propertiesNode) {
        Matcher matcher = TEMPLATE_VARIABLE.matcher(template);
        while (matcher.find()) {
            if (propertiesNode.get(matcher.group(1)) == null) {
                throw new IllegalArgumentException("AI prompt template references an undeclared variable");
            }
        }
    }

    private boolean isRestricted(JsonNode definition) {
        String classification = definition.path("classification").asText(
                definition.path("x-data-classification").asText("")
        );
        return AiDataClassification.RESTRICTED.name().equals(classification);
    }

    private String render(String template, Map<String, JsonNode> variables) {
        Matcher matcher = TEMPLATE_VARIABLE.matcher(template);
        StringBuffer rendered = new StringBuffer();
        while (matcher.find()) {
            JsonNode value = variables.get(matcher.group(1));
            if (value == null) {
                throw new IllegalArgumentException("AI prompt template variable is missing");
            }
            matcher.appendReplacement(rendered, Matcher.quoteReplacement(renderedValue(value)));
        }
        matcher.appendTail(rendered);
        return rendered.toString();
    }

    private String renderedValue(JsonNode value) {
        if (value.isTextual()) {
            return value.textValue();
        }
        return writeJson(value);
    }

    private String completionSummary(AiModelResponse response) {
        ObjectNode summary = objectMapper.createObjectNode();
        summary.put("outputFieldCount", response.output().isObject() ? response.output().size() : 1);
        summary.put("promptTokens", response.promptTokens());
        summary.put("completionTokens", response.completionTokens());
        return writeJson(summary);
    }

    private String failureSummary() {
        ObjectNode summary = objectMapper.createObjectNode();
        summary.put("status", "FAILED");
        return writeJson(summary);
    }

    private JsonNode readTree(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (JacksonException ex) {
            throw new IllegalStateException("AI JSON payload is invalid");
        }
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException ex) {
            throw new IllegalStateException("AI JSON payload cannot be serialized");
        }
    }

    private String errorCode(RuntimeException error) {
        if (error instanceof ProviderException providerException) {
            return providerException.code();
        }
        if (error instanceof AiOutputValidationException validationException) {
            return validationException.errorCode();
        }
        if (error instanceof AiAccessDeniedException accessDeniedException) {
            return accessDeniedException.errorCode();
        }
        return "AI_INVOCATION_FAILED";
    }
}

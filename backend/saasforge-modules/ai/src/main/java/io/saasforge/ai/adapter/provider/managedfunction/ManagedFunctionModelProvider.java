package io.saasforge.ai.adapter.provider.managedfunction;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.adapter.provider.ProviderException;
import io.saasforge.ai.port.AiModelProvider;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeCommand;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeResult;
import io.saasforge.managedfunction.application.ManagedFunctionService;
import io.saasforge.managedfunction.domain.InvocationMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public class ManagedFunctionModelProvider implements AiModelProvider {

    private static final Logger log = LoggerFactory.getLogger(ManagedFunctionModelProvider.class);
    private static final Set<AiProviderCapability> CAPABILITIES = Set.of(
            AiProviderCapability.MULTI_MESSAGE,
            AiProviderCapability.STRUCTURED_OUTPUT
    );

    private final String providerCode;
    private final String functionCode;
    private final ManagedFunctionService managedFunctionService;
    private final ObjectMapper objectMapper;
    private final boolean managedLocalEnabled;

    public ManagedFunctionModelProvider(
            String providerCode,
            String functionCode,
            ManagedFunctionService managedFunctionService,
            ObjectMapper objectMapper
    ) {
        this(providerCode, functionCode, managedFunctionService, objectMapper, false);
    }

    public ManagedFunctionModelProvider(String providerCode, String functionCode, ManagedFunctionService managedFunctionService,
            ObjectMapper objectMapper, boolean managedLocalEnabled) {
        this.managedLocalEnabled = managedLocalEnabled;
        if (providerCode == null || providerCode.isBlank()) {
            throw new IllegalArgumentException("providerCode must not be blank");
        }
        if (functionCode == null || functionCode.isBlank()) {
            throw new IllegalArgumentException("functionCode must not be blank");
        }
        this.providerCode = providerCode.trim();
        this.functionCode = functionCode.trim();
        this.managedFunctionService = Objects.requireNonNull(managedFunctionService, "managedFunctionService must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    public String providerCode() {
        return providerCode;
    }

    @Override
    public Set<AiProviderCapability> capabilities() {
        return CAPABILITIES;
    }

    @Override
    public boolean requiresHttpCredentialProof() {
        return managedLocalEnabled;
    }

    @Override
    public AiModelResponse generate(AiModelRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        rejectUnsupportedNativeTooling(request);
        if (request.invocationContext() == null) {
            throw new ProviderException("AI_INVOCATION_CONTEXT_MISSING", "AI invocation context not found", false);
        }
        String invocationCode = UUID.randomUUID().toString();
        ManagedFunctionInvokeCommand command = new ManagedFunctionInvokeCommand(
                functionCode,
                InvocationMode.SYNC,
                AiChatCompletionPayload.toInput(request),
                invocationCode,
                "ai-" + invocationCode,
                String.valueOf(request.invocationContext().tenantId()),
                String.valueOf(request.invocationContext().sourceAppId()),
                request.invocationContext().traceId()
        );
        ManagedFunctionInvokeResult result;
        try {
            var attempt = request.invocationContext().attempt();
            result = attempt == null ? managedFunctionService.invoke(command)
                    : managedFunctionService.invoke(command, new ManagedFunctionLocalModelCall.Origin(command, attempt));
        } catch (IllegalArgumentException ex) {
            throw mapArgumentFailure(ex);
        }
        log.info(
                "aiManagedFunctionInvoked functionCode={} invocationCode={} status={} errorCode={} traceId={}",
                functionCode,
                invocationCode,
                result.executionStatus(),
                result.error() == null ? null : result.error().code(),
                request.invocationContext().traceId()
        );
        return switch (result.executionStatus()) {
            case COMPLETED -> AiChatCompletionPayload.toResponse(result.output(), objectMapper);
            case FAILED -> {
                ManagedFunctionInvokeResult.ManagedFunctionError error = result.error();
                throw new ProviderException(error.code(), error.message(), error.retryable());
            }
            case ACCEPTED -> throw new ProviderException(
                    "AI_PROVIDER_PROTOCOL_ERROR",
                    "AI managed function must not return ACCEPTED for SYNC invocation",
                    false
            );
        };
    }

    private static void rejectUnsupportedNativeTooling(AiModelRequest request) {
        if (request.requiresNativeToolCalling()) {
            throw new ProviderException(
                    "AI_PROVIDER_CAPABILITY_UNSUPPORTED",
                    "AI provider does not support native tool calling",
                    false
            );
        }
    }

    private static ProviderException mapArgumentFailure(IllegalArgumentException error) {
        String message = error.getMessage() == null ? "" : error.getMessage();
        int separator = message.indexOf(": ");
        if (separator <= 0) {
            return new ProviderException("AI_INVOCATION_FAILED", "AI invocation failed", false, error);
        }
        String code = message.substring(0, separator).trim();
        if (code.isEmpty() || code.contains(" ")) {
            return new ProviderException("AI_INVOCATION_FAILED", "AI invocation failed", false, error);
        }
        String detail = message.substring(separator + 2).trim();
        return new ProviderException(code, detail.isEmpty() ? "AI invocation failed" : detail, false, error);
    }
}

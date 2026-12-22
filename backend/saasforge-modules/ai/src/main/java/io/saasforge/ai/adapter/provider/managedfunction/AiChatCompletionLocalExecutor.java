package io.saasforge.ai.adapter.provider.managedfunction;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.adapter.provider.ProviderException;
import io.saasforge.ai.adapter.provider.openaicompatible.OpenAiCompatibleModelProvider;
import io.saasforge.managedfunction.port.LocalFunctionExecutor;

import java.util.Map;
import java.util.Objects;

public class AiChatCompletionLocalExecutor implements LocalFunctionExecutor {

    private final ObjectMapper objectMapper;
    private final OpenAiCompatibleModelProvider client;

    public AiChatCompletionLocalExecutor(ObjectMapper objectMapper, OpenAiCompatibleModelProvider client) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.client = client;
    }

    @Override
    public boolean supports(String functionCode) {
        return AiChatCompletionFunctionDefinitionProvider.FUNCTION_CODE.equals(functionCode);
    }

    @Override
    public Map<String, Object> execute(Map<String, Object> input) {
        Objects.requireNonNull(input, "input must not be null");
        if (client == null) {
            throw new ProviderException(
                    "AI_LOCAL_PROVIDER_UNAVAILABLE",
                    "AI local OpenAI-compatible client is not configured",
                    false
            );
        }
        throw unauthorized();
    }

    @Override
    public Map<String, Object> execute(Invocation invocation) {
        if (client == null) return execute(invocation.command().input());
        if (!(invocation.origin() instanceof ManagedFunctionLocalModelCall.Origin origin)) throw unauthorized();
        var proof = ManagedFunctionLocalModelCall.claim(invocation, origin);
        var request = AiChatCompletionPayload.toRequest(invocation.command().input());
        var source = new io.saasforge.ai.port.AiModelInvocationContext(proof.sourceAppId(), proof.tenantId(),
                invocation.command().traceId(), proof);
        var forwarded = new io.saasforge.ai.port.AiModelRequest(request.modelProfileCode(), request.modelName(),
                request.messages(), request.temperature(), request.maxOutputTokens(), request.timeout(),
                request.responseSchema(), request.tools(), request.toolChoiceMode(), source);
        return AiChatCompletionPayload.toOutput(client.generate(forwarded), objectMapper);
    }

    static ProviderException unauthorized() {
        return new ProviderException("AI_LOCAL_INVOCATION_UNAUTHORIZED", "AI LOCAL invocation authority is missing", false);
    }
}

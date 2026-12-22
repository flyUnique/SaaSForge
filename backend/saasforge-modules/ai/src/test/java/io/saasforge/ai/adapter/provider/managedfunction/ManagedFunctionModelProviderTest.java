package io.saasforge.ai.adapter.provider.managedfunction;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.adapter.provider.ProviderException;
import io.saasforge.ai.port.AiModelInvocationContext;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.ai.port.AiToolChoiceMode;
import io.saasforge.ai.port.AiToolDefinition;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeCommand;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeResult;
import io.saasforge.managedfunction.application.ManagedFunctionService;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.security.SecurityContextHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ManagedFunctionModelProviderTest {

    @Mock
    private ManagedFunctionService managedFunctionService;

    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();
    private ManagedFunctionModelProvider provider;

    @BeforeEach
    void setUp() {
        provider = new ManagedFunctionModelProvider(
                "oneapi",
                "ai.chat-completion",
                managedFunctionService,
                objectMapper
        );
        SecurityContextHolder.clear();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clear();
    }

    @Test
    void mapsCompletedOutputContentToModelResponse() {
        when(managedFunctionService.invoke(any())).thenReturn(ManagedFunctionInvokeResult.completed(
                Map.of(
                        "content", Map.of("summary", "ok"),
                        "providerRequestId", "chatcmpl-1",
                        "promptTokens", 12,
                        "completionTokens", 4
                ),
                "runtime-1"
        ));

        AiModelResponse response = provider.generate(request());

        ArgumentCaptor<ManagedFunctionInvokeCommand> captor =
                ArgumentCaptor.forClass(ManagedFunctionInvokeCommand.class);
        verify(managedFunctionService).invoke(captor.capture());
        ManagedFunctionInvokeCommand command = captor.getValue();
        assertThat(command.functionCode()).isEqualTo("ai.chat-completion");
        assertThat(command.invocationMode()).isEqualTo(InvocationMode.SYNC);
        assertThat(command.jobId()).startsWith("ai-");
        assertThat(command.tenantId()).isEqualTo("202");
        assertThat(command.appId()).isEqualTo("2");
        assertThat(command.traceId()).isEqualTo("trace-app2-ai");
        assertThat(command.input()).doesNotContainKeys("tenantId", "apiKey", "baseUrl");
        assertThat(response.output().path("summary").asText()).isEqualTo("ok");
        assertThat(response.providerRequestId()).isEqualTo("chatcmpl-1");
        assertThat(response.promptTokens()).isEqualTo(12);
        assertThat(response.completionTokens()).isEqualTo(4);
        assertThat(provider.providerCode()).isEqualTo("oneapi");
        assertThat(provider.capabilities()).containsExactlyInAnyOrder(
                AiProviderCapability.MULTI_MESSAGE,
                AiProviderCapability.STRUCTURED_OUTPUT
        );
        assertThatThrownBy(() -> provider.capabilities().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void sendsResponseSchemaToManagedFunctionInput() {
        when(managedFunctionService.invoke(any())).thenReturn(ManagedFunctionInvokeResult.completed(
                Map.of("content", Map.of("outcome", "FINAL")),
                "runtime-1"
        ));

        provider.generate(structuredRequest());

        ArgumentCaptor<ManagedFunctionInvokeCommand> captor =
                ArgumentCaptor.forClass(ManagedFunctionInvokeCommand.class);
        verify(managedFunctionService).invoke(captor.capture());
        Map<String, Object> input = captor.getValue().input();
        assertThat(input).containsKey("responseSchema");
        @SuppressWarnings("unchecked")
        Map<String, Object> schema = (Map<String, Object>) input.get("responseSchema");
        @SuppressWarnings("unchecked")
        Map<String, Object> properties = (Map<String, Object>) schema.get("properties");
        @SuppressWarnings("unchecked")
        Map<String, Object> outcome = (Map<String, Object>) properties.get("outcome");
        assertThat(outcome.get("type")).isEqualTo("string");
    }

    @Test
    void mapsRetryableFunctionFailure() {
        when(managedFunctionService.invoke(any())).thenReturn(ManagedFunctionInvokeResult.failed(
                new ManagedFunctionInvokeResult.ManagedFunctionError(
                        "AI_PROVIDER_HTTP_429", "AI provider request failed", true),
                null
        ));

        assertThatThrownBy(() -> provider.generate(request()))
                .isInstanceOf(ProviderException.class)
                .extracting(ex -> ((ProviderException) ex).code(), ex -> ((ProviderException) ex).retryable())
                .containsExactly("AI_PROVIDER_HTTP_429", true);
    }

    @Test
    void mapsPermanentManagedFunctionArgumentFailure() {
        when(managedFunctionService.invoke(any()))
                .thenThrow(new IllegalArgumentException("UNKNOWN_FUNCTION: unknown functionCode: ai.chat-completion"));

        assertThatThrownBy(() -> provider.generate(request()))
                .isInstanceOf(ProviderException.class)
                .extracting(ex -> ((ProviderException) ex).code(), ex -> ((ProviderException) ex).retryable())
                .containsExactly("UNKNOWN_FUNCTION", false);
    }

    @Test
    void rejectsMissingInvocationContextWithoutReadingThreadLocalSecurityContext() {
        assertThatThrownBy(() -> provider.generate(requestWithoutInvocationContext()))
                .isInstanceOf(ProviderException.class)
                .extracting(ex -> ((ProviderException) ex).code())
                .isEqualTo("AI_INVOCATION_CONTEXT_MISSING");
    }

    @Test
    void rejectsNativeToolsBeforeInvokingManagedFunction() {
        assertThatThrownBy(() -> provider.generate(nativeToolRequest()))
                .isInstanceOf(ProviderException.class)
                .extracting(ex -> ((ProviderException) ex).code(), ex -> ((ProviderException) ex).retryable())
                .containsExactly("AI_PROVIDER_CAPABILITY_UNSUPPORTED", false);

        verifyNoInteractions(managedFunctionService);
    }

    private static AiModelRequest request() {
        return new AiModelRequest("structured-default", "qwen", java.util.List.of(io.saasforge.ai.port.AiMessage.systemText("sys"), io.saasforge.ai.port.AiMessage.userText("user")), 0.2, 200, Duration.ofSeconds(30), null, java.util.List.of(), io.saasforge.ai.port.AiToolChoiceMode.NONE, new AiModelInvocationContext(2L, 202L, "trace-app2-ai"));
    }

    private static AiModelRequest requestWithoutInvocationContext() {
        return new AiModelRequest("structured-default", "qwen", java.util.List.of(io.saasforge.ai.port.AiMessage.systemText("sys"), io.saasforge.ai.port.AiMessage.userText("user")), 0.2, 200, Duration.ofSeconds(30), null, java.util.List.of(), io.saasforge.ai.port.AiToolChoiceMode.NONE, null);
    }

    private AiModelRequest structuredRequest() {
        var schema = objectMapper.createObjectNode();
        schema.put("type", "object");
        var properties = schema.putObject("properties");
        properties.putObject("outcome").put("type", "string").putArray("enum").add("FINAL");
        schema.putArray("required").add("outcome");
        schema.put("additionalProperties", false);
        return new AiModelRequest(
                "structured-default",
                "qwen",
                java.util.List.of(io.saasforge.ai.port.AiMessage.userText("return an envelope")),
                0.2,
                200,
                Duration.ofSeconds(30),
                schema,
                java.util.List.of(),
                AiToolChoiceMode.NONE,
                new AiModelInvocationContext(2L, 202L, "trace-app2-ai")
        );
    }

    private AiModelRequest nativeToolRequest() {
        return new AiModelRequest(
                "structured-default",
                "qwen",
                java.util.List.of(io.saasforge.ai.port.AiMessage.userText("lookup")),
                0.2,
                200,
                Duration.ofSeconds(30),
                objectMapper.createObjectNode().put("type", "object"),
                java.util.List.of(new AiToolDefinition(
                        "company.lookup",
                        1,
                        "Lookup company by number.",
                        objectMapper.createObjectNode().put("type", "object")
                )),
                AiToolChoiceMode.AUTO,
                new AiModelInvocationContext(2L, 202L, "trace-app2-ai")
        );
    }
}

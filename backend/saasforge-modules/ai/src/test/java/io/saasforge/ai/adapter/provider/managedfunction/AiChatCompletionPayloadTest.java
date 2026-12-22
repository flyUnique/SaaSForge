package io.saasforge.ai.adapter.provider.managedfunction;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.adapter.provider.ProviderException;
import io.saasforge.ai.port.AiMessage;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.ai.port.AiToolChoiceMode;
import io.saasforge.ai.port.AiToolDefinition;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiChatCompletionPayloadTest {

    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();

    @Test
    void encodesTextMessagesAsCamelCaseInput() {
        AiModelRequest request = new AiModelRequest("structured-default", "qwen", java.util.List.of(io.saasforge.ai.port.AiMessage.systemText("Return JSON only."), io.saasforge.ai.port.AiMessage.userText("Summarize the document.")), 0.2, 2000, Duration.ofSeconds(60), null, java.util.List.of(), io.saasforge.ai.port.AiToolChoiceMode.NONE, null);

        Map<String, Object> input = AiChatCompletionPayload.toInput(request);

        assertThat(input.get("modelProfileCode")).isEqualTo("structured-default");
        assertThat(input.get("model")).isEqualTo("qwen");
        assertThat(input.get("temperature")).isEqualTo(0.2);
        assertThat(input.get("maxTokens")).isEqualTo(2000);
        assertThat(input.get("timeoutMillis")).isEqualTo(60_000L);
        assertThat(input).doesNotContainKeys("tenantId", "apiKey", "baseUrl");
        assertThat(input).doesNotContainKeys("tools", "tool_choice", "stream");
        @SuppressWarnings("unchecked")
        java.util.List<Map<String, Object>> messages = (java.util.List<Map<String, Object>>) input.get("messages");
        assertThat(messages).hasSize(2);
        assertThat(messages.getFirst().get("role")).isEqualTo("system");
        assertThat(messages.getFirst().get("content")).isEqualTo("Return JSON only.");
        assertThat(messages.getLast().get("role")).isEqualTo("user");
        assertThat(messages.getLast().get("content")).isEqualTo("Summarize the document.");
    }

    @Test
    void roundTripsRequestAndOutput() {
        AiModelRequest original = new AiModelRequest("structured-default", "qwen", java.util.List.of(io.saasforge.ai.port.AiMessage.systemText("sys"), io.saasforge.ai.port.AiMessage.userText("user")), 0.1, 100, Duration.ofSeconds(30), null, java.util.List.of(), io.saasforge.ai.port.AiToolChoiceMode.NONE, null);
        AiModelRequest restored = AiChatCompletionPayload.toRequest(AiChatCompletionPayload.toInput(original));

        assertThat(restored.modelProfileCode()).isEqualTo("structured-default");
        assertThat(restored.modelName()).isEqualTo("qwen");
        assertThat(restored.temperature()).isEqualTo(0.1);
        assertThat(restored.maxOutputTokens()).isEqualTo(100);
        assertThat(restored.timeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(restored.messages()).hasSize(2);

        AiModelResponse response = new AiModelResponse(
                "chatcmpl-1",
                objectMapper.createObjectNode().put("summary", "ok"),
                12,
                4
        );
        Map<String, Object> output = AiChatCompletionPayload.toOutput(response, objectMapper);
        assertThat(output.get("providerRequestId")).isEqualTo("chatcmpl-1");
        assertThat(output.get("promptTokens")).isEqualTo(12);
        assertThat(output.get("completionTokens")).isEqualTo(4);
        @SuppressWarnings("unchecked")
        Map<String, Object> content = (Map<String, Object>) output.get("content");
        assertThat(content.get("summary")).isEqualTo("ok");
    }

    @Test
    void roundTripsResponseSchema() {
        var schema = objectMapper.createObjectNode();
        schema.put("type", "object");
        schema.putObject("properties").putObject("outcome").put("type", "string").putArray("enum").add("FINAL");
        schema.putArray("required").add("outcome");
        schema.put("additionalProperties", false);
        AiModelRequest original = new AiModelRequest(
                "structured-default",
                "qwen",
                java.util.List.of(AiMessage.userText("return an envelope")),
                0.1,
                100,
                Duration.ofSeconds(30),
                schema,
                java.util.List.of(),
                AiToolChoiceMode.NONE,
                null
        );

        Map<String, Object> input = AiChatCompletionPayload.toInput(original);
        AiModelRequest restored = AiChatCompletionPayload.toRequest(input);

        assertThat(input).containsKey("responseSchema");
        assertThat(restored.responseSchema().path("properties").path("outcome").path("enum").path(0).asText())
                .isEqualTo("FINAL");
    }

    @Test
    void rejectsNonObjectContentWhenMappingResponse() {
        assertThatThrownBy(() -> AiChatCompletionPayload.toResponse(
                Map.of("content", "plain"),
                objectMapper
        ))
                .isInstanceOf(ProviderException.class)
                .extracting(ex -> ((ProviderException) ex).code(), ex -> ((ProviderException) ex).retryable())
                .containsExactly("AI_PROVIDER_PROTOCOL_ERROR", false);
    }

    @Test
    void mapsJsonStringContentWhenMappingResponse() {
        AiModelResponse response = AiChatCompletionPayload.toResponse(
                Map.of("content", "{\"summary\":\"ok\"}"),
                objectMapper
        );

        assertThat(response.output().path("summary").asText()).isEqualTo("ok");
    }

    @Test
    void rejectsNativeToolsAndToolMessagesInsteadOfSerializingProviderToolFields() {
        assertThatThrownBy(() -> AiChatCompletionPayload.toInput(nativeToolRequest()))
                .isInstanceOf(ProviderException.class)
                .extracting(ex -> ((ProviderException) ex).code(), ex -> ((ProviderException) ex).retryable())
                .containsExactly("AI_PROVIDER_CAPABILITY_UNSUPPORTED", false);

        assertThatThrownBy(() -> AiChatCompletionPayload.toInput(new AiModelRequest("structured-default", "qwen", java.util.List.of(AiMessage.toolResult(
                        "call-1",
                        "company.lookup",
                        objectMapper.createObjectNode().put("companyNo", "12345678")
                )), 0.2, 2000, Duration.ofSeconds(60), null, java.util.List.of(), io.saasforge.ai.port.AiToolChoiceMode.NONE, null)))
                .isInstanceOf(ProviderException.class)
                .extracting(ex -> ((ProviderException) ex).code(), ex -> ((ProviderException) ex).retryable())
                .containsExactly("AI_PROVIDER_CAPABILITY_UNSUPPORTED", false);
    }

    private AiModelRequest nativeToolRequest() {
        return new AiModelRequest(
                "structured-default",
                "qwen",
                java.util.List.of(AiMessage.userText("lookup")),
                0.2,
                2000,
                Duration.ofSeconds(60),
                objectMapper.createObjectNode().put("type", "object"),
                java.util.List.of(new AiToolDefinition(
                        "company.lookup",
                        1,
                        "Lookup company by number.",
                        objectMapper.createObjectNode().put("type", "object")
                )),
                AiToolChoiceMode.AUTO,
                null
        );
    }
}

package io.saasforge.ai.adapter.provider.openaicompatible;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.adapter.provider.ProviderException;
import io.saasforge.ai.port.AiContentPart;
import io.saasforge.ai.port.AiMessage;
import io.saasforge.ai.port.AiMessageRole;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.ai.port.AiToolChoiceMode;
import io.saasforge.ai.port.AiToolDefinition;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OpenAiCompatibleModelProviderTest {

    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();
    private final AtomicInteger responseStatus = new AtomicInteger(200);
    private final AtomicReference<String> responseBody = new AtomicReference<>();
    private final AtomicReference<String> requestBody = new AtomicReference<>();
    private HttpServer server;
    private OpenAiCompatibleModelProvider provider;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", this::respond);
        server.start();
        provider = new OpenAiCompatibleModelProvider(
                HttpClient.newHttpClient(),
                objectMapper,
                URI.create("http://127.0.0.1:%d/v1".formatted(server.getAddress().getPort())),
                "test-api-key"
        );
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {200, 500})
    void rejectsOversizedSynchronousSuccessAndErrorBodies(int status) {
        responseStatus.set(status);
        responseBody.set("x".repeat(2 * 1024 * 1024 + 1));
        assertThatThrownBy(() -> provider.generate(request()))
                .isInstanceOfSatisfying(ProviderException.class, error -> {
                    assertThat(error.code()).isEqualTo("AI_PROVIDER_RESPONSE_TOO_LARGE");
                    assertThat(error.retryable()).isFalse();
                });
    }

    @Test
    void credentialValueDoesNotContributeToNativeRouteDigest() {
        var anotherKey = new OpenAiCompatibleModelProvider(HttpClient.newHttpClient(), objectMapper,
                URI.create("http://127.0.0.1:%d/v1".formatted(server.getAddress().getPort())), "different-test-key");

        assertThat(provider.nativeBinding().orElseThrow().configurationDigest())
                .isEqualTo(anotherKey.nativeBinding().orElseThrow().configurationDigest());
    }

    @Test
    void derivesTheSdkEndpointFromItsDecodedBasePath() {
        var base = URI.create("https://provider.example.test/team%2Fa/v1");
        assertThat(OpenAiCompatibleModelProvider.agentScopeChatCompletionsUri(base))
                .isEqualTo(URI.create("https://provider.example.test/team/a/v1/chat/completions"));
        assertThat(OpenAiCompatibleModelProvider.chatCompletionsUri(base))
                .isEqualTo(URI.create("https://provider.example.test/team%2Fa/v1/chat/completions"));
    }

    @Test
    void advertisesRealOptionalTokenStreaming() {
        assertThat(provider.capabilities()).contains(AiProviderCapability.TOKEN_STREAMING);
    }

    @Test
    void mapsChatCompletionJsonToStructuredModelResponse() {
        responseBody.set("""
                {"id":"req-1","choices":[{"message":{"content":"{\\"risk\\":\\"LOW\\"}"}}],"usage":{"prompt_tokens":12,"completion_tokens":4}}
                """);

        AiModelResponse result = provider.generate(request());

        assertThat(result.providerRequestId()).isEqualTo("req-1");
        assertThat(result.output().path("risk").asText()).isEqualTo("LOW");
        assertThat(result.promptTokens()).isEqualTo(12);
        assertThat(result.completionTokens()).isEqualTo(4);
        assertThat(result.stopReason()).isEqualTo(io.saasforge.ai.port.AiStopReason.COMPLETED);
        assertThat(result.toolIntents()).isEmpty();
        assertThat(provider.capabilities()).containsExactlyInAnyOrder(
                AiProviderCapability.MULTI_MESSAGE,
                AiProviderCapability.STRUCTURED_OUTPUT,
                AiProviderCapability.TOKEN_STREAMING
        );
        assertThatThrownBy(() -> provider.capabilities().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void mapsFencedChatCompletionJsonToStructuredModelResponse() {
        responseBody.set("""
                {"id":"req-1","choices":[{"message":{"content":"```json\\n{\\"risk\\":\\"LOW\\"}\\n```"}}],"usage":{"prompt_tokens":12,"completion_tokens":4}}
                """);

        AiModelResponse result = provider.generate(request());

        assertThat(result.output().path("risk").asText()).isEqualTo("LOW");
    }

    @Test
    void mapsStructuredObjectContentToModelResponse() {
        responseBody.set("""
                {"id":"req-1","choices":[{"message":{"content":{"risk":"LOW"}}}],"usage":{"prompt_tokens":12,"completion_tokens":4}}
                """);

        AiModelResponse result = provider.generate(request());

        assertThat(result.output().path("risk").asText()).isEqualTo("LOW");
    }

    @Test
    void keepsTextOnlyMessagesAsStringContentForCompatibility() throws Exception {
        responseBody.set("""
                {"id":"req-1","choices":[{"message":{"content":"{\\"risk\\":\\"LOW\\"}"}}],"usage":{"prompt_tokens":12,"completion_tokens":4}}
                """);

        provider.generate(request());

        assertThat(objectMapper.readTree(requestBody.get()).path("messages").path(0).path("content").asText())
                .isEqualTo("system");
        assertThat(objectMapper.readTree(requestBody.get()).path("messages").path(1).path("content").asText())
                .isEqualTo("user");
    }

    @Test
    void sendsJsonSchemaResponseFormatWhenResponseSchemaIsConfigured() throws Exception {
        responseBody.set("""
                {"id":"req-1","choices":[{"message":{"content":"{\\"outcome\\":\\"FINAL\\"}"}}],"usage":{"prompt_tokens":12,"completion_tokens":4}}
                """);

        provider.generate(structuredRequest());

        var body = objectMapper.readTree(requestBody.get());
        var responseFormat = body.path("response_format");
        assertThat(responseFormat.path("type").asText()).isEqualTo("json_schema");
        assertThat(responseFormat.path("json_schema").path("name").asText())
                .isEqualTo("saasforge_structured_output");
        assertThat(responseFormat.path("json_schema").path("schema").path("properties")
                .path("outcome").path("enum").path(0).asText()).isEqualTo("FINAL");
    }

    @Test
    void mapsMultimodalContentPartsToChatCompletionMessages() throws Exception {
        responseBody.set("""
                {"id":"req-1","choices":[{"message":{"content":"{\\"risk\\":\\"LOW\\"}"}}],"usage":{"prompt_tokens":12,"completion_tokens":4}}
                """);

        provider.generate(new AiModelRequest("profile", "gpt-vision", List.of(
                        AiMessage.systemText("return structured JSON"),
                        new AiMessage(AiMessageRole.USER, List.of(
                                AiContentPart.text("inspect this document"),
                                AiContentPart.imageUrl(URI.create("https://files.example.test/document.png")),
                                AiContentPart.fileUrl(
                                        URI.create("https://files.example.test/document.pdf"),
                                        "document.pdf",
                                        "application/pdf"
                                )
                        ))
                ), 0.1, 200, Duration.ofSeconds(5), null, java.util.List.of(), io.saasforge.ai.port.AiToolChoiceMode.NONE, null));

        var body = objectMapper.readTree(requestBody.get());
        assertThat(body.has("tools")).isFalse();
        assertThat(body.has("tool_choice")).isFalse();
        assertThat(body.has("stream")).isFalse();
        var messages = body.path("messages");
        assertThat(messages.path(0).path("content").asText()).isEqualTo("return structured JSON");
        var content = messages.path(1).path("content");
        assertThat(content.isArray()).isTrue();
        assertThat(content.path(0).path("type").asText()).isEqualTo("text");
        assertThat(content.path(0).path("text").asText()).isEqualTo("inspect this document");
        assertThat(content.path(1).path("type").asText()).isEqualTo("image_url");
        assertThat(content.path(1).path("image_url").path("url").asText())
                .isEqualTo("https://files.example.test/document.png");
        assertThat(content.path(2).path("type").asText()).isEqualTo("file");
        assertThat(content.path(2).path("file").path("file_url").asText())
                .isEqualTo("https://files.example.test/document.pdf");
        assertThat(content.path(2).path("file").path("filename").asText()).isEqualTo("document.pdf");
        assertThat(content.path(2).path("file").path("content_type").asText()).isEqualTo("application/pdf");
    }

    @Test
    void classifies429AsRetryable() {
        responseStatus.set(429);
        responseBody.set("{\"error\":{\"message\":\"rate limited\"}}");

        assertThatThrownBy(() -> provider.generate(request()))
                .isInstanceOf(ProviderException.class)
                .extracting(error -> ((ProviderException) error).retryable())
                .isEqualTo(true);
    }

    @Test
    void classifiesLengthFinishReasonAsRetryableOutputTruncation() {
        responseBody.set("""
                {"id":"req-1","choices":[{"finish_reason":"length","message":{"content":"{\\"risk\\":\\"LOW\\"}"}}],"usage":{"prompt_tokens":12,"completion_tokens":200}}
                """);

        assertThatThrownBy(() -> provider.generate(request()))
                .isInstanceOf(ProviderException.class)
                .extracting(error -> ((ProviderException) error).code(), error -> ((ProviderException) error).retryable())
                .containsExactly("AI_PROVIDER_OUTPUT_TRUNCATED", true);
    }

    @Test
    void classifiesContentJsonEofAsRetryableOutputTruncation() {
        responseBody.set("""
                {"id":"req-1","choices":[{"message":{"content":"{\\"entries\\":[{\\"memo\\":\\"bank transfer"}}],"usage":{"prompt_tokens":12,"completion_tokens":200}}
                """);

        assertThatThrownBy(() -> provider.generate(request()))
                .isInstanceOf(ProviderException.class)
                .extracting(error -> ((ProviderException) error).code(), error -> ((ProviderException) error).retryable())
                .containsExactly("AI_PROVIDER_OUTPUT_TRUNCATED", true);
    }

    @Test
    void classifiesMalformedGeneratedJsonAsRetryableOutputFailure() {
        responseBody.set("""
                {"id":"req-1","choices":[{"finish_reason":"stop","message":{"content":"{\\"risk\\":LOW}"}}],"usage":{"prompt_tokens":12,"completion_tokens":4}}
                """);

        assertThatThrownBy(() -> provider.generate(request()))
                .isInstanceOf(ProviderException.class)
                .extracting(error -> ((ProviderException) error).code(), error -> ((ProviderException) error).retryable())
                .containsExactly("AI_PROVIDER_OUTPUT_INVALID", true);
    }

    @Test
    void classifiesProviderRefusalSeparatelyFromProtocolErrors() {
        responseBody.set("""
                {"id":"req-1","choices":[{"finish_reason":"stop","message":{"refusal":"cannot process this request"}}],"usage":{"prompt_tokens":12,"completion_tokens":4}}
                """);

        assertThatThrownBy(() -> provider.generate(request()))
                .isInstanceOf(ProviderException.class)
                .extracting(error -> ((ProviderException) error).code(), error -> ((ProviderException) error).retryable())
                .containsExactly("AI_PROVIDER_REFUSAL", false);
    }

    @Test
    void classifiesMissingContentSeparatelyFromProtocolErrors() {
        responseBody.set("""
                {"id":"req-1","choices":[{"finish_reason":"stop","message":{}}],"usage":{"prompt_tokens":12,"completion_tokens":4}}
                """);

        assertThatThrownBy(() -> provider.generate(request()))
                .isInstanceOf(ProviderException.class)
                .extracting(error -> ((ProviderException) error).code(), error -> ((ProviderException) error).retryable())
                .containsExactly("AI_PROVIDER_CONTENT_MISSING", true);
    }

    @Test
    void rejectsNativeToolsAndToolMessagesBeforeSerializingOrSendingRequest() {
        assertThatThrownBy(() -> provider.generate(nativeToolRequest()))
                .isInstanceOf(ProviderException.class)
                .extracting(error -> ((ProviderException) error).code(), error -> ((ProviderException) error).retryable())
                .containsExactly("AI_PROVIDER_CAPABILITY_UNSUPPORTED", false);
        assertThat(requestBody.get()).isNull();

        assertThatThrownBy(() -> provider.generate(toolMessageRequest()))
                .isInstanceOf(ProviderException.class)
                .extracting(error -> ((ProviderException) error).code(), error -> ((ProviderException) error).retryable())
                .containsExactly("AI_PROVIDER_CAPABILITY_UNSUPPORTED", false);
        assertThat(requestBody.get()).isNull();
    }

    private AiModelRequest request() {
        return new AiModelRequest("profile", "gpt-test", java.util.List.of(io.saasforge.ai.port.AiMessage.systemText("system"), io.saasforge.ai.port.AiMessage.userText("user")), 0.1, 200, Duration.ofSeconds(5), null, java.util.List.of(), io.saasforge.ai.port.AiToolChoiceMode.NONE, null);
    }

    private AiModelRequest structuredRequest() {
        var schema = objectMapper.createObjectNode();
        schema.put("type", "object");
        var properties = schema.putObject("properties");
        properties.putObject("outcome").put("type", "string").putArray("enum").add("FINAL");
        schema.putArray("required").add("outcome");
        schema.put("additionalProperties", false);
        return new AiModelRequest(
                "profile",
                "gpt-test",
                List.of(AiMessage.userText("return an envelope")),
                0.1,
                200,
                Duration.ofSeconds(5),
                schema,
                List.of(),
                AiToolChoiceMode.NONE,
                null
        );
    }

    private AiModelRequest nativeToolRequest() {
        return new AiModelRequest(
                "profile",
                "gpt-test",
                List.of(AiMessage.userText("lookup")),
                0.1,
                200,
                Duration.ofSeconds(5),
                objectMapper.createObjectNode().put("type", "object"),
                List.of(new AiToolDefinition(
                        "company.lookup",
                        1,
                        "Lookup company by number.",
                        objectMapper.createObjectNode().put("type", "object")
                )),
                AiToolChoiceMode.AUTO,
                null
        );
    }

    private AiModelRequest toolMessageRequest() {
        return new AiModelRequest("profile", "gpt-test", List.of(AiMessage.toolResult(
                        "call-1",
                        "company.lookup",
                        objectMapper.createObjectNode().put("companyNo", "12345678")
                )), 0.1, 200, Duration.ofSeconds(5), null, java.util.List.of(), io.saasforge.ai.port.AiToolChoiceMode.NONE, null);
    }

    private void respond(HttpExchange exchange) throws IOException {
        requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        byte[] body = responseBody.get().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(responseStatus.get(), body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }
}

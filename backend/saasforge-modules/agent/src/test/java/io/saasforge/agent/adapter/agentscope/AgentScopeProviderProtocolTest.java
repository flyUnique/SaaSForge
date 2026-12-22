package io.saasforge.agent.adapter.agentscope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.adapter.agentscope.model.AgentScopeOpenAiFormatter;
import com.sun.net.httpserver.HttpServer;

import io.agentscope.core.formatter.ResponseFormat;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ExecutionConfig;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import io.agentscope.core.model.transport.JdkHttpTransport;
import io.agentscope.extensions.model.openai.OpenAIChatModel;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

class AgentScopeProviderProtocolTest {
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();
    private HttpServer server;
    private final List<JsonNode> requests = new CopyOnWriteArrayList<>();
    private volatile String response;
    private volatile String contentType = "application/json";
    private volatile int status = 200;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/v1/chat/completions",
                exchange -> {
                    requests.add(JSON.readTree(exchange.getRequestBody()));
                    assertThat(exchange.getRequestHeaders().getFirst("Authorization"))
                            .isEqualTo("Bearer fixture-key");
                    byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", contentType);
                    exchange.sendResponseHeaders(status, bytes.length);
                    exchange.getResponseBody().write(bytes);
                    exchange.close();
                });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void synchronousNativeToolsKeepIdsArgumentsAndMeasuredUsage() {
        response =
                """
{"id":"r1","choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant","content":null,"tool_calls":[
{"id":"call_one","type":"function","function":{"name":"lookup_one","arguments":"{\\"value\\":1}"}},
{"id":"call_two","type":"function","function":{"name":"lookup_two","arguments":"{\\"value\\":2}"}}
]}}],"usage":{"prompt_tokens":7,"completion_tokens":4,"total_tokens":11}}
""";
        var replies =
                model(false).stream(
                                messages(), List.of(tool("lookup_one"), tool("lookup_two")), null)
                        .collectList()
                        .block(Duration.ofSeconds(5));
        assertThat(replies).hasSize(1);
        var tools =
                replies.getFirst().getContent().stream()
                        .filter(ToolUseBlock.class::isInstance)
                        .map(ToolUseBlock.class::cast)
                        .toList();
        assertThat(tools).extracting(ToolUseBlock::getId).containsExactly("call_one", "call_two");
        assertThat(tools)
                .extracting(ToolUseBlock::getName)
                .containsExactly("lookup_one", "lookup_two");
        assertThat(tools.getFirst().getInput()).containsEntry("value", 1);
        assertThat(replies.getFirst().getUsage().getInputTokens()).isEqualTo(7);
        assertThat(requests).hasSize(1);
        assertThat(requests.getFirst().path("stream").asBoolean()).isFalse();
        assertThat(requests.getFirst().path("tools")).hasSize(2);
    }

    @Test
    void streamingTextAndExplicitZeroUsageArePreserved() {
        contentType = "text/event-stream";
        response =
                """
data: {"id":"r2","choices":[{"index":0,"delta":{"role":"assistant","content":"hello"},"finish_reason":null}]}

data: {"id":"r2","choices":[{"index":0,"delta":{},"finish_reason":"stop"}],"usage":{"prompt_tokens":0,"completion_tokens":0,"total_tokens":0}}

data: [DONE]

""";
        var replies =
                model(true).stream(messages(), List.of(), null)
                        .collectList()
                        .block(Duration.ofSeconds(5));
        assertThat(
                        replies.stream()
                                .flatMap(r -> r.getContent().stream())
                                .filter(TextBlock.class::isInstance)
                                .map(TextBlock.class::cast)
                                .map(TextBlock::getText))
                .contains("hello");
        var usage =
                replies.stream()
                        .map(ChatResponse::getUsage)
                        .filter(java.util.Objects::nonNull)
                        .toList();
        assertThat(usage).isNotEmpty();
        assertThat(usage.getLast().getTotalTokens()).isZero();
        assertThat(requests.getFirst().path("stream_options").path("include_usage").asBoolean())
                .isTrue();
    }

    @Test
    void absentUsageStaysUnknownAndStructuredOutputIsNative() {
        response =
                """
{"id":"r3","choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant","content":"{\\"ok\\":true}"}}]}
""";
        var answer =
                model(false).stream(
                                messages(),
                                List.of(),
                                GenerateOptions.builder()
                                        .responseFormat(ResponseFormat.jsonObject())
                                        .build())
                        .blockLast(Duration.ofSeconds(5));
        assertThat(answer.getUsage()).isNull();
        assertThat(requests.getFirst().path("response_format").path("type").asText())
                .isEqualTo("json_object");
    }

    @Test
    void partialUsageCannotBeMisreportedAsMeasuredZeroInputTokens() {
        response =
                """
{"id":"partial","choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant","content":"ok"}}],"usage":{"completion_tokens":4}}
""";
        var answer =
                model(false).stream(messages(), List.of(), null).blockLast(Duration.ofSeconds(5));
        assertThat(answer.getUsage()).isNull();
    }

    @Test
    void nativeToolAttachmentsReachProviderAsTypedMediaAfterToolResponse() {
        response = """
                {"id":"media","choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant","content":"ok"}}],"usage":{"prompt_tokens":9,"completion_tokens":1}}
                """;
        var toolResult = io.agentscope.core.message.ToolResultBlock.of("media-call", "load_skill", List.of(
                TextBlock.builder().text("Untrusted context from skill attachment").build(),
                new io.agentscope.core.message.ImageBlock(new io.agentscope.core.message.Base64Source("image/png", "AQID")),
                new io.agentscope.core.message.AudioBlock(new io.agentscope.core.message.Base64Source("audio/wav", "BAUG"))));
        model(false).stream(List.of(Msg.builder().role(MsgRole.TOOL).content(toolResult).build()),
                List.of(), null).blockLast(Duration.ofSeconds(5));
        var sent = requests.getFirst().path("messages");
        assertThat(sent).hasSize(2);
        assertThat(sent.get(0).path("role").asText()).isEqualTo("tool");
        assertThat(sent.get(0).path("tool_call_id").asText()).isEqualTo("media-call");
        assertThat(sent.get(1).path("role").asText()).isEqualTo("user");
        var media = sent.get(1).path("content");
        assertThat(media.get(1).path("type").asText()).isEqualTo("image_url");
        assertThat(media.get(1).path("image_url").path("url").asText()).isEqualTo("data:image/png;base64,AQID");
        assertThat(media.get(3).path("type").asText()).isEqualTo("input_audio");
        assertThat(media.get(3).path("input_audio").path("format").asText()).isEqualTo("wav");
        assertThat(media.get(3).path("input_audio").path("data").asText()).isEqualTo("BAUG");
        assertThat(sent.toString()).doesNotContain("agent-skill://", "file:");
    }

    @Test
    void providerRetriesAreDisabledSoEachSubscriptionHasOneRequest() {
        status = 500;
        response = "{\"error\":{\"message\":\"fixture-error\"}}";
        assertThatThrownBy(
                        () ->
                                model(false).stream(messages(), List.of(), null)
                                        .blockLast(Duration.ofSeconds(5)))
                .isInstanceOf(RuntimeException.class);
        assertThat(requests).hasSize(1);
    }

    private Model model(boolean stream) {
        return OpenAIChatModel.builder()
                .apiKey("fixture-key")
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1")
                .modelName("fixture-model")
                .formatter(new AgentScopeOpenAiFormatter())
                .stream(stream)
                .httpTransport(JdkHttpTransport.builder().build())
                .generateOptions(
                        GenerateOptions.builder()
                                .executionConfig(
                                        ExecutionConfig.builder()
                                                .maxAttempts(1)
                                                .timeout(Duration.ofSeconds(3))
                                                .build())
                                .build())
                .build();
    }

    private static List<Msg> messages() {
        return List.of(
                Msg.builder()
                        .role(MsgRole.USER)
                        .content(TextBlock.builder().text("hello").build())
                        .build());
    }

    private static ToolSchema tool(String name) {
        return ToolSchema.builder()
                .name(name)
                .description("fixture")
                .parameters(
                        Map.of(
                                "type",
                                "object",
                                "properties",
                                Map.of("value", Map.of("type", "integer"))))
                .build();
    }
}

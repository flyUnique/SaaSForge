package io.saasforge.ai.adapter.provider.openaicompatible;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.adapter.provider.AiStreamFailure;
import io.saasforge.ai.port.AiModelRequest;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OpenAiStreamingTest {
    private final ObjectMapper json = new tools.jackson.databind.json.JsonMapper();
    private final AiModelRequest request = new AiModelRequest("p", "m", java.util.List.of(io.saasforge.ai.port.AiMessage.systemText("system"), io.saasforge.ai.port.AiMessage.userText("user")), 0, 100, Duration.ofSeconds(3), null, java.util.List.of(), io.saasforge.ai.port.AiToolChoiceMode.NONE, null);

    @Test void emitsContentBeforeFinalAggregateAcrossFragmentedUtf8() throws Exception {
        CountDownLatch deltaReceived = new CountDownLatch(1);
        String first = content("{\"outcome\":\"FINAL\",\"assistant\":\"你😀");
        String last = content("好\"}") + finish("stop") + usage() + "data: [DONE]\n\n";
        try (Fixture fixture = new Fixture((exchange) -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            assertThat(json.readTree(body).path("stream").asBoolean()).isTrue();
            assertThat(json.readTree(body).path("stream_options").path("include_usage").asBoolean()).isTrue();
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            for (byte b : first.getBytes(StandardCharsets.UTF_8)) { exchange.getResponseBody().write(b); exchange.getResponseBody().flush(); }
            try { assertThat(deltaReceived.await(2, TimeUnit.SECONDS)).isTrue(); } catch (InterruptedException e) { throw new RuntimeException(e); }
            exchange.getResponseBody().write(last.getBytes(StandardCharsets.UTF_8)); exchange.close();
        })) {
            var deltas = new ArrayList<String>();
            var result = fixture.provider.stream(request, text -> { deltas.add(text); deltaReceived.countDown(); }, () -> false);
            assertThat(String.join("", deltas)).isEqualTo("{\"outcome\":\"FINAL\",\"assistant\":\"你😀好\"}");
            assertThat(result.output().path("assistant").asText()).isEqualTo("你😀好");
            assertThat(result.promptTokens()).isEqualTo(12);
            assertThat(result.completionTokens()).isEqualTo(4);
        }
    }
    @Test void enforcesDecodedUtf8ByteLimitAcrossEscapedSurrogateChunks() throws Exception {
        String pair = content("x").replace("\"x\"", "\"\\ud83d\"")
                + content("x").replace("\"x\"", "\"\\ude00\"");
        try (Fixture fixture = body(content("\"") + pair + content("\"") + finish("stop") + usage() + "data: [DONE]\n\n")) {
            assertThat(fixture.provider.stream(request, text -> {}, () -> false).output().asText()).isEqualTo("😀");
        }
        try (Fixture fixture = body(content("\"" + "a".repeat(65531)) + pair + content("\"") + finish("stop") + usage() + "data: [DONE]\n\n")) {
            assertThatThrownBy(() -> fixture.provider.stream(request, text -> {}, () -> false))
                    .isInstanceOf(AiStreamFailure.class).satisfies(error -> assertThat(((AiStreamFailure)error).code()).isEqualTo("AI_STREAM_CONTENT_TOO_LARGE"));
        }
    }
    @Test void missingUsageIsUnknownAndMissingDoneCannotSucceed() throws Exception {
        for (String data : new String[]{content("{}") + finish("stop") + "data: [DONE]\n\n", content("{}") + finish("stop")}) {
            try (Fixture fixture = body(data)) {
                assertThatThrownBy(() -> fixture.provider.stream(request, text -> {}, () -> false))
                        .isInstanceOf(AiStreamFailure.class).satisfies(error -> assertThat(((AiStreamFailure)error).usage().known()).isFalse());
            }
        }
    }
    @Test void measuredUsageSurvivesLengthNativeToolsAndMalformedPlanner() throws Exception {
        for (String data : new String[]{content("{}") + finish("length"), content("bad") + finish("stop"),
                "data: {\"id\":\"r\",\"choices\":[{\"index\":0,\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"secret\"}}]}}]}\n\n" + finish("tool_calls")}) {
            try (Fixture fixture = body(data + usage() + "data: [DONE]\n\n")) {
                var deltas = new ArrayList<String>();
                assertThatThrownBy(() -> fixture.provider.stream(request, deltas::add, () -> false))
                        .isInstanceOf(AiStreamFailure.class).satisfies(error -> assertThat(((AiStreamFailure)error).usage().promptTokens()).isEqualTo(12));
                assertThat(String.join("", deltas)).doesNotContain("secret");
            }
        }
    }
    @Test void rejectsOversizedFramesDuplicateKeysAndChangingChoiceIdentity() throws Exception {
        for (String data : new String[]{"data: " + "x".repeat(262145) + "\n\n",
                "data: {\"id\":\"r\",\"id\":\"s\",\"choices\":[]}\n\n",
                content("{") + content("}").replace("\"id\":\"r\"", "\"id\":\"s\""),
                content("{}").replace("\"index\":0", "\"index\":1")}) {
            try (Fixture fixture = body(data)) {
                assertThatThrownBy(() -> fixture.provider.stream(request, text -> {}, () -> false)).isInstanceOf(AiStreamFailure.class);
            }
        }
    }
    @Test void cancellationClosesTransportWhenNoHeadersOrChunksArrive() throws Exception {
        for (boolean headers : new boolean[]{false, true}) {
            CountDownLatch entered = new CountDownLatch(1);
            CountDownLatch finish = new CountDownLatch(1);
            AtomicBoolean cancel = new AtomicBoolean();
            try (Fixture fixture = new Fixture(exchange -> {
                exchange.getRequestBody().readAllBytes();
                if (headers) { exchange.getResponseHeaders().add("Content-Type", "text/event-stream"); exchange.sendResponseHeaders(200, 0); exchange.getResponseBody().flush(); }
                entered.countDown();
                try { finish.await(4, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                exchange.close();
            }); var executor = Executors.newVirtualThreadPerTaskExecutor()) {
                var call = executor.submit(() -> fixture.provider.stream(request, text -> {}, cancel::get));
                assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
                cancel.set(true);
                assertThatThrownBy(() -> call.get(1, TimeUnit.SECONDS)).hasCauseInstanceOf(AiStreamFailure.class);
                finish.countDown();
            } finally { finish.countDown(); }
        }
    }
    private Fixture body(String data) throws Exception {
        return new Fixture(exchange -> { exchange.getRequestBody().readAllBytes(); exchange.getResponseHeaders().add("Content-Type", "text/event-stream"); exchange.sendResponseHeaders(200, 0); try { exchange.getResponseBody().write(data.getBytes(StandardCharsets.UTF_8)); } finally { exchange.close(); } });
    }
    private String content(String value) throws Exception { return "data: {\"id\":\"r\",\"choices\":[{\"index\":0,\"delta\":{\"content\":" + json.writeValueAsString(value) + "}}]}\n\n"; }
    private String finish(String reason) { return "data: {\"id\":\"r\",\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"" + reason + "\"}]}\n\n"; }
    private String usage() { return "data: {\"id\":\"r\",\"choices\":[],\"usage\":{\"prompt_tokens\":12,\"completion_tokens\":4}}\n\n"; }
    private final class Fixture implements AutoCloseable {
        final HttpServer server; final OpenAiCompatibleModelProvider provider;
        Fixture(com.sun.net.httpserver.HttpHandler handler) throws Exception {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0); server.createContext("/chat/completions", handler); server.setExecutor(Executors.newVirtualThreadPerTaskExecutor()); server.start();
            provider = new OpenAiCompatibleModelProvider(HttpClient.newHttpClient(), json, URI.create("http://127.0.0.1:" + server.getAddress().getPort()), "fixture-key");
        }
        public void close() { server.stop(0); }
    }
}

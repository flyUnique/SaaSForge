package io.saasforge.app.im.provider.west;

import io.saasforge.app.im.provider.ImProviderAdapter.Callback;
import io.saasforge.app.im.provider.ImProviderAdapter.Config;
import io.saasforge.app.im.provider.ImProviderAdapter.Inbound;
import io.saasforge.app.im.provider.ImProviderAdapter.Mode;
import io.saasforge.app.im.provider.ImProviderAdapter.Receiver;
import io.saasforge.app.im.provider.ImProviderAdapter.Transport;
import io.saasforge.app.im.provider.ImProviderAdapter.Webhook;
import io.saasforge.im.port.ImDeliveryPort.Outcome;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.URI;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WestImProviderAdapterTest {
    private static final JsonMapper JSON = new JsonMapper();
    private static final Instant NOW = Instant.parse("2026-11-28T10:00:00Z");
    private static final String SLACK_EVENT = """
            {"type":"event_callback","team_id":"T123","api_app_id":"A123","event_id":"Ev123",
             "event":{"type":"app_mention","user":"U123","channel":"C123","ts":"12345.6789", "text":"<@UBOT> hello"}}
            """;
    private static final String TELEGRAM_EVENT = """
            {"update_id":7,"message":{"message_id":9,"from":{"id":13579,"is_bot":false},
             "chat":{"id":-10013579,"type":"supergroup"},"message_thread_id":42,"is_topic_message":true,
             "text":"🧪 @example_bot hello","entities":[{"type":"mention","offset":3,"length":12}]}}
            """;
    private static final String MM_TEAM = "kwoknj9nwpypzgzy78wkw516qe";
    private static final String MM_CHANNEL = "hawos4dqtby53pd64o4a4cmeoo";
    private static final String MM_POST = "axdygg1957njfe5pu38saikdho";
    private static final String MM_USER = "rnina9994bde8mua79zqcg5hmo";
    private static final String MM_BOT = "jnina9994bde8mua79zqcg5hmo";

    @Test
    void slackVerifiesOriginalBytesAndFreshRequestBeforeReturningItsChallenge() throws Exception {
        var adapter = new SlackImProviderAdapter();
        var config = slack("T123", Mode.WEBHOOK);
        String body = "{\"type\":\"url_verification\",\"challenge\":\"verify-this\"}";
        Webhook request = signedSlack(body, NOW);
        assertThat(JSON.readTree(adapter.webhook(config, request).body()).path("challenge").asString())
                .isEqualTo("verify-this");
        assertThat(adapter.webhook(config, signedSlack(body, NOW.minusSeconds(301))).status()).isEqualTo(401);
        assertThat(adapter.webhook(config, new Webhook("POST", request.headers(), Map.of(),
                (body + " ").getBytes(UTF_8), NOW)).status()).isEqualTo(401);
    }

    @Test
    void slackUsesOnlyVerifiedWorkspaceAppAndHumanGroupMentionFacts() throws Exception {
        var adapter = new SlackImProviderAdapter();
        var request = signedSlack(SLACK_EVENT, NOW);
        assertThat(adapter.webhook(slack("T999", Mode.WEBHOOK), request).messages()).isEmpty();
        assertThat(adapter.webhook(slack("T123", Mode.WEBHOOK),
                signedSlack(SLACK_EVENT.replace("A123", "A999"), NOW)).messages()).isEmpty();
        assertThat(adapter.webhook(slack("T123", Mode.WEBHOOK),
                signedSlack(SLACK_EVENT.replace("\"user\":\"U123\"", "\"user\":\"UBOT\""), NOW)).messages()).isEmpty();
        Callback callback = adapter.webhook(slack("T123", Mode.WEBHOOK), request);
        assertThat(callback.messages()).singleElement().satisfies(message -> {
            assertThat(message.subject()).isEqualTo("U123");
            assertThat(message.messageId()).isEqualTo("Ev123");
            assertThat(message.groupId()).isEqualTo("C123");
            assertThat(message.text()).isEqualTo("hello");
            assertThat(message.conversation()).isEqualTo("C123:12345.6789");
            assertThat(message.address().path("thread_ts").asString()).isEqualTo("12345.6789");
        });
    }

    @Test
    void slackSocketAcknowledgesOnlyAfterTheRuntimeAcceptsTheMessage() throws Exception {
        var adapter = new SlackImProviderAdapter();
        var config = slack("T123", Mode.STREAM);
        for (boolean accepted : List.of(false, true)) {
            var transport = new SlackSocketFixture("wss://wss-1.slack.com/link/?ticket=fixture");
            List<Inbound> messages = new ArrayList<>();
            adapter.listen(config, transport, receiver(accepted, messages));
            assertThat(messages).singleElement().satisfies(message -> assertThat(message.messageId()).isEqualTo("Ev123"));
            assertThat(transport.socket.sent).hasSize(accepted ? 1 : 0);
            if (accepted) {
                assertThat(JSON.readTree(transport.socket.sent.getFirst()).path("envelope_id").asString())
                        .isEqualTo("receipt-1");
            }
        }
    }

    @Test
    void slackSocketRejectsProviderReturnedLookalikeHost() {
        var adapter = new SlackImProviderAdapter();
        var transport = new SlackSocketFixture("wss://wss-1.slack.com.example.test/link/?ticket=fixture");
        assertThatThrownBy(() -> adapter.listen(slack("T123", Mode.STREAM), transport, receiver(true, new ArrayList<>())))
                .isInstanceOf(IllegalStateException.class);
        assertThat(transport.opened).isFalse();
    }

    @Test
    void slackSocketRejectsAnAmbiguousReservedTicket() {
        var adapter = new SlackImProviderAdapter();
        var transport = new SlackSocketFixture("wss://wss-1.slack.com/link/?ticket=fixture&ti%63ket=");
        assertThatThrownBy(() -> adapter.listen(slack("T123", Mode.STREAM), transport, receiver(true, new ArrayList<>())))
                .isInstanceOf(IllegalStateException.class);
        assertThat(transport.opened).isFalse();
    }

    @Test
    void slackSendChecksTheAcknowledgedChannelAndPreservesTheThread() throws Exception {
        var adapter = new SlackImProviderAdapter();
        var config = slack("T123", Mode.WEBHOOK);
        var address = adapter.webhook(config, signedSlack(SLACK_EVENT, NOW)).messages().getFirst().address();
        var transport = new HttpFixture(200, "{\"ok\":true,\"channel\":\"C123\",\"ts\":\"12345.9999\"}");
        assertThat(adapter.send(config, address, "response", transport).receipt()).isEqualTo("12345.9999");
        assertThat(transport.uri).isEqualTo(URI.create("https://slack.com/api/chat.postMessage"));
        assertThat(transport.headers).containsEntry("Authorization", "Bearer xoxb-fixture");
        var body = JSON.readTree(transport.body);
        assertThat(body.path("thread_ts").asString()).isEqualTo("12345.6789");
        assertThat(body.path("mrkdwn").asBoolean()).isFalse();
        assertThat(adapter.send(config, address, "response",
                new HttpFixture(200, "{\"ok\":true,\"channel\":\"C999\",\"ts\":\"1.2\"}")).outcome())
                .isEqualTo(Outcome.UNKNOWN);
        assertThat(adapter.send(config, address, "response", new HttpFixture(429, "{}")).outcome())
                .isEqualTo(Outcome.RETRYABLE);
    }

    @Test
    void telegramRequiresTheSecretAndAProviderMentionBeforeRoutingGroupText() {
        var adapter = new TelegramImProviderAdapter(Clock.fixed(NOW, ZoneOffset.UTC));
        var config = telegram(Mode.WEBHOOK);
        assertThat(adapter.webhook(config, webhook(TELEGRAM_EVENT, Map.of())).status()).isEqualTo(401);
        assertThat(adapter.webhook(config, telegramWebhook(TELEGRAM_EVENT.replace("\"mention\"", "\"bold\"")))
                .messages()).isEmpty();
        assertThat(adapter.webhook(config, telegramWebhook(TELEGRAM_EVENT)).messages()).singleElement().satisfies(message -> {
            assertThat(message.subject()).isEqualTo("13579");
            assertThat(message.groupId()).isEqualTo("-10013579");
            assertThat(message.conversation()).isEqualTo("-10013579:42");
            assertThat(message.messageId()).isEqualTo("7");
            assertThat(message.text()).isEqualTo("🧪  hello");
            assertThat(message.address().path("message_thread_id").asLong()).isEqualTo(42);
        });
    }

    @Test
    void telegramPollingAdvancesPastUnsupportedUpdatesUsingItsPersistableOffset() {
        var adapter = new TelegramImProviderAdapter(Clock.fixed(NOW, ZoneOffset.UTC));
        var config = telegram(Mode.POLLING);
        var first = new HttpFixture(200, "{\"ok\":true,\"result\":[{\"update_id\":8}," + TELEGRAM_EVENT + "]}");
        var next = adapter.poll(config, null, first);
        assertThat(first.uri.getPath()).endsWith("/getUpdates");
        assertThat(next.messages()).extracting(Inbound::messageId).containsExactly("7");
        var second = new HttpFixture(200, "{\"ok\":true,\"result\":[]}");
        assertThat(adapter.poll(config, next.cursor(), second).cursor()).isEqualTo(next.cursor());
        assertThat(JSON.readTree(second.body).path("offset").asLong()).isEqualTo(9);
    }

    @Test
    void telegramPollingDropsAnExpiredOffsetSoALowerNewUpdateIsRouted() {
        var adapter = new TelegramImProviderAdapter(Clock.fixed(NOW, ZoneOffset.UTC));
        var transport = new HttpFixture(200, "{\"ok\":true,\"result\":[" + TELEGRAM_EVENT + "]}");
        var result = adapter.poll(telegram(Mode.POLLING), "900:" + NOW.minusSeconds(86_400).getEpochSecond(), transport);
        assertThat(JSON.readTree(transport.body).path("offset").asLong()).isZero();
        assertThat(result.messages()).extracting(Inbound::messageId).containsExactly("7");
    }

    @Test
    void telegramSendUsesNumericIdsAndOnlyAcceptsTheSameTargetReceipt() {
        var adapter = new TelegramImProviderAdapter(Clock.fixed(NOW, ZoneOffset.UTC));
        var config = telegram(Mode.WEBHOOK);
        var address = adapter.webhook(config, telegramWebhook(TELEGRAM_EVENT)).messages().getFirst().address();
        var transport = new HttpFixture(200, """
                {"ok":true,"result":{"message_id":10,"chat":{"id":-10013579},"message_thread_id":42}}
                """);
        assertThat(adapter.send(config, address, "response", transport).receipt()).isEqualTo("10");
        assertThat(transport.uri.getHost()).isEqualTo("api.telegram.org");
        var body = JSON.readTree(transport.body);
        assertThat(body.path("chat_id").isIntegralNumber()).isTrue();
        assertThat(body.path("message_thread_id").asLong()).isEqualTo(42);
        assertThat(adapter.send(config, address, "response", new HttpFixture(200,
                "{\"ok\":true,\"result\":{\"message_id\":10,\"chat\":{\"id\":-42}}}")).outcome())
                .isEqualTo(Outcome.UNKNOWN);
    }

    @Test
    void mattermostFormRejectsAnAmbiguousTokenOrAnotherTeam() {
        var adapter = new MattermostImProviderAdapter();
        var config = mattermost(MM_TEAM);
        var headers = Map.of("Content-Type", "application/x-www-form-urlencoded; charset=utf-8");
        String form = "team_id=" + MM_TEAM + "&channel_id=" + MM_CHANNEL + "&post_id=" + MM_POST + "&user_id="
                + MM_USER + "&text=%23agent+hello&trigger_word=%23agent&timestamp=" + NOW.getEpochSecond()
                + "&token=hook-fixture";
        assertThat(adapter.webhook(config, webhook(form + "&token=other", headers)).messages()).isEmpty();
        assertThat(adapter.webhook(mattermost(MM_BOT), webhook(form, headers)).status()).isEqualTo(403);
        assertThat(adapter.webhook(config, webhook(form.replace("hook-fixture", "other"), headers)).status()).isEqualTo(401);
        assertThat(adapter.webhook(config, webhook(form, headers)).messages()).singleElement().satisfies(message -> {
            assertThat(message.subject()).isEqualTo(MM_USER);
            assertThat(message.groupId()).isEqualTo(MM_CHANNEL);
            assertThat(message.conversation()).isEqualTo(MM_CHANNEL);
            assertThat(message.text()).isEqualTo("hello");
        });
    }

    @Test
    void mattermostSendPreservesTheRootAndChecksTheCreatedPost() {
        var adapter = new MattermostImProviderAdapter();
        var config = mattermost(MM_TEAM);
        String event = """
                {"team_id":"%s","channel_id":"%s","post_id":"%s","user_id":"%s","root_id":"%s",
                 "timestamp":%d,"token":"hook-fixture","text":"#agent hello","trigger_word":"#agent"}
                """.formatted(MM_TEAM, MM_CHANNEL, MM_POST, MM_USER, MM_BOT, NOW.toEpochMilli());
        var address = adapter.webhook(config, webhook(event, Map.of("Content-Type", "application/json")))
                .messages().getFirst().address();
        var transport = new HttpFixture(201, "{\"id\":\"%s\",\"channel_id\":\"%s\",\"root_id\":\"%s\"}"
                .formatted(MM_POST, MM_CHANNEL, MM_BOT));
        assertThat(adapter.send(config, address, "response", transport).receipt()).isEqualTo(MM_POST);
        assertThat(transport.uri.toString()).isEqualTo("https://mattermost.example.test/work/api/v4/posts");
        assertThat(transport.headers).containsEntry("Authorization", "Bearer bot-fixture");
        assertThat(JSON.readTree(transport.body).path("root_id").asString()).isEqualTo(MM_BOT);
    }

    @Test
    void mattermostRejectsAnAddressAfterTheServerChangesEvenWhenTheTeamMatches() {
        var adapter = new MattermostImProviderAdapter();
        var config = mattermost(MM_TEAM);
        String event = """
                {"team_id":"%s","channel_id":"%s","post_id":"%s","user_id":"%s",
                 "timestamp":%d,"token":"hook-fixture","text":"#agent hello","trigger_word":"#agent"}
                """.formatted(MM_TEAM, MM_CHANNEL, MM_POST, MM_USER, NOW.toEpochMilli());
        var address = adapter.webhook(config, webhook(event, Map.of("Content-Type", "application/json")))
                .messages().getFirst().address();
        var updated = new Config(MM_TEAM, Mode.WEBHOOK, Map.of("botUserId", MM_BOT,
                "serverUrl", "https://another-mattermost.example.test/work/"), config.secrets());
        var transport = new HttpFixture(201, "{\"id\":\"%s\",\"channel_id\":\"%s\"}".formatted(MM_POST, MM_CHANNEL));
        assertThat(adapter.send(updated, address, "response", transport).outcome()).isEqualTo(Outcome.REJECTED);
        assertThat(transport.uri).isNull();
    }

    private static Config slack(String workspace, Mode mode) {
        return new Config(workspace, mode, Map.of("appId", "A123", "botUserId", "UBOT"),
                Map.of("signingSecret", "signing-fixture", "botToken", "xoxb-fixture", "appToken", "xapp-fixture"));
    }

    private static Config telegram(Mode mode) {
        return new Config("123456", mode, Map.of("botUsername", "example_bot"),
                Map.of("webhookSecret", "hook-fixture", "botToken", "123456:bot-fixture"));
    }

    private static Config mattermost(String team) {
        return new Config(team, Mode.WEBHOOK, Map.of("botUserId", MM_BOT, "triggerWord", "#agent",
                "serverUrl", "https://mattermost.example.test/work/"),
                Map.of("webhookToken", "hook-fixture", "botToken", "bot-fixture"));
    }

    private static Webhook signedSlack(String payload, Instant signedAt) throws Exception {
        Mac hmac = Mac.getInstance("HmacSHA256");
        hmac.init(new SecretKeySpec("signing-fixture".getBytes(UTF_8), "HmacSHA256"));
        String timestamp = Long.toString(signedAt.getEpochSecond());
        String signature = "v0=" + HexFormat.of().formatHex(hmac.doFinal(("v0:" + timestamp + ":" + payload).getBytes(UTF_8)));
        return webhook(payload, Map.of("X-Slack-Request-Timestamp", timestamp, "X-Slack-Signature", signature));
    }

    private static Webhook telegramWebhook(String payload) {
        return webhook(payload, Map.of("X-Telegram-Bot-Api-Secret-Token", "hook-fixture"));
    }

    private static Webhook webhook(String payload, Map<String, String> headers) {
        return new Webhook("POST", headers, Map.of(), payload.getBytes(UTF_8), NOW);
    }

    private static Receiver receiver(boolean accepted, List<Inbound> messages) {
        return new Receiver() {
            @Override public boolean accept(Inbound inbound) {
                messages.add(inbound);
                return accepted;
            }
            @Override public boolean isActive() { return true; }
        };
    }

    private static class HttpFixture implements Transport {
        URI uri;
        Map<String, String> headers;
        byte[] body;
        final Response response;

        HttpFixture(int status, String response) {
            this.response = new Response(status, response.getBytes(UTF_8));
        }

        @Override public Response exchange(String method, URI uri, Map<String, String> headers, byte[] body) {
            assertThat(method).isEqualTo("POST");
            this.uri = uri;
            this.headers = headers;
            this.body = body;
            return response;
        }

        @Override public WebSocket socket(URI uri, WebSocket.Listener listener) throws IOException {
            throw new IOException("Unexpected websocket");
        }
    }

    private static final class SlackSocketFixture extends HttpFixture {
        final FakeSocket socket = new FakeSocket();
        boolean opened;

        SlackSocketFixture(String uri) {
            super(200, JSON.createObjectNode().put("ok", true).put("url", uri).toString());
        }

        @Override public WebSocket socket(URI uri, WebSocket.Listener listener) {
            opened = true;
            assertThat(this.uri.getPath()).isEqualTo("/api/apps.connections.open");
            assertThat(headers).containsEntry("Authorization", "Bearer xapp-fixture");
            listener.onOpen(socket);
            listener.onText(socket, "{\"type\":\"events_api\",\"envelope_id\":\"receipt-1\",\"payload\":" + SLACK_EVENT + "}", true);
            listener.onClose(socket, 1000, "end of fixture");
            return socket;
        }
    }

    private static final class FakeSocket implements WebSocket {
        final List<String> sent = new ArrayList<>();

        @Override public CompletableFuture<WebSocket> sendText(CharSequence data, boolean last) {
            sent.add(data.toString());
            return CompletableFuture.completedFuture(this);
        }
        @Override public CompletableFuture<WebSocket> sendBinary(ByteBuffer data, boolean last) { throw new AssertionError(); }
        @Override public CompletableFuture<WebSocket> sendPing(ByteBuffer message) { return CompletableFuture.completedFuture(this); }
        @Override public CompletableFuture<WebSocket> sendPong(ByteBuffer message) { return CompletableFuture.completedFuture(this); }
        @Override public CompletableFuture<WebSocket> sendClose(int statusCode, String reason) { return CompletableFuture.completedFuture(this); }
        @Override public void request(long n) { }
        @Override public String getSubprotocol() { return ""; }
        @Override public boolean isOutputClosed() { return false; }
        @Override public boolean isInputClosed() { return false; }
        @Override public void abort() { }
    }
}

package io.saasforge.app.im.provider.west;

import io.saasforge.app.im.provider.ImProviderAdapter.Attachment;
import io.saasforge.app.im.provider.ImProviderAdapter.AttachmentData;
import io.saasforge.app.im.provider.ImProviderAdapter.Config;
import io.saasforge.app.im.provider.ImProviderAdapter.InvalidAttachment;
import io.saasforge.app.im.provider.ImProviderAdapter.Mode;
import io.saasforge.app.im.provider.ImProviderAdapter.Transport;
import io.saasforge.app.im.provider.ImProviderAdapter.Webhook;
import io.saasforge.im.port.ImDeliveryPort.Outcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static io.saasforge.app.im.provider.west.WestImProtocol.JSON;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WestImMediaTest {
    private static final Instant NOW = Instant.parse("2026-11-29T02:00:00Z");
    private static final byte[] MEDIA = "abc".getBytes(UTF_8);
    private static final Config SLACK = new Config("T123", Mode.WEBHOOK, Map.of("appId", "A123", "botUserId", "UBOT"),
            Map.of("botToken", "xoxb-fixture", "signingSecret", "signature-fixture"));
    private static final Config MATTERMOST = new Config("team1", Mode.WEBHOOK,
            Map.of("serverUrl", "https://mattermost.example.test/base", "botUserId", "bot123"),
            Map.of("botToken", "bot-fixture", "webhookToken", "callback-fixture"));

    @Test
    void slackResolvesAuthenticatedFileIdentityAndNeverForwardsBearerToAnExternalFileHost() throws Exception {
        var adapter = new SlackImProviderAdapter();
        var event = adapter.webhook(SLACK, slackFileEvent()).messages().getFirst();
        assertThat(event.text()).isEmpty();
        Attachment attachment = event.attachments().getFirst();
        assertThat(attachment.reference().toString()).doesNotContain("https://");
        var calls = new AtomicInteger();
        var data = adapter.download(SLACK, attachment, 8, (method, uri, headers, body) -> {
            assertThat(method).isEqualTo("GET");
            assertThat(headers).containsEntry("Authorization", "Bearer xoxb-fixture");
            if (calls.incrementAndGet() == 1) {
                assertThat(uri.toString()).isEqualTo("https://slack.com/api/files.info?file=F123");
                return json(200, slackFile("https://files.slack.com/files-pri/T123-F123/download/proof.txt"));
            }
            assertThat(uri.getHost()).isEqualTo("files.slack.com");
            return new Transport.Response(200, MEDIA);
        });
        assertThat(data.bytes()).isEqualTo(MEDIA);
        assertThat(data.filename()).isEqualTo("provider-proof.txt");

        assertThatThrownBy(() -> adapter.download(SLACK, attachment, 8, (method, uri, headers, body) -> {
            assertThat(uri.getHost()).isEqualTo("slack.com");
            return json(200, slackFile("https://files.slack.com.attacker.example/download/proof.txt"));
        })).isInstanceOf(InvalidAttachment.class);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void slackUploadsPrivatelyThenPublishesOnlyOnceInTheOriginalThread(boolean matches) throws Exception {
        var adapter = new SlackImProviderAdapter();
        var route = adapter.webhook(SLACK, slackFileEvent()).messages().getFirst().address();
        var fixture = new Transport() {
            int writes;
            int uploads;

            @Override public void beforeDelivery() { writes++; }

            @Override public Response exchange(String method, URI uri, Map<String, String> headers, byte[] body) {
                var payload = JSON.readTree(body);
                assertThat(headers).containsEntry("Authorization", "Bearer xoxb-fixture");
                if (uri.getPath().endsWith("files.getUploadURLExternal")) {
                    assertThat(writes).isZero();
                    assertThat(payload.path("length").asInt()).isEqualTo(3);
                    return json(200, "{\"ok\":true,\"file_id\":\"F999\",\"upload_url\":\"https://files.slack.com/upload/v1/ticket\"}");
                }
                assertThat(uri.getPath()).endsWith("files.completeUploadExternal");
                assertThat(writes).isEqualTo(1);
                assertThat(payload.path("channel_id").asString()).isEqualTo("D123");
                assertThat(payload.path("thread_ts").asString()).isEqualTo("12345.6789");
                assertThat(payload.path("files").get(0).path("id").asString()).isEqualTo("F999");
                return json(200, "{\"ok\":true,\"files\":[{\"id\":\"%s\"}]}".formatted(matches ? "F999" : "F123"));
            }

            @Override public Response upload(URI uri, Map<String, String> headers, byte[] body) {
                assertThat(uri.toString()).isEqualTo("https://files.slack.com/upload/v1/ticket");
                assertThat(headers).doesNotContainKey("Authorization");
                assertThat(body).isEqualTo(MEDIA);
                assertThat(writes).isZero();
                uploads++;
                return json(200, "OK - 3");
            }
        };
        var result = adapter.sendAttachments(SLACK, route, "look", List.of(file()), "delivery-1", fixture);
        assertThat(result.outcome()).isEqualTo(matches ? Outcome.ACCEPTED : Outcome.UNKNOWN);
        assertThat(result.receipt()).isEqualTo(matches ? "F999" : null);
        assertThat(fixture.writes).isEqualTo(1);
        assertThat(fixture.uploads).isEqualTo(1);
    }

    @Test
    void mattermostPinsDownloadsToTheVerifiedOriginalPost() throws Exception {
        var adapter = new MattermostImProviderAdapter();
        var inbound = adapter.webhook(MATTERMOST, mattermostFileEvent()).messages().getFirst();
        assertThat(inbound.text()).isEmpty();
        var attachment = inbound.attachments().getFirst();
        var data = adapter.download(MATTERMOST, attachment, 8, (method, uri, headers, body) -> {
            assertThat(uri.getHost()).isEqualTo("mattermost.example.test");
            assertThat(headers).containsEntry("Authorization", "Bearer bot-fixture");
            if (uri.getPath().equals("/base/api/v4/files/file123/info")) {
                return json(200, mattermostInfo("post123"));
            }
            assertThat(uri.getPath()).isEqualTo("/base/api/v4/files/file123");
            return new Transport.Response(200, MEDIA);
        });
        assertThat(data.bytes()).isEqualTo(MEDIA);
        assertThatThrownBy(() -> adapter.download(MATTERMOST, attachment, 8, (method, uri, headers, body) -> {
            assertThat(uri.getPath()).endsWith("/info");
            return json(200, mattermostInfo("unrelated-post"));
        })).isInstanceOf(InvalidAttachment.class);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void mattermostUploadsThenPostsAndValidatesFileAndThreadReceipt(boolean matches) {
        var adapter = new MattermostImProviderAdapter();
        var route = adapter.webhook(MATTERMOST, mattermostFileEvent()).messages().getFirst().address();
        var fixture = new Transport() {
            int writes;
            int uploads;

            @Override public void beforeDelivery() { writes++; }

            @Override public Response exchange(String method, URI uri, Map<String, String> headers, byte[] body) {
                assertThat(uri.getPath()).isEqualTo("/base/api/v4/posts");
                assertThat(writes).isEqualTo(1);
                var payload = JSON.readTree(body);
                assertThat(payload.path("channel_id").asString()).isEqualTo("channel123");
                assertThat(payload.path("root_id").asString()).isEqualTo("root123");
                assertThat(payload.path("file_ids").get(0).asString()).isEqualTo("uploaded123");
                return json(201, """
                        {"id":"out123","channel_id":"channel123","root_id":"root123","file_ids":["%s"]}
                        """.formatted(matches ? "uploaded123" : "wrong123"));
            }

            @Override public Response upload(URI uri, Map<String, String> headers, byte[] body) throws IOException {
                assertThat(writes).isZero();
                assertThat(uri.getPath()).isEqualTo("/base/api/v4/files");
                assertThat(headers).containsEntry("Authorization", "Bearer bot-fixture");
                assertThat(new String(body, UTF_8)).contains("name=\"channel_id\"", "channel123", "name=\"files\"", "abc");
                uploads++;
                return json(201, "{\"file_infos\":[{\"id\":\"uploaded123\",\"channel_id\":\"channel123\",\"size\":3}]}");
            }
        };
        var result = adapter.sendAttachments(MATTERMOST, route, "", List.of(file()), "delivery-1", fixture);
        assertThat(result.outcome()).isEqualTo(matches ? Outcome.ACCEPTED : Outcome.UNKNOWN);
        assertThat(result.receipt()).isEqualTo(matches ? "out123" : null);
        assertThat(fixture.writes).isEqualTo(1);
        assertThat(fixture.uploads).isEqualTo(1);
    }

    @Test
    void telegramSendsTheDocumentToTheOriginalTopicInOneMultipartRequest() {
        var config = new Config("123", Mode.WEBHOOK, Map.of(), Map.of("botToken", "123:token-fixture"));
        var address = JSON.createObjectNode().put("bot_id", "123").put("chat_id", -916).put("message_thread_id", 52);
        var writes = new AtomicInteger();
        var fixture = new Transport() {
            @Override public void beforeDelivery() { writes.incrementAndGet(); }
            @Override public Response exchange(String method, URI uri, Map<String, String> headers, byte[] body) {
                throw new AssertionError("Unexpected Telegram request");
            }
            @Override public Response upload(URI uri, Map<String, String> headers, byte[] body) {
                assertThat(writes.get()).isOne();
                assertThat(uri.getPath()).isEqualTo("/bot123:token-fixture/sendDocument");
                assertThat(headers.get("Content-Type")).startsWith("multipart/form-data; boundary=");
                assertThat(new String(body, UTF_8)).contains("name=\"chat_id\"\r\n\r\n-916", "name=\"message_thread_id\"\r\n\r\n52",
                        "name=\"document\"; filename=\"proof.txt\"", "name=\"caption\"\r\n\r\nreview", "abc");
                return json(200, "{\"ok\":true,\"result\":{\"message_id\":76,\"message_thread_id\":52,\"chat\":{\"id\":-916}}}");
            }
        };
        var result = new TelegramImProviderAdapter().sendAttachments(config, address, "review", List.of(file()), "one", fixture);
        assertThat(result.outcome()).isEqualTo(Outcome.ACCEPTED);
        assertThat(result.receipt()).isEqualTo("76");
        assertThat(writes.get()).isOne();
    }

    private static AttachmentData file() { return new AttachmentData("proof.txt", "text/plain", MEDIA); }

    private static String slackFile(String url) {
        return "{\"ok\":true,\"file\":{\"id\":\"F123\",\"name\":\"provider-proof.txt\",\"mimetype\":\"text/plain\","
                + "\"size\":3,\"ims\":[\"D123\"],\"url_private_download\":\"" + url + "\"}}";
    }

    private static String mattermostInfo(String post) {
        return "{\"id\":\"file123\",\"post_id\":\"" + post + "\",\"channel_id\":\"channel123\","
                + "\"name\":\"provider-proof.txt\",\"mime_type\":\"text/plain\",\"size\":3}";
    }

    private static Webhook slackFileEvent() throws Exception {
        byte[] body = """
                {"type":"event_callback","team_id":"T123","api_app_id":"A123","event_id":"EV123",
                 "event":{"type":"message","subtype":"file_share","user":"U123","channel":"D123","channel_type":"im",
                  "thread_ts":"12345.6789","files":[{"id":"F123","name":"proof.txt","size":3,"mimetype":"text/plain"}]}}
                """.getBytes(UTF_8);
        String timestamp = Long.toString(NOW.getEpochSecond());
        var hmac = Mac.getInstance("HmacSHA256");
        hmac.init(new SecretKeySpec(SLACK.secret("signingSecret").getBytes(UTF_8), "HmacSHA256"));
        hmac.update(("v0:" + timestamp + ":").getBytes(UTF_8));
        return new Webhook("POST", Map.of("X-Slack-Request-Timestamp", timestamp,
                "X-Slack-Signature", "v0=" + HexFormat.of().formatHex(hmac.doFinal(body))), Map.of(), body, NOW);
    }

    private static Webhook mattermostFileEvent() {
        String body = """
                {"token":"callback-fixture","team_id":"team1","user_id":"user123","channel_id":"channel123",
                 "post_id":"post123","root_id":"root123","file_ids":["file123"],"timestamp":%d}
                """.formatted(NOW.getEpochSecond());
        return new Webhook("POST", Map.of("Content-Type", "application/json"), Map.of(), body.getBytes(UTF_8), NOW);
    }

    private static Transport.Response json(int status, String body) { return new Transport.Response(status, body.getBytes(UTF_8)); }
}

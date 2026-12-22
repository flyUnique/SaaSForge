package io.saasforge.app.im.provider.device;

import java.io.IOException;
import java.net.URI;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import io.saasforge.app.im.provider.ImProviderAdapter.Callback;
import io.saasforge.app.im.provider.ImProviderAdapter.Config;
import io.saasforge.app.im.provider.ImProviderAdapter.Inbound;
import io.saasforge.app.im.provider.ImProviderAdapter.Mode;
import io.saasforge.app.im.provider.ImProviderAdapter.Receiver;
import io.saasforge.app.im.provider.ImProviderAdapter.Transport;
import io.saasforge.app.im.provider.ImProviderAdapter.Webhook;
import io.saasforge.app.im.provider.ImProviderEnrollment.Phase;
import io.saasforge.im.port.ImDeliveryPort.Outcome;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DeviceImProviderAdaptersTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String DING_TOPIC = "/v1.0/im/bot/messages/get";
    private static final String QQ_ACK = "{\"op\":12}";

    @Test
    void dingTalkAuthenticatesCallbacksAndAcknowledgesOnlyDurableMessages() throws Exception {
        var adapter = new DingTalkImProviderAdapter();
        var received = new ArrayList<Inbound>();
        var replies = new ArrayList<JsonNode>();
        String valid = """
                {"msgId":"message-1", "conversationId":"chat-1", "senderStaffId":"user-1",
                 "chatbotCorpId":"corp-1", "senderCorpId":"corp-1", "robotCode":"robot-1",
                 "conversationType":"1", "msgtype":"text", "text":{"content":" hello "}}
                """;
        var transport = new StubTransport() {
            @Override
            public Response exchange(String method, URI uri, Map<String, String> headers, byte[] body) {
                assertThat(uri.toString()).isEqualTo("https://api.dingtalk.com/v1.0/gateway/connections/open");
                JsonNode registration = JSON.readTree(body);
                assertThat(registration.path("clientId").asString()).isEqualTo("client-1");
                assertThat(registration.path("subscriptions").get(0).path("topic").asString()).isEqualTo(DING_TOPIC);
                return response(200, """
                        {"endpoint":"wss://wss-open-connection.dingtalk.com:443/connect","ticket":"ticket+one"}
                        """);
            }

            @Override
            public WebSocket socket(URI uri, WebSocket.Listener listener) {
                assertThat(uri.toString()).isEqualTo("wss://wss-open-connection.dingtalk.com:443/connect?ticket=ticket%2Bone");
                var socket = mock(WebSocket.class);
                when(socket.sendText(any(CharSequence.class), eq(true))).thenAnswer(call -> {
                    replies.add(JSON.readTree(call.getArgument(0, CharSequence.class).toString()));
                    return CompletableFuture.completedFuture(socket);
                });
                listener.onOpen(socket);
                String frame = dingFrame(valid.replace("\"senderCorpId\":\"corp-1\"", "\"senderCorpId\":\"another-corp\""), "invalid");
                listener.onText(socket, frame, true);
                frame = dingFrame(valid, "unconfirmed");
                listener.onText(socket, frame.substring(0, 20), false);
                listener.onText(socket, frame.substring(20), true);
                listener.onText(socket, dingFrame(valid, "confirmed"), true);
                listener.onClose(socket, 1000, "");
                return socket;
            }
        };
        adapter.listen(ding(), transport, new Receiver() {
            @Override
            public boolean accept(Inbound event) {
                received.add(event);
                return received.size() == 2;
            }

            @Override
            public boolean isActive() {
                return true;
            }
        });

        assertThat(received).hasSize(2);
        assertThat(received.getFirst().subject()).isEqualTo("user-1");
        assertThat(received.getFirst().conversation()).isEqualTo("chat-1");
        assertThat(received.getFirst().text()).isEqualTo("hello");
        assertThat(replies).extracting(reply -> reply.path("code").asInt()).containsExactly(400, 500, 200);
        assertThat(replies.getLast().path("headers").path("messageId").asString()).isEqualTo("confirmed");
    }

    @Test
    void dingTalkUsesRobotApiAndSeparatesPerRecipientFailures() {
        var adapter = new DingTalkImProviderAdapter();
        var requests = new ArrayList<String>();
        var transport = new StubTransport() {
            @Override
            public Response exchange(String method, URI uri, Map<String, String> headers, byte[] body) {
                requests.add(uri.getPath());
                var request = JSON.readTree(body);
                if (uri.getPath().endsWith("accessToken")) {
                    assertThat(request.path("appKey").asString()).isEqualTo("client-1");
                    return response(200, "{\"accessToken\":\"access\",\"expireIn\":7200}");
                }
                assertThat(headers).containsEntry("x-acs-dingtalk-access-token", "access");
                assertThat(request.path("userIds").get(0).asString()).isEqualTo("user-1");
                assertThat(request.path("robotCode").asString()).isEqualTo("robot-1");
                assertThat(JSON.readTree(request.path("msgParam").asString()).path("text").asString()).isEqualTo("reply");
                return response(200, "{\"flowControlledStaffIdList\":[\"user-1\"]}");
            }
        };

        var result = adapter.send(ding(), JSON.readTree("{\"recipient\":\"user-1\",\"kind\":\"PRIVATE\"}"), "reply", transport);
        assertThat(result.outcome()).isEqualTo(Outcome.RETRYABLE);
        assertThat(requests).containsExactly("/v1.0/oauth2/accessToken", "/v1.0/robot/oToMessages/batchSend");
    }

    @Test
    void dingTalkEnrollmentRequiresPrivateProofThroughTheNewAppAuthenticatedStream() {
        Instant now = Instant.ofEpochSecond(1725442341L);
        var adapter = new DingTalkImProviderAdapter(Clock.fixed(now, ZoneOffset.UTC));
        var instruction = new java.util.concurrent.atomic.AtomicReference<String>();
        var ackCodes = new ArrayList<Integer>();
        var bindingFields = new String[] {"sender-other", "group", "private"};
        var transport = new StubTransport() {
            @Override
            public Response exchange(String method, URI uri, Map<String, String> headers, byte[] body, Duration timeout) {
                assertThat(method).isEqualTo("POST");
                assertThat(timeout).isLessThanOrEqualTo(Duration.ofSeconds(8));
                JsonNode request = JSON.readTree(body);
                return switch (uri.toString()) {
                    case "https://oapi.dingtalk.com/app/registration/init" -> {
                        assertThat(request.path("source").asString()).isEqualTo("DING_DWS_CLAW");
                        yield response(200, "{\"errcode\":0,\"nonce\":\"provider-nonce\"}");
                    }
                    case "https://oapi.dingtalk.com/app/registration/begin" -> {
                        assertThat(request.path("nonce").asString()).isEqualTo("provider-nonce");
                        yield response(200, """
                                {"errcode":0,"device_code":"provider-device","expires_in":3600,"interval":2,
                                 "verification_uri_complete":"https://open-dev.dingtalk.com/openapp/registration/verify?device=test"}
                                """);
                    }
                    case "https://oapi.dingtalk.com/app/registration/poll" -> {
                        assertThat(request.path("device_code").asString()).isEqualTo("provider-device");
                        yield response(200, "{\"errcode\":0,\"status\":\"SUCCESS\",\"client_id\":\"new-client\",\"client_secret\":\"new-secret\"}");
                    }
                    case "https://api.dingtalk.com/v1.0/gateway/connections/open" -> {
                        assertThat(request.path("clientId").asString()).isEqualTo("new-client");
                        assertThat(request.path("clientSecret").asString()).isEqualTo("new-secret");
                        yield response(200, """
                                {"endpoint":"wss://wss-open-connection-union.dingtalk.com:443/connect","ticket":"ticket-verified"}
                                """);
                    }
                    default -> throw new AssertionError("Unexpected enrollment request");
                };
            }

            @Override
            public WebSocket socket(URI uri, WebSocket.Listener listener) {
                assertThat(uri.toString()).isEqualTo("wss://wss-open-connection-union.dingtalk.com:443/connect?ticket=ticket-verified");
                var socket = mock(WebSocket.class);
                when(socket.sendText(any(CharSequence.class), eq(true))).thenAnswer(call -> {
                    ackCodes.add(JSON.readTree(call.getArgument(0, CharSequence.class).toString()).path("code").asInt());
                    return CompletableFuture.completedFuture(socket);
                });
                listener.onOpen(socket);
                String proof = instruction.get();
                String trusted = """
                        {"msgId":"message-proof","conversationId":"private-conversation","senderStaffId":"member-proof",
                         "chatbotCorpId":"corp-verified","senderCorpId":"corp-verified","robotCode":"robot-verified",
                         "conversationType":"1","msgtype":"text","text":{"content":"%s"}}
                        """.formatted(proof);
                listener.onText(socket, dingFrame(trusted.replace("\"senderCorpId\":\"corp-verified\"", "\"senderCorpId\":\"corp-foreign\""), bindingFields[0]), true);
                listener.onText(socket, dingFrame(trusted.replace("\"conversationType\":\"1\"", "\"conversationType\":\"2\""), bindingFields[1]), true);
                listener.onText(socket, dingFrame(trusted, bindingFields[2]), true);
                listener.onClose(socket, 1000, "");
                return socket;
            }
        };

        var qr = adapter.start(transport);
        assertThat(qr.qrContent()).startsWith("https://open-dev.dingtalk.com/openapp/registration/");
        assertThat(qr.expiresAt()).isEqualTo(now.plusSeconds(900));
        var candidate = adapter.poll(qr.state(), null, transport);
        assertThat(candidate.phase()).isEqualTo(Phase.WAIT_MESSAGE);
        assertThat(candidate.instruction()).matches("/connect [a-f0-9]{32}");
        assertThat(candidate.secrets()).isEmpty();
        instruction.set(candidate.instruction());
        var result = adapter.poll(candidate.state(), null, transport);
        assertThat(result.phase()).isEqualTo(Phase.COMPLETE);
        assertThat(result.accountId()).isEqualTo("new-client");
        assertThat(result.settings()).containsEntry("corp_id", "corp-verified").containsEntry("robot_code", "robot-verified");
        assertThat(result.secrets()).containsEntry("app_secret", "new-secret");
        assertThat(ackCodes).containsExactly(200, 200, 500);
    }

    @Test
    void wechatFiltersOwnerAndCarriesNativeCursorAndReplyContext() {
        var adapter = new WechatImProviderAdapter();
        var config = new Config("ilink-bot", Mode.POLLING, Map.of("owner_id", "scanner"), Map.of("bot_token", "bot-key"));
        var transport = new StubTransport() {
            @Override
            public Response exchange(String method, URI uri, Map<String, String> headers, byte[] body, Duration timeout) {
                assertThat(timeout).isEqualTo(Duration.ofSeconds(50));
                assertThat(uri.toString()).isEqualTo("https://ilinkai.weixin.qq.com/ilink/bot/getupdates");
                assertThat(headers).containsEntry("AuthorizationType", "ilink_bot_token").containsEntry("Authorization", "Bearer bot-key");
                assertThat(JSON.readTree(body).path("get_updates_buf").asString()).isEqualTo("cursor-1");
                return response(200, """
                        {"ret":0,"get_updates_buf":"cursor-2","msgs":[
                            {"message_id":9007199254740993,"message_type":1,"from_user_id":"scanner",
                             "session_id":"session-1","context_token":"private-context","item_list":[
                                 {"type":1,"text_item":{"text":"first"}},{"type":1,"text_item":{"text":"second"}}]},
                            {"message_id":3,"message_type":1,"from_user_id":"other",
                             "context_token":"other-context","item_list":[{"type":1,"text_item":{"text":"ignore"}}]}]}
                        """);
            }

            @Override
            public Response exchange(String method, URI uri, Map<String, String> headers, byte[] body) {
                assertThat(uri.toString()).isEqualTo("https://ilinkai.weixin.qq.com/ilink/bot/sendmessage");
                var message = JSON.readTree(body).path("msg");
                assertThat(message.path("context_token").asString()).isEqualTo("private-context");
                assertThat(message.path("to_user_id").asString()).isEqualTo("scanner");
                assertThat(message.path("client_id").asString()).isNotBlank();
                return response(200, "{\"ret\":0}");
            }
        };

        var result = adapter.poll(config, "cursor-1", transport);
        assertThat(result.cursor()).isEqualTo("cursor-2");
        assertThat(result.messages()).hasSize(1);
        var message = result.messages().getFirst();
        assertThat(message.messageId()).isEqualTo("9007199254740993");
        assertThat(message.text()).isEqualTo("first\nsecond");
        assertThat(adapter.send(config, message.address(), "reply", transport).outcome()).isEqualTo(Outcome.ACCEPTED);
    }

    @Test
    void wechatRejectsUntrustedOriginsBeforeMakingRequests() {
        var config = new Config("bot", Mode.POLLING, Map.of("api_origin", "https://ilinkai.weixin.qq.com@other.example"), Map.of("bot_token", "bot-key"));

        assertThatThrownBy(() -> new WechatImProviderAdapter().poll(config, "", new StubTransport()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void wechatEnrollmentFollowsTrustedRegionalRouteAndBindsVerifiedScanner() {
        Instant now = Instant.ofEpochSecond(1725442341L);
        var adapter = new WechatImProviderAdapter(Clock.fixed(now, ZoneOffset.UTC));
        var links = new ArrayList<String>();
        var transport = new StubTransport() {
            @Override
            public Response exchange(String method, URI uri, Map<String, String> headers, byte[] body, Duration timeout) {
                links.add(uri.toString());
                assertThat(headers).containsEntry("iLink-App-Id", "bot");
                return switch (links.size()) {
                    case 1 -> response(200, """
                            {"qrcode":"challenge+1","qrcode_img_content":"https://liteapp.weixin.qq.com/q/scan-this",
                             "expire_time":1725442441}
                            """);
                    case 2 -> response(200, "{\"status\":\"scaned_but_redirect\",\"redirect_host\":\"ilinkai-r1.weixin.qq.com\"}");
                    case 3 -> response(200, "{\"status\":\"need_verifycode\"}");
                    case 4 -> response(200, """
                            {"status":"confirmed", "bot_token":"verified-token", "ilink_bot_id":"verified-bot",
                             "ilink_user_id":"verified-scanner","baseurl":"https://ilinkai-r1.weixin.qq.com/"}
                            """);
                    default -> throw new AssertionError("Unexpected enrollment request");
                };
            }
        };

        var challenge = adapter.start(transport);
        assertThat(challenge.qrContent()).isEqualTo("https://liteapp.weixin.qq.com/q/scan-this");
        assertThat(challenge.expiresAt()).isEqualTo(now.plusSeconds(100));
        var regional = adapter.poll(challenge.state(), "", transport);
        assertThat(regional.phase()).isEqualTo(Phase.WAIT_SCAN);
        var pin = adapter.poll(regional.state(), "", transport);
        assertThat(pin.phase()).isEqualTo(Phase.WAIT_PIN);
        var result = adapter.poll(pin.state(), "123456", transport);
        assertThat(result.phase()).isEqualTo(Phase.COMPLETE);
        assertThat(result.accountId()).isEqualTo("verified-bot");
        assertThat(result.settings()).containsEntry("owner_id", "verified-scanner")
                .containsEntry("api_origin", "https://ilinkai-r1.weixin.qq.com");
        assertThat(result.secrets()).containsEntry("bot_token", "verified-token");
        assertThat(links).containsExactly("https://ilinkai.weixin.qq.com/ilink/bot/get_bot_qrcode?bot_type=3",
                "https://ilinkai.weixin.qq.com/ilink/bot/get_qrcode_status?qrcode=challenge%2B1",
                "https://ilinkai-r1.weixin.qq.com/ilink/bot/get_qrcode_status?qrcode=challenge%2B1",
                "https://ilinkai-r1.weixin.qq.com/ilink/bot/get_qrcode_status?qrcode=challenge%2B1&verify_code=123456");
    }

    @Test
    void qqAnswersOfficialChallengeAndAuthenticatesExactDispatchBytes() {
        var adapter = new QqImProviderAdapter();
        var config = new Config("11111111", Mode.WEBHOOK, Map.of(), Map.of("app_secret", "DG5g3B4j9X2KOErG"));
        var now = Instant.ofEpochSecond(1725442341L);
        String challenge = "{\"d\":{\"plain_token\":\"Arq0D5A61EgUu4OxUvOp\",\"event_ts\":\"1725442341\"},\"op\":13}";
        Callback response = adapter.webhook(config, webhook(challenge, now, "", ""));
        assertThat(response.status()).isEqualTo(200);
        assertThat(JSON.readTree(response.body()).path("signature").asString())
                .isEqualTo("87befc99c42c651b3aac0278e71ada338433ae26fcb24307bdc5ad38c1adc2d01bcfcadc0842edac85e85205028a1132afe09280305f13aa6909ffc2d652c706");
        assertThat(adapter.webhook(config, webhook(challenge, now.plusSeconds(301), "", "")).status()).isEqualTo(403);

        var dispatchConfig = new Config("11111111", Mode.WEBHOOK, Map.of(), Map.of("app_secret", "naOC0ocQE3shWLAfffVLB1rhYPG7"));
        String dispatch = "{\"op\":0,\"t\":\"GROUP_AT_MESSAGE_CREATE\",\"d\":{\"id\":\"incoming-1\",\"content\":\"hello\","
                + "\"group_openid\":\"group-1\",\"author\":{\"member_openid\":\"member-1\"}}}";
        // Generated independently with Go's Ed25519 implementation over timestamp + dispatch.
        String signature = "42779222d91d6ed1ddf0542a9794dcc1dc693941ebf6505a5bdaed2e8e99373fe56268b72fa99d811ca0aca16cab9f5c53cb09452e63498c9f8b49367df72300";
        var accepted = adapter.webhook(dispatchConfig, webhook(dispatch, now, "1725442341", signature));
        assertThat(accepted.body()).isEqualTo(QQ_ACK);
        assertThat(accepted.messages()).singleElement().satisfies(message -> {
            assertThat(message.subject()).isEqualTo("member-1");
            assertThat(message.groupId()).isEqualTo("group-1");
            assertThat(message.address().path("messageId").asString()).isEqualTo("incoming-1");
        });
        assertThat(adapter.webhook(dispatchConfig, webhook(dispatch + " ", now, "1725442341", signature)).status()).isEqualTo(403);
    }

    @Test
    void qqUsesNativePassiveReplyAddressAndProviderReceipt() {
        var adapter = new QqImProviderAdapter();
        var config = new Config("12345678", Mode.WEBHOOK, Map.of(), Map.of("app_secret", "test-secret"));
        var sequences = new ArrayList<Integer>();
        var transport = new StubTransport() {
            @Override
            public Response exchange(String method, URI uri, Map<String, String> headers, byte[] body) {
                if (uri.getHost().equals("bots.qq.com")) {
                    assertThat(uri.getPath()).isEqualTo("/app/getAppAccessToken");
                    assertThat(JSON.readTree(body).path("appId").asString()).isEqualTo("12345678");
                    return response(200, "{\"access_token\":\"qq-access\",\"expires_in\":\"7200\"}");
                }
                assertThat(uri.toString()).isEqualTo("https://api.sgroup.qq.com/v2/groups/group-1/messages");
                assertThat(headers).containsEntry("Authorization", "QQBot qq-access");
                var reply = JSON.readTree(body);
                assertThat(reply.path("msg_id").asString()).isEqualTo("incoming-1");
                sequences.add(reply.path("msg_seq").asInt());
                return response(200, "{\"id\":\"reply-1\"}");
            }
        };

        JsonNode address = JSON.readTree("{\"kind\":\"GROUP\",\"recipient\":\"group-1\",\"messageId\":\"incoming-1\"}");
        var result = adapter.send(config, address, "reply", "delivery-a", transport);
        adapter.send(config, address, "reply", "delivery-a", transport);
        adapter.send(config, address, "reply", "delivery-b", transport);
        assertThat(result.outcome()).isEqualTo(Outcome.ACCEPTED);
        assertThat(result.receipt()).isEqualTo("reply-1");
        assertThat(sequences.get(0)).isPositive().isEqualTo(sequences.get(1)).isNotEqualTo(sequences.get(2));
    }

    private static Webhook webhook(String body, Instant now, String timestamp, String signature) {
        return new Webhook("POST", Map.of("X-Bot-Appid", "11111111", "X-Signature-Timestamp", timestamp,
                "X-Signature-Ed25519", signature), Map.of(), body.getBytes(StandardCharsets.UTF_8), now);
    }

    @Test void wechatPublishesAnEncryptedFileWithAStableDeliveryIdAndWithoutLeakingTheBotTokenToCdn() {
        var config = new Config("wx-fixture", Mode.POLLING, Map.of("owner_id", "alice"),
                Map.of("bot_token", "wx-secret-fixture"));
        var address = JSON.createObjectNode().put("recipient", "alice").put("context_token", "current-turn");
        byte[] plain = "receipt text".getBytes(StandardCharsets.UTF_8);
        var attachment = new io.saasforge.app.im.provider.ImProviderAdapter.AttachmentData("proof.txt", "text/plain", plain);
        var key = new java.util.concurrent.atomic.AtomicReference<String>();
        var sent = new java.util.concurrent.atomic.AtomicReference<String>();
        var writes = new java.util.concurrent.atomic.AtomicInteger();
        var transport = new StubTransport() {
            @Override public void beforeDelivery() { writes.incrementAndGet(); }
            @Override public Response exchange(String method, URI uri, Map<String, String> headers, byte[] body) {
                var payload = JSON.readTree(body);
                assertThat(headers).containsEntry("Authorization", "Bearer wx-secret-fixture");
                if (uri.getPath().endsWith("getuploadurl")) {
                    assertThat(writes.get()).isZero();
                    assertThat(payload.path("to_user_id").asText()).isEqualTo("alice");
                    key.set(payload.path("aeskey").asText());
                    return response(200, "{\"upload_param\":\"private-ticket\"}");
                }
                assertThat(uri.getPath()).endsWith("sendmessage");
                assertThat(writes.get()).isOne();
                var message = payload.path("msg");
                sent.set(message.path("client_id").asText());
                assertThat(message.path("to_user_id").asText()).isEqualTo("alice");
                assertThat(message.path("context_token").asText()).isEqualTo("current-turn");
                var file = message.path("item_list").get(0).path("file_item");
                assertThat(file.path("file_name").asText()).isEqualTo("proof.txt");
                assertThat(file.path("media").path("encrypt_query_param").asText()).isEqualTo("private-download");
                return response(200, "{\"ret\":0}");
            }
            @Override public Response upload(URI uri, Map<String, String> headers, byte[] body) {
                assertThat(uri.getHost()).isEqualTo("novac2c.cdn.weixin.qq.com");
                assertThat(uri.getPath()).isEqualTo("/c2c/upload");
                assertThat(headers).doesNotContainKey("Authorization");
                assertThat(writes.get()).isZero();
                var encryptionKey = java.util.HexFormat.of().parseHex(key.get());
                try {
                    var cipher = javax.crypto.Cipher.getInstance("AES/ECB/PKCS5Padding");
                    cipher.init(javax.crypto.Cipher.DECRYPT_MODE, new javax.crypto.spec.SecretKeySpec(encryptionKey, "AES"));
                    assertThat(cipher.doFinal(body)).isEqualTo(plain);
                } catch (java.security.GeneralSecurityException invalid) {
                    throw new AssertionError(invalid);
                }
                return new Response(200, Map.of("x-encrypted-param", "private-download"), new byte[0]);
            }
        };
        String deliveryKey = "outbound-fixture";
        var result = new WechatImProviderAdapter().sendAttachments(config, address, "", java.util.List.of(attachment), deliveryKey, transport);
        assertThat(result.outcome().name()).isEqualTo("ACCEPTED");
        assertThat(result.receipt()).isEqualTo(sent.get())
                .isEqualTo(java.util.UUID.nameUUIDFromBytes(deliveryKey.getBytes(StandardCharsets.UTF_8)).toString());
        assertThat(writes.get()).isOne();
    }

    private static Config ding() {
        return new Config("client-1", Mode.STREAM, Map.of("corp_id", "corp-1", "robot_code", "robot-1"), Map.of("app_secret", "app-key"));
    }

    private static String dingFrame(String message, String frame) {
        return JSON.writeValueAsString(Map.of("type", "CALLBACK", "headers", Map.of("topic", DING_TOPIC, "messageId", frame), "data", message));
    }

    private static Transport.Response response(int code, String body) {
        return new Transport.Response(code, body.getBytes(StandardCharsets.UTF_8));
    }

    private static class StubTransport implements Transport {
        @Override
        public Response exchange(String method, URI uri, Map<String, String> headers, byte[] body) throws IOException, InterruptedException {
            throw new AssertionError("Unexpected HTTP request");
        }
    }
}

package io.saasforge.app.im.provider.device;

import java.net.URI;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import io.saasforge.app.im.provider.ImProviderAdapter.Config;
import io.saasforge.app.im.provider.ImProviderAdapter.Inbound;
import io.saasforge.app.im.provider.ImProviderAdapter.Mode;
import io.saasforge.app.im.provider.ImProviderAdapter.Receiver;
import io.saasforge.app.im.provider.ImProviderAdapter.Transport;
import io.saasforge.app.im.provider.ImProviderEnrollment.Phase;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class QqImGatewayTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String HELLO = "{\"op\":10,\"d\":{\"heartbeat_interval\":30000}}";
    private static final String RESUMED = "{\"op\":0,\"s\":5,\"t\":\"RESUMED\",\"d\":{}}";
    private static final String READY = "{\"op\":0,\"s\":1,\"t\":\"READY\",\"d\":{\"session_id\":\"authorized-session\"}}";
    private static final String DIRECT_MESSAGE = """
            {"op":0,"s":6,"t":"C2C_MESSAGE_CREATE","d":{"id":"message-6","content":"hello","author":{"user_openid":"target"}}}
            """;

    @Test
    void gatewayResumesFromTheFencedCursorAndCheckpointsOnlyDurableEvents() throws Exception {
        var adapter = new QqImProviderAdapter();
        var config = new Config("12345", Mode.STREAM, Map.of(), Map.of("app_secret", "fixture-secret"));

        for (boolean durable : List.of(false, true)) {
            var writes = new ArrayList<JsonNode>();
            var persisted = new ArrayList<String>();
            var order = new ArrayList<String>();
            var transport = new QqTransport() {
                @Override
                public WebSocket socket(URI uri, WebSocket.Listener listener) {
                    assertThat(uri.toString()).isEqualTo("wss://api.sgroup.qq.com/websocket/");
                    return socketFrames(listener, writes, List.of(HELLO, RESUMED, "{\"op\":1}", DIRECT_MESSAGE));
                }
            };
            adapter.listen(config, transport, new Receiver() {
                @Override public boolean accept(Inbound message) {
                    assertThat(message.messageId()).isEqualTo("message-6");
                    assertThat(message.subject()).isEqualTo("target");
                    order.add("accept");
                    return durable;
                }
                @Override public boolean isActive() { return true; }
                @Override public String checkpoint() { return "{\"session\":\"durable-session\",\"seq\":5}"; }
                @Override public boolean checkpoint(String cursor) {
                    persisted.add(cursor);
                    order.add("checkpoint");
                    return true;
                }
            });

            assertThat(writes).hasSize(2);
            var resume = writes.getFirst();
            assertThat(resume.path("op").asInt()).isEqualTo(6);
            assertThat(resume.path("d").path("token").asString()).isEqualTo("QQBot fixture-access");
            assertThat(resume.path("d").path("session_id").asString()).isEqualTo("durable-session");
            assertThat(resume.path("d").path("seq").asInt()).isEqualTo(5);
            assertThat(writes.getLast().path("op").asInt()).isEqualTo(1);
            assertThat(writes.getLast().path("d").asInt()).isEqualTo(5);
            if (durable) {
                assertThat(persisted).singleElement().satisfies(cursor -> {
                    assertThat(JSON.readTree(cursor).path("session").asString()).isEqualTo("durable-session");
                    assertThat(JSON.readTree(cursor).path("seq").asInt()).isEqualTo(6);
                });
                assertThat(order).containsExactly("accept", "checkpoint");
            } else {
                assertThat(persisted).isEmpty();
                assertThat(order).containsExactly("accept");
            }
        }
    }

    @Test
    void invalidGatewaySessionClearsCheckpointBeforeReconnect() throws Exception {
        var adapter = new QqImProviderAdapter();
        var config = new Config("12345", Mode.STREAM, Map.of(), Map.of("app_secret", "fixture-secret"));
        var saved = new ArrayList<String>();
        var transport = new QqTransport() {
            @Override
            public WebSocket socket(URI uri, WebSocket.Listener listener) {
                return socketFrames(listener, new ArrayList<>(), List.of(HELLO, "{\"op\":9,\"d\":false}"));
            }
        };
        adapter.listen(config, transport, new Receiver() {
            @Override public boolean accept(Inbound message) { throw new AssertionError("Unexpected message"); }
            @Override public boolean isActive() { return true; }
            @Override public String checkpoint() { return "{\"session\":\"expired-session\",\"seq\":5}"; }
            @Override public boolean checkpoint(String cursor) { saved.add(cursor); return true; }
        });
        assertThat(saved).containsExactly((String) null);
    }

    @Test
    void qqDeviceCredentialsRemainPendingUntilGatewayAuthenticatesThem() {
        Instant now = Instant.ofEpochSecond(1725442341L);
        var adapter = new QqImProviderAdapter(Clock.fixed(now, ZoneOffset.UTC));
        var leaseChecks = new AtomicInteger();
        var registrationPolls = new AtomicInteger();
        var writes = new ArrayList<JsonNode>();
        var transport = new QqTransport() {
            private byte[] registrationKey;

            @Override
            public Response exchange(String method, URI uri, Map<String, String> headers, byte[] body) {
                if (uri.toString().equals("https://q.qq.com/lite/create_bind_task")) {
                    registrationKey = Base64.getDecoder().decode(JSON.readTree(body).path("key").asString());
                    assertThat(registrationKey).hasSize(32);
                    return response("{\"retcode\":0,\"data\":{\"task_id\":\"fixture-task\"}}");
                }
                if (uri.toString().equals("https://q.qq.com/lite/poll_bind_result")) {
                    registrationPolls.incrementAndGet();
                    assertThat(JSON.readTree(body).path("task_id").asString()).isEqualTo("fixture-task");
                    var payload = Map.of("retcode", 0, "data", Map.of("status", 2, "bot_appid", 12345,
                            "bot_encrypt_secret", encryptSecret(registrationKey, "fixture-secret")));
                    return response(JSON.writeValueAsString(payload));
                }
                return super.exchange(method, uri, headers, body);
            }

            @Override
            public WebSocket socket(URI uri, WebSocket.Listener listener) {
                return socketFrames(listener, writes, leaseChecks.incrementAndGet() == 1
                        ? List.of(HELLO) : List.of(HELLO, READY));
            }
        };
        var challenge = adapter.start(transport);
        assertThat(challenge.qrContent()).startsWith("https://q.qq.com/qqbot/openclaw/connect.html?task_id=fixture-task&");
        assertThat(challenge.expiresAt()).isEqualTo(now.plusSeconds(300));
        var pending = adapter.poll(challenge.state(), null, transport);
        assertThat(pending.phase()).isEqualTo(Phase.WAIT_SCAN);
        assertThat(pending.secrets()).isEmpty();
        var bound = adapter.poll(pending.state(), null, transport);
        assertThat(bound.phase()).isEqualTo(Phase.COMPLETE);
        assertThat(bound.accountId()).isEqualTo("12345");
        assertThat(bound.secrets()).containsEntry("app_secret", "fixture-secret");
        assertThat(registrationPolls.get()).isEqualTo(1);
        assertThat(writes).allSatisfy(handshake -> {
            assertThat(handshake.path("op").asInt()).isEqualTo(2);
            assertThat(handshake.path("d").path("intents").asInt()).isEqualTo(1 << 25);
        });
        assertThat(writes).hasSize(2);
    }

    private static WebSocket socketFrames(WebSocket.Listener listener, List<JsonNode> writes, List<String> frames) {
        var pending = new ArrayDeque<>(frames);
        var socket = mock(WebSocket.class);
        when(socket.sendText(any(CharSequence.class), eq(true))).thenAnswer(call -> {
            writes.add(JSON.readTree(call.getArgument(0, CharSequence.class).toString()));
            return CompletableFuture.completedFuture(socket);
        });
        doAnswer(call -> {
            String next = pending.pollFirst();
            if (next == null) {
                listener.onClose(socket, 1000, "");
            } else {
                listener.onText(socket, next, true);
            }
            return null;
        }).when(socket).request(anyLong());
        listener.onOpen(socket);
        return socket;
    }

    private static String encryptSecret(byte[] key, String secret) {
        byte[] nonce = new byte[12];
        try {
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
            byte[] payload = cipher.doFinal(secret.getBytes(StandardCharsets.UTF_8));
            byte[] result = new byte[nonce.length + payload.length];
            System.arraycopy(nonce, 0, result, 0, nonce.length);
            System.arraycopy(payload, 0, result, nonce.length, payload.length);
            return Base64.getEncoder().encodeToString(result);
        } catch (GeneralSecurityException unavailable) {
            throw new AssertionError(unavailable);
        }
    }

    private static class QqTransport implements Transport {
        @Override
        public Response exchange(String method, URI uri, Map<String, String> headers, byte[] body) {
            if (uri.toString().equals("https://bots.qq.com/app/getAppAccessToken")) {
                assertThat(JSON.readTree(body).path("appId").asString()).isEqualTo("12345");
                assertThat(JSON.readTree(body).path("clientSecret").asString()).isEqualTo("fixture-secret");
                return response("{\"access_token\":\"fixture-access\",\"expires_in\":3600}");
            }
            assertThat(uri.toString()).isEqualTo("https://api.sgroup.qq.com/gateway");
            assertThat(headers).containsEntry("Authorization", "QQBot fixture-access");
            return response("{\"url\":\"wss://api.sgroup.qq.com/websocket/\"}");
        }

        static Response response(String body) {
            return new Response(200, body.getBytes(StandardCharsets.UTF_8));
        }
    }
}

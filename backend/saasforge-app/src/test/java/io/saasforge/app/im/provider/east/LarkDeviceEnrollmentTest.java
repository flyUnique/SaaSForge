package io.saasforge.app.im.provider.east;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.saasforge.app.im.provider.ImProviderAdapter.Transport;
import io.saasforge.app.im.provider.ImProviderEnrollment.Phase;
import com.google.protobuf.CodedOutputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class LarkDeviceEnrollmentTest {
    private static final Instant NOW = Instant.parse("2026-11-28T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final JsonMapper JSON = new JsonMapper();
    private static final URI DOMESTIC = URI.create("https://accounts.feishu.cn/oauth/v1/app/registration");
    private static final URI INTERNATIONAL = URI.create("https://accounts.larksuite.com/oauth/v1/app/registration");

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void requiresPrivateProofFromScannerOnSelectedPlatform(boolean international) throws Exception {
        var adapter = international ? new LarkImProviderAdapter(CLOCK) : new FeishuImProviderAdapter(CLOCK);
        Transport transport = mock(Transport.class);
        WebSocket socket = mock(WebSocket.class);
        String brand = international ? "lark" : "feishu";
        String origin = international ? "open.larksuite.com" : "open.feishu.cn";
        String gateway = international ? "msg-frontier.larksuite.com" : "msg-frontier.feishu.cn";
        AtomicInteger domesticCalls = new AtomicInteger();
        when(transport.exchange(eq("POST"), eq(DOMESTIC), any(), any(), eq(Duration.ofSeconds(7))))
                .thenAnswer(call -> {
                    assertThat(call.<Map<String, String>>getArgument(2))
                            .containsEntry("Content-Type", "application/x-www-form-urlencoded");
                    String form = new String(call.<byte[]>getArgument(3), StandardCharsets.UTF_8);
                    if (domesticCalls.incrementAndGet() == 1) {
                        assertThat(form).contains("action=begin", "archetype=PersonalAgent",
                                "request_user_info=open_id+tenant_brand");
                        return response(200, """
                                {"device_code":"fixture-private","verification_uri_complete":
                                 "https://accounts.feishu.cn/page/launcher?user_code=fixture-public","expire_in":120}
                                """);
                    }
                    assertThat(form).contains("action=poll", "device_code=fixture-private");
                    return international ? response(400,
                            "{\"error\":\"authorization_pending\",\"user_info\":{\"tenant_brand\":\"lark\"}}")
                            : grant(brand);
                });
        when(transport.exchange(eq("POST"), eq(INTERNATIONAL), any(), any(), eq(Duration.ofSeconds(7))))
                .thenAnswer(call -> {
                    assertThat(international).isTrue();
                    return grant(brand);
                });
        when(transport.exchange(eq("POST"), eq(URI.create("https://" + origin + "/callback/ws/endpoint")), any(), any()))
                .thenReturn(response(200, """
                        {"code":0,"data":{"URL":"wss://%s/ws/v2?service_id=17&ticket=opaque"}}
                        """.formatted(gateway)));
        var challenge = adapter.start(transport);
        assertThat(challenge.expiresAt()).isEqualTo(NOW.plusSeconds(120));
        assertThat(challenge.qrContent()).startsWith("https://" + origin + "/page/launcher?")
                .contains("user_code=fixture-public", "createOnly=true", "addons=").doesNotContain("fixture-private");
        var pending = adapter.poll(challenge.state(), null, transport);
        assertThat(pending.phase()).isEqualTo(Phase.WAIT_MESSAGE);
        assertThat(pending.settings()).isEmpty();
        assertThat(pending.secrets()).isEmpty();
        assertThat(pending.instruction()).matches("/connect [a-f0-9]{32}");
        assertThat(pending.toString()).doesNotContain("fixture-secret", pending.instruction());

        AtomicReference<WebSocket.Listener> listener = new AtomicReference<>();
        AtomicInteger writes = new AtomicInteger();
        when(transport.socket(eq(URI.create("wss://" + gateway + "/ws/v2?service_id=17&ticket=opaque")), any()))
                .thenAnswer(call -> {
                    listener.set(call.getArgument(1));
                    listener.get().onOpen(socket);
                    return socket;
                });
        when(socket.sendBinary(any(ByteBuffer.class), eq(true))).thenAnswer(call -> {
            switch (writes.incrementAndGet()) {
                case 1 -> listener.get().onBinary(socket, frame("cli_other", "ou_scanner", "p2p", pending.instruction()),
                        true);
                case 2 -> listener.get().onBinary(socket, frame("cli_fixture", "ou_other", "p2p", pending.instruction()),
                        true);
                case 3 -> listener.get().onBinary(socket, frame("cli_fixture", "ou_scanner", "group", pending.instruction()),
                        true);
                case 4 -> listener.get().onBinary(socket, frame("cli_fixture", "ou_scanner", "p2p", "/connect"), true);
                case 5 -> listener.get().onBinary(socket, frame("cli_fixture", "ou_scanner", "p2p", pending.instruction()),
                        true);
                default -> { }
            }
            return CompletableFuture.completedFuture(socket);
        });
        var complete = adapter.poll(pending.state(), null, transport);
        assertThat(complete.phase()).isEqualTo(Phase.COMPLETE);
        assertThat(complete.accountId()).isEqualTo("cli_fixture");
        assertThat(complete.settings()).containsOnlyKeys("tenant_key").containsValue("fixture-tenant");
        assertThat(complete.secrets()).containsOnlyKeys("app_secret").containsValue("fixture-secret");
        assertThat(writes).hasValue(6);
    }

    private static Transport.Response grant(String brand) {
        return response(200, """
                {"client_id":"cli_fixture","client_secret":"fixture-secret",
                 "user_info":{"open_id":"ou_scanner","tenant_brand":"%s"}}
                """.formatted(brand));
    }

    private static Transport.Response response(int status, String body) {
        return new Transport.Response(status, body.getBytes(StandardCharsets.UTF_8));
    }

    private static ByteBuffer frame(String app, String sender, String chatType, String text) throws Exception {
        byte[] event = JSON.writeValueAsBytes(Map.of(
                "header", Map.of("app_id", app, "tenant_key", "fixture-tenant", "event_type", "im.message.receive_v1"),
                "event", Map.of("sender", Map.of("sender_type", "user", "sender_id", Map.of("open_id", sender)),
                        "message", Map.of("chat_type", chatType, "message_type", "text", "message_id", "om_fixture",
                                "chat_id", "oc_fixture", "content", JSON.writeValueAsString(Map.of("text", text))))));
        ByteArrayOutputStream metadata = new ByteArrayOutputStream();
        CodedOutputStream header = CodedOutputStream.newInstance(metadata);
        header.writeString(1, "type");
        header.writeString(2, "event");
        header.flush();
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        CodedOutputStream output = CodedOutputStream.newInstance(raw);
        output.writeUInt64(1, 1);
        output.writeUInt64(2, 2);
        output.writeInt32(3, 17);
        output.writeInt32(4, 1);
        output.writeByteArray(5, metadata.toByteArray());
        output.writeByteArray(8, event);
        output.flush();
        return ByteBuffer.wrap(raw.toByteArray());
    }
}

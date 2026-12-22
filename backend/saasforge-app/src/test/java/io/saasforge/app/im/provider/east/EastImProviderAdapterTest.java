package io.saasforge.app.im.provider.east;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.saasforge.app.im.provider.ImProviderAdapter.Callback;
import io.saasforge.app.im.provider.ImProviderAdapter.AttachmentData;
import io.saasforge.app.im.provider.ImProviderAdapter.Config;
import io.saasforge.app.im.provider.ImProviderAdapter.Inbound;
import io.saasforge.app.im.provider.ImProviderAdapter.InvalidAttachment;
import io.saasforge.app.im.provider.ImProviderAdapter.Mode;
import io.saasforge.app.im.provider.ImProviderAdapter.Receiver;
import io.saasforge.app.im.provider.ImProviderAdapter.Transport;
import io.saasforge.app.im.provider.ImProviderAdapter.Webhook;
import io.saasforge.app.im.provider.ImProviderEnrollment.Phase;
import io.saasforge.im.port.ImDeliveryPort.Outcome;
import java.net.URI;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class EastImProviderAdapterTest {
    private static final Instant NOW = Instant.parse("2026-11-28T12:00:00Z");
    private static final String TIMESTAMP = Long.toString(NOW.getEpochSecond());
    private static final JsonMapper JSON = new JsonMapper();
    private static final String FEISHU_EVENT = """
            {"schema":"2.0","header":{"event_type":"im.message.receive_v1","app_id":"cli_sample","tenant_key":"tenant_sample","token":"verification"},
             "event":{"sender":{"sender_type":"user","sender_id":{"open_id":"ou_sender"}},
             "message":{"message_type":"text","message_id":"om_message","chat_type":"group","chat_id":"oc_group","root_id":"om_thread",
             "mentions":[{"key":"@_user_1","id":{"open_id":"ou_bot"}}],"content":"{\\"text\\":\\"@_user_1 你好\\"}"}}}
            """;
    private static final String WECOM_EVENT = """
            <xml><ToUserName>fixture-corp</ToUserName><FromUserName>member-one</FromUserName><CreateTime>1795867200</CreateTime>
            <MsgType>text</MsgType><Content><![CDATA[你好]]></Content><MsgId>9223372036854775807</MsgId><AgentID>100001</AgentID></xml>
            """;
    private static final String YUN_EVENT = """
            {"type":2,"robotId":"robot-id","robotName":"助理","operatorOpenid":"sender-id","operatorName":"示例",
             "time":%s,"msgId":"message-id","content":"@助理：你好,世界","groupId":"group-id"}
            """.formatted(TIMESTAMP);

    @Test
    void feishuVerifiesOriginalBodyAndBindsApplicationAndTenant() throws Exception {
        var adapter = new FeishuImProviderAdapter();
        Config config = feishuConfig();
        Inbound inbound = only(adapter.webhook(config, feishuWebhook(FEISHU_EVENT)));
        assertThat(inbound.subject()).isEqualTo("ou_sender");
        assertThat(inbound.groupId()).isEqualTo("oc_group");
        assertThat(inbound.messageId()).isEqualTo("om_message");
        assertThat(inbound.text()).isEqualTo("你好");

        Webhook signed = feishuWebhook(FEISHU_EVENT);
        assertThat(adapter.webhook(config, new Webhook("POST", signed.headers(), Map.of(),
                bytes(FEISHU_EVENT.replace("你好", "伪造")), NOW)).status()).isEqualTo(401);
        assertThat(adapter.webhook(config, feishuWebhook(FEISHU_EVENT.replace("tenant_sample", "another_tenant")))
                .status()).isEqualTo(401);
        assertThat(adapter.webhook(config, feishuWebhook(FEISHU_EVENT.replace("ou_bot", "ou_other")))
                .messages()).isEmpty();
    }

    @Test
    void feishuDecryptsUrlVerificationChallenge() throws Exception {
        byte[] key = MessageDigest.getInstance("SHA-256").digest(bytes("encrypt"));
        byte[] iv = bytes("fixture-16-bytes");
        byte[] payload = bytes("""
                {"type":"url_verification","token":"verification","challenge":"fixture-challenge"}
                """);
        byte[] ciphertext = encrypt(key, iv, payload, 16);
        byte[] wrapped = ByteBuffer.allocate(iv.length + ciphertext.length).put(iv).put(ciphertext).array();
        byte[] body = JSON.writeValueAsBytes(Map.of("encrypt", Base64.getEncoder().encodeToString(wrapped)));
        Callback response = new FeishuImProviderAdapter().webhook(feishuConfig(), new Webhook("POST", Map.of(),
                Map.of(), body, NOW));
        assertThat(response.status()).isEqualTo(200);
        assertThat(JSON.readTree(response.body()).path("challenge").stringValue()).isEqualTo("fixture-challenge");
        assertThat(response.messages()).isEmpty();
    }

    @Test
    void larkUsesInternationalTokenAndReplyEndpoints() throws Exception {
        var adapter = new LarkImProviderAdapter();
        Config config = feishuConfig();
        Inbound inbound = only(adapter.webhook(config, feishuWebhook(FEISHU_EVENT)));
        Transport transport = mock(Transport.class);
        when(transport.exchange(eq("POST"), eq(URI.create(
                "https://open.larksuite.com/open-apis/auth/v3/tenant_access_token/internal")), any(), any()))
                .thenAnswer(call -> {
                    JsonNode body = JSON.readTree(call.<byte[]>getArgument(3));
                    assertThat(body.path("app_id").stringValue()).isEqualTo("cli_sample");
                    assertThat(body.path("app_secret").stringValue()).isEqualTo("fixture-secret");
                    return response("""
                            {"code":0,"msg":"ok","tenant_access_token":"fixture-access","expire":7200}
                            """);
                });
        when(transport.send(eq("POST"), eq(URI.create(
                "https://open.larksuite.com/open-apis/im/v1/messages/om_message/reply")), any(), any()))
                .thenAnswer(call -> {
                    assertThat(call.<Map<String, String>>getArgument(2))
                            .containsEntry("Authorization", "Bearer fixture-access");
                    JsonNode body = JSON.readTree(call.<byte[]>getArgument(3));
                    assertThat(body.path("reply_in_thread").booleanValue()).isTrue();
                    assertThat(JSON.readTree(body.path("content").stringValue()).path("text").stringValue())
                            .isEqualTo("回复");
                    return response("""
                            {"code":0,"msg":"ok","data":{"message_id":"om_receipt"}}
                            """);
                });
        var result = adapter.send(config, inbound.address(), "回复", transport);
        assertThat(result.outcome()).isEqualTo(Outcome.ACCEPTED);
        assertThat(result.receipt()).isEqualTo("om_receipt");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void larkPlatformsUseMessageScopedMediaAndPublishAnImageAndTextInOneReply(boolean international) throws Exception {
        LarkPlatformImProviderAdapter adapter = international ? new LarkImProviderAdapter() : new FeishuImProviderAdapter();
        String origin = international ? "https://open.larksuite.com" : "https://open.feishu.cn";
        var event = JSON.readTree(FEISHU_EVENT);
        ((tools.jackson.databind.node.ObjectNode) event.path("event").path("message"))
                .put("message_type", "image").put("content", "{\"image_key\":\"img_inbound\"}");
        Config config = feishuConfig();
        Inbound inbound = only(adapter.webhook(config, feishuWebhook(JSON.writeValueAsString(event))));
        assertThat(inbound.text()).isEmpty();
        assertThat(inbound.attachments()).singleElement().satisfies(attachment -> assertThat(attachment.image()).isTrue());

        Transport transport = mock(Transport.class);
        when(transport.exchange(eq("POST"), eq(URI.create(origin + "/open-apis/auth/v3/tenant_access_token/internal")),
                any(), any())).thenReturn(response("{\"code\":0,\"tenant_access_token\":\"media-access\"}"));
        var image = bytes("isolated-image-fixture");
        when(transport.download(URI.create(origin + "/open-apis/im/v1/messages/om_message/resources/img_inbound?type=image"),
                Map.of("Authorization", "Bearer media-access"), 100)).thenReturn(
                new Transport.Response(200, Map.of("content-type", "image/png"), image));
        assertThat(adapter.download(config, inbound.attachments().getFirst(), 100, transport).bytes()).isEqualTo(image);
        when(transport.upload(eq(URI.create(origin + "/open-apis/im/v1/images")), any(), any())).thenAnswer(call -> {
            assertThat(call.<Map<String, String>>getArgument(1)).containsEntry("Authorization", "Bearer media-access");
            assertThat(new String(call.<byte[]>getArgument(2), StandardCharsets.UTF_8)).contains("name=\"image_type\"",
                    "message", "name=\"image\"; filename=\"image.png\"");
            return response("{\"code\":0,\"data\":{\"image_key\":\"img_outbound\"}}");
        });
        URI reply = URI.create(origin + "/open-apis/im/v1/messages/om_message/reply");
        when(transport.send(eq("POST"), eq(reply), any(), any())).thenAnswer(call -> {
            var body = JSON.readTree(call.<byte[]>getArgument(3));
            assertThat(body.path("msg_type").asString()).isEqualTo("post");
            assertThat(body.path("content").asString()).contains("message caption", "img_outbound");
            return response("{\"code\":0,\"data\":{\"message_id\":\"om_result\"}}");
        });
        assertThat(adapter.sendAttachments(config, inbound.address(), "message caption",
                List.of(new AttachmentData("image.png", "image/png", image)), "delivery-key", transport).receipt())
                .isEqualTo("om_result");
        var order = org.mockito.Mockito.inOrder(transport);
        order.verify(transport).upload(eq(URI.create(origin + "/open-apis/im/v1/images")), any(), any());
        order.verify(transport).send(eq("POST"), eq(reply), any(), any());
    }

    @Test
    void larkStandaloneFileUsesPrivateResourceAndRejectsCombinationBeforeUpload() throws Exception {
        var adapter = new LarkImProviderAdapter();
        var event = JSON.readTree(FEISHU_EVENT);
        ((tools.jackson.databind.node.ObjectNode) event.path("event").path("message")).put("message_type", "file")
                .put("content", "{\"file_key\":\"file_inbound\",\"file_name\":\"folder/report.pdf\"}");
        Config config = feishuConfig();
        var inbound = only(adapter.webhook(config, feishuWebhook(JSON.writeValueAsString(event))));
        var attachment = inbound.attachments().getFirst();
        assertThat(attachment.filename()).isEqualTo("report.pdf");
        assertThat(attachment.image()).isFalse();
        assertThat(adapter.supportsAttachmentSend(Mode.STREAM)).isTrue();
        byte[] pdf = bytes("fixture pdf");
        var files = List.of(new AttachmentData("report.pdf", "application/pdf", pdf));
        Transport untouched = mock(Transport.class);
        assertThat(adapter.sendAttachments(config, inbound.address(), "caption", files, "delivery", untouched).outcome())
                .isEqualTo(Outcome.REJECTED);
        verifyNoInteractions(untouched);

        Transport transport = mock(Transport.class);
        String origin = "https://open.larksuite.com/open-apis";
        when(transport.exchange(eq("POST"), eq(URI.create(origin + "/auth/v3/tenant_access_token/internal")), any(), any()))
                .thenReturn(response("{\"code\":0,\"tenant_access_token\":\"media-access\"}"));
        URI resource = URI.create(origin + "/im/v1/messages/om_message/resources/file_inbound?type=file");
        when(transport.download(resource, Map.of("Authorization", "Bearer media-access"), 100))
                .thenReturn(new Transport.Response(200, Map.of("content-type", "application/pdf"), pdf));
        assertThat(adapter.download(config, attachment, 100, transport).filename()).isEqualTo("report.pdf");
        when(transport.upload(eq(URI.create(origin + "/im/v1/files")), any(), any())).thenAnswer(call -> {
            assertThat(new String(call.<byte[]>getArgument(2), StandardCharsets.UTF_8))
                    .contains("name=\"file_type\"\r\n\r\nstream", "name=\"file_name\"\r\n\r\nreport.pdf",
                            "name=\"file\"; filename=\"report.pdf\"");
            return response("{\"code\":0,\"data\":{\"file_key\":\"file_outbound\"}}");
        });
        when(transport.send(eq("POST"), eq(URI.create(origin + "/im/v1/messages/om_message/reply")), any(), any()))
                .thenAnswer(call -> {
                    var body = JSON.readTree(call.<byte[]>getArgument(3));
                    assertThat(body.path("msg_type").asString()).isEqualTo("file");
                    assertThat(body.path("content").asString()).isEqualTo("{\"file_key\":\"file_outbound\"}");
                    return response("{\"code\":0,\"data\":{\"message_id\":\"om_result\"}}");
                });
        assertThat(adapter.sendAttachments(config, inbound.address(), "", files, "delivery", transport).outcome())
                .isEqualTo(Outcome.ACCEPTED);
    }

    @Test
    void wecomApplicationUsesMediaIdAndRejectsUntrustedFallbackAndUnsupportedCombinations() throws Exception {
        var adapter = new WecomImProviderAdapter();
        Config config = wecomConfig();
        String xml = """
                <xml><MsgType>image</MsgType><AgentID>100001</AgentID><FromUserName>sender</FromUserName>
                <MsgId>105</MsgId><MediaId>image-media</MediaId><PicUrl>https://wework.qpic.cn.evil.invalid/picture</PicUrl></xml>
                """;
        var event = only(adapter.webhook(config, wecomWebhook("POST", xml, config.accountId())));
        assertThat(event.text()).isEmpty();
        assertThat(event.attachments()).hasSize(1);
        assertThat(adapter.webhook(config, wecomWebhook("POST", xml.replace("image-media", ""), config.accountId()))
                .messages()).isEmpty();
        assertThat(adapter.supportsAttachmentSend(Mode.STREAM)).isFalse();

        Transport untouched = mock(Transport.class);
        List<AttachmentData> files = List.of(new AttachmentData("output.pdf", "application/pdf", bytes("fixture pdf")));
        assertThat(adapter.sendAttachments(config, event.address(), "caption", files, "delivery", untouched).outcome())
                .isEqualTo(Outcome.REJECTED);
        verifyNoInteractions(untouched);
        Transport transport = mock(Transport.class);
        when(transport.exchange(eq("GET"), eq(URI.create("https://qyapi.weixin.qq.com/cgi-bin/gettoken"
                + "?corpid=fixture-corp&corpsecret=fixture-secret")), any(), any()))
                .thenReturn(response("{\"errcode\":0,\"access_token\":\"media-access\"}"));
        when(transport.download(URI.create("https://qyapi.weixin.qq.com/cgi-bin/media/get"
                + "?access_token=media-access&media_id=image-media"), Map.of(), 100)).thenReturn(
                new Transport.Response(200, Map.of("content-type", "image/png"), bytes("image")));
        assertThat(adapter.download(config, event.attachments().getFirst(), 100, transport).mime()).isEqualTo("image/png");
        URI upload = URI.create("https://qyapi.weixin.qq.com/cgi-bin/media/upload?access_token=media-access&type=file");
        when(transport.upload(eq(upload), any(), any())).thenAnswer(call -> {
            assertThat(new String(call.<byte[]>getArgument(2), StandardCharsets.UTF_8))
                    .contains("name=\"media\"; filename=\"output.pdf\"; filelength=11");
            return response("{\"errcode\":0,\"media_id\":\"outbound-media\"}");
        });
        URI send = URI.create("https://qyapi.weixin.qq.com/cgi-bin/message/send?access_token=media-access");
        when(transport.send(eq("POST"), eq(send), any(), any())).thenAnswer(call -> {
            var body = JSON.readTree(call.<byte[]>getArgument(3));
            assertThat(body.path("touser").asString()).isEqualTo("sender");
            assertThat(body.path("file").path("media_id").asString()).isEqualTo("outbound-media");
            return response("{\"errcode\":0,\"msgid\":\"sent-receipt\"}");
        });
        assertThat(adapter.sendAttachments(config, event.address(), "", files, "delivery", transport).receipt())
                .isEqualTo("sent-receipt");
        var order = org.mockito.Mockito.inOrder(transport);
        order.verify(transport).upload(eq(upload), any(), any());
        order.verify(transport).send(eq("POST"), eq(send), any(), any());
    }

    @Test
    void wecomApplicationDownloadsTrustedPictureFallbackOverHttpsWithoutRequestingToken() throws Exception {
        var adapter = new WecomImProviderAdapter();
        var config = wecomConfig();
        String xml = """
                <xml><MsgType>image</MsgType><AgentID>100001</AgentID><FromUserName>sender</FromUserName>
                <MsgId>105</MsgId><PicUrl>http://wework.qpic.cn/picture</PicUrl></xml>
                """;
        var attachment = only(adapter.webhook(config, wecomWebhook("POST", xml, config.accountId())))
                .attachments().getFirst();
        Transport transport = mock(Transport.class);
        URI cdn = URI.create("https://wework.qpic.cn/picture");
        when(transport.download(cdn, Map.of(), 100)).thenReturn(new Transport.Response(200,
                Map.of("content-type", "image/png"), bytes("image")));
        assertThat(adapter.download(config, attachment, 100, transport).mime()).isEqualTo("image/png");
        verify(transport).download(cdn, Map.of(), 100);
        org.mockito.Mockito.verifyNoMoreInteractions(transport);
    }

    @Test
    void wecomVerifiesTenantAndAgentBeforeAcceptingSecureXml() throws Exception {
        var adapter = new WecomImProviderAdapter();
        Inbound inbound = only(adapter.webhook(wecomConfig(), wecomWebhook("POST", WECOM_EVENT, "fixture-corp")));
        assertThat(inbound.subject()).isEqualTo("member-one");
        assertThat(inbound.messageId()).isEqualTo("9223372036854775807");
        assertThat(inbound.text()).isEqualTo("你好");
        assertThat(inbound.groupId()).isNull();
        assertThat(adapter.webhook(wecomConfig(), wecomWebhook("POST", WECOM_EVENT, "wrong-corp"))
                .status()).isEqualTo(401);
        assertThat(adapter.webhook(wecomConfig(), wecomWebhook("POST", WECOM_EVENT.replace("100001", "100002"),
                "fixture-corp")).status()).isEqualTo(401);
        assertThat(adapter.webhook(wecomConfig(), wecomWebhook("POST",
                "<!DOCTYPE xml [<!ENTITY sample 'expansion'>]>" + WECOM_EVENT, "fixture-corp")).status())
                .isEqualTo(401);
        assertThat(adapter.webhook(wecomConfig(), wecomWebhook("GET", "fixture-echo", "fixture-corp")).body())
                .isEqualTo("fixture-echo");
    }

    @Test
    void wecomSendsPrivateMessagesThroughAgentAndChecksProviderReceipt() throws Exception {
        var adapter = new WecomImProviderAdapter();
        Inbound inbound = only(adapter.webhook(wecomConfig(), wecomWebhook("POST", WECOM_EVENT, "fixture-corp")));
        Transport transport = mock(Transport.class);
        when(transport.exchange(eq("GET"), any(URI.class), any(), any())).thenAnswer(call -> {
            URI target = call.getArgument(1);
            assertThat(target.getHost()).isEqualTo("qyapi.weixin.qq.com");
            assertThat(target.getPath()).isEqualTo("/cgi-bin/gettoken");
            assertThat(target.getRawQuery().split("&")).containsExactlyInAnyOrder(
                    "corpid=fixture-corp", "corpsecret=fixture-secret");
            return response("""
                    {"errcode":0,"errmsg":"ok","access_token":"fixture-access","expires_in":7200}
                    """);
        });
        when(transport.send(eq("POST"), eq(URI.create(
                "https://qyapi.weixin.qq.com/cgi-bin/message/send?access_token=fixture-access")), any(), any()))
                .thenAnswer(call -> {
                    JsonNode body = JSON.readTree(call.<byte[]>getArgument(3));
                    assertThat(body.path("touser").stringValue()).isEqualTo("member-one");
                    assertThat(body.path("agentid").intValue()).isEqualTo(100001);
                    assertThat(body.path("markdown").path("content").stringValue()).isEqualTo("回复");
                    return response("""
                            {"errcode":0,"errmsg":"ok","msgid":"receipt-id"}
                            """);
                });
        var result = adapter.send(wecomConfig(), inbound.address(), "回复", transport);
        assertThat(result.outcome()).isEqualTo(Outcome.ACCEPTED);
        assertThat(result.receipt()).isEqualTo("receipt-id");
    }

    @Test
    void yunzhijiaBindsSignedEventToConfiguredGroup() throws Exception {
        var adapter = new YunzhijiaImProviderAdapter();
        Webhook valid = yunWebhook(YUN_EVENT, YUN_EVENT);
        Inbound inbound = only(adapter.webhook(yunConfig(), valid));
        assertThat(inbound.subject()).isEqualTo("sender-id");
        assertThat(inbound.groupId()).isEqualTo("group-id");
        assertThat(inbound.text()).isEqualTo("你好,世界");
        assertThat(adapter.webhook(yunConfig(), yunWebhook(YUN_EVENT, YUN_EVENT.replace("group-id", "other-group")))
                .status()).isEqualTo(401);
        assertThat(adapter.webhook(yunConfig(), yunWebhook(YUN_EVENT, YUN_EVENT.replace("你好", "伪造")))
                .status()).isEqualTo(401);
    }

    @Test
    void yunzhijiaSendsReferencedReplyThroughConfiguredHttpsEndpoint() throws Exception {
        var adapter = new YunzhijiaImProviderAdapter();
        Config config = yunConfig();
        Inbound inbound = only(adapter.webhook(config, yunWebhook(YUN_EVENT, YUN_EVENT)));
        Transport transport = mock(Transport.class);
        when(transport.send(eq("POST"), eq(URI.create(config.secret("send_url"))), any(), any()))
                .thenAnswer(call -> {
                    JsonNode body = JSON.readTree(call.<byte[]>getArgument(3));
                    assertThat(body.path("content").stringValue()).isEqualTo("回复");
                    assertThat(body.path("param").path("replyMsgId").stringValue()).isEqualTo("message-id");
                    assertThat(body.path("param").path("isReference").booleanValue()).isTrue();
                    return response("""
                            {"success":true}
                            """);
                });
        assertThat(adapter.send(config, inbound.address(), "回复", transport).outcome()).isEqualTo(Outcome.ACCEPTED);
        Config unsafe = new Config(config.accountId(), Mode.WEBHOOK, config.settings(),
                Map.of("send_url", "https://yunzhijia.com.attacker.invalid/callback"));
        assertThat(adapter.send(unsafe, inbound.address(), "回复", transport).outcome()).isEqualTo(Outcome.REJECTED);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void feishuStreamReassemblesFragmentsAndAcknowledgesInboxOutcome(boolean commit) throws Exception {
        var adapter = new FeishuImProviderAdapter();
        Config config = new Config(feishuConfig().accountId(), Mode.STREAM, feishuConfig().settings(),
                feishuConfig().secrets());
        Transport transport = mock(Transport.class);
        WebSocket socket = mock(WebSocket.class);
        URI target = URI.create("wss://msg-frontier.feishu.cn/ws/v2?service_id=17&ticket=opaque");
        AtomicReference<WebSocket.Listener> listener = new AtomicReference<>();
        AtomicBoolean received = new AtomicBoolean();
        AtomicReference<byte[]> acknowledged = new AtomicReference<>();
        when(transport.exchange(eq("POST"), eq(URI.create("https://open.feishu.cn/callback/ws/endpoint")),
                any(), any())).thenAnswer(call -> {
                    JsonNode body = JSON.readTree(call.<byte[]>getArgument(3));
                    assertThat(body.path("AppID").stringValue()).isEqualTo("cli_sample");
                    assertThat(body.path("AppSecret").stringValue()).isEqualTo("fixture-secret");
                    return response("""
                            {"code":0,"data":{"URL":"%s","ClientConfig":{"PingInterval":120}}}
                            """.formatted(target));
                });
        when(transport.socket(eq(target), any())).thenAnswer(call -> {
            listener.set(call.getArgument(1));
            listener.get().onOpen(socket);
            return socket;
        });
        when(socket.sendBinary(any(ByteBuffer.class), eq(true))).thenAnswer(call -> {
            ByteBuffer raw = call.getArgument(0);
            byte[] frame = new byte[raw.remaining()];
            raw.get(frame);
            if (received.get()) {
                acknowledged.set(frame);
                listener.get().onClose(socket, 1000, "fixture done");
            } else {
                assertThat(HexFormat.of().formatHex(frame)).isEqualTo(
                        "08001000181120002a0c0a0474797065120470696e6732003a004a00");
                byte[] payload = bytes(FEISHU_EVENT);
                int middle = payload.length / 2;
                listener.get().onBinary(socket, feishuFrame(Arrays.copyOf(payload, middle), '0'), true);
                listener.get().onBinary(socket, feishuFrame(Arrays.copyOfRange(payload, middle, payload.length), '1'),
                        true);
            }
            return CompletableFuture.completedFuture(socket);
        });
        Runnable invocation = () -> {
            try {
                adapter.listen(config, transport, receiver(received, "你好", commit));
            } catch (InterruptedException interrupted) {
                throw new AssertionError(interrupted);
            }
        };
        if (commit) {
            invocation.run();
        } else {
            org.assertj.core.api.Assertions.assertThatThrownBy(invocation::run).isInstanceOf(IllegalStateException.class);
        }
        assertThat(acknowledged.get()).startsWith(new byte[] {8, 1, 16, 2, 24, 17, 32, 1});
        assertThat(new String(acknowledged.get(), StandardCharsets.ISO_8859_1))
                .contains("\"code\":" + (commit ? 200 : 500), "biz_rt");
    }

    @Test
    void yunzhijiaStreamAcknowledgesSequenceOnlyAfterInboxAccepts() throws Exception {
        var adapter = new YunzhijiaImProviderAdapter();
        Config config = new Config(yunConfig().accountId(), Mode.STREAM, yunConfig().settings(), yunConfig().secrets());
        Transport transport = mock(Transport.class);
        WebSocket socket = mock(WebSocket.class);
        URI target = URI.create("wss://www.yunzhijia.com/xuntong/websocket?yzjtoken=fixture");
        AtomicReference<WebSocket.Listener> listener = new AtomicReference<>();
        AtomicBoolean received = new AtomicBoolean();
        AtomicReference<JsonNode> acknowledged = new AtomicReference<>();
        when(transport.socket(eq(target), any())).thenAnswer(call -> {
            listener.set(call.getArgument(1));
            listener.get().onOpen(socket);
            listener.get().onText(socket,
                    "{\"type\":\"robotMessage\",\"needAck\":true,\"seq\":12,\"msg\":" + YUN_EVENT + "}", true);
            return socket;
        });
        when(socket.sendText(any(), eq(true))).thenAnswer(call -> {
            assertThat(received).isTrue();
            acknowledged.set(JSON.readTree(call.<String>getArgument(0)));
            listener.get().onClose(socket, 1000, "fixture done");
            return CompletableFuture.completedFuture(socket);
        });
        adapter.listen(config, transport, receiver(received, "你好,世界", true));

        assertThat(acknowledged.get().path("cmd").stringValue()).isEqualTo("ack");
        assertThat(acknowledged.get().path("seq").longValue()).isEqualTo(12);
    }

    @Test
    void yunzhijiaStreamDownloadsAuthenticatedImagesAndDropsBearerOnExactCdnRedirect() throws Exception {
        var adapter = new YunzhijiaImProviderAdapter();
        var config = new Config("robot-id", Mode.STREAM, Map.of("chat_id", "group-id", "media_app_id", "media-app"),
                Map.of("media_app_secret", "media-secret", "send_url", yunConfig().secret("send_url")));
        var event = (tools.jackson.databind.node.ObjectNode) JSON.readTree(YUN_EVENT);
        event.put("content", "@助理 [图片]").put("msgParam", "{\"desc\":[{\"type\":\"image\",\"data\":\"image-id\"}]}");
        String raw = JSON.writeValueAsString(event);
        assertThat(adapter.webhook(yunConfig(), yunWebhook(raw, raw)).status()).isEqualTo(401);

        Transport transport = mock(Transport.class);
        var socket = mock(WebSocket.class);
        var delivered = new AtomicReference<Inbound>();
        var listener = new AtomicReference<WebSocket.Listener>();
        when(transport.socket(eq(URI.create("wss://www.yunzhijia.com/xuntong/websocket?yzjtoken=fixture")), any()))
                .thenAnswer(call -> {
                    listener.set(call.getArgument(1));
                    listener.get().onOpen(socket);
                    listener.get().onText(socket,
                            "{\"type\":\"robotMessage\",\"needAck\":true,\"seq\":12,\"msg\":" + raw + "}", true);
                    return socket;
                });
        when(socket.sendText(any(), eq(true))).thenAnswer(call -> {
            listener.get().onClose(socket, 1000, "fixture done");
            return CompletableFuture.completedFuture(socket);
        });
        adapter.listen(config, transport, new Receiver() {
            @Override public boolean accept(Inbound inbound) { delivered.set(inbound); return true; }
            @Override public boolean isActive() { return true; }
        });
        assertThat(delivered.get()).isNotNull();
        assertThat(delivered.get().text()).isEmpty();
        var attachment = delivered.get().attachments().getFirst();
        when(transport.exchange(eq("POST"), eq(URI.create("https://yunzhijia.com/api/oauth2_v12/auth/getAppAccessToken")),
                any(), any())).thenAnswer(call -> {
                    var body = JSON.readTree(call.<byte[]>getArgument(3));
                    assertThat(body.path("appId").asString()).isEqualTo("media-app");
                    assertThat(body.path("secret").asString()).isEqualTo("media-secret");
                    return response("{\"success\":true,\"errorCode\":0,\"data\":{\"accessToken\":\"media-access\"}}");
                });
        URI api = URI.create("https://yunzhijia.com/gateway/docrest/doc/file/downloadfileOpen?fileId=image-id");
        URI cdn = URI.create("https://cdn.yunzhijia.com/download?ticket=opaque");
        when(transport.download(api, Map.of("Authorization", "Bearer media-access"), 100))
                .thenReturn(new Transport.Response(302, Map.of("location", cdn.toString()), new byte[0]))
                .thenReturn(new Transport.Response(302, Map.of("location", "https://cdn.yunzhijia.com.evil.invalid/download"),
                        new byte[0]));
        when(transport.download(cdn, Map.of(), 100)).thenReturn(new Transport.Response(200,
                Map.of("content-type", "image/png"), bytes("image")));
        assertThat(adapter.download(config, attachment, 100, transport).bytes()).isEqualTo(bytes("image"));
        assertThatThrownBy(() -> adapter.download(config, attachment, 100, transport)).isInstanceOf(InvalidAttachment.class);
        assertThatThrownBy(() -> adapter.download(yunConfig(), attachment, 100, transport)).isInstanceOf(InvalidAttachment.class);
    }

    @Test
    void wecomStreamAuthenticatesBeforeReplyingAndCorrelatesSendReceipt() throws Exception {
        var adapter = new WecomImProviderAdapter();
        Config config = new Config("fixture-bot", Mode.STREAM, Map.of(),
                Map.of("app_secret", "fixture-secret"));
        Transport transport = mock(Transport.class);
        WebSocket socket = mock(WebSocket.class);
        URI target = URI.create("wss://openws.work.weixin.qq.com");
        AtomicReference<WebSocket.Listener> listener = new AtomicReference<>();
        AtomicReference<Inbound> received = new AtomicReference<>();
        CompletableFuture<Inbound> acknowledged = new CompletableFuture<>();
        CompletableFuture<Void> disconnected = new CompletableFuture<>();
        when(transport.socket(eq(target), any())).thenAnswer(call -> {
            listener.set(call.getArgument(1));
            listener.get().onOpen(socket);
            return socket;
        });
        when(socket.sendText(any(), eq(true))).thenAnswer(call -> {
            JsonNode command = JSON.readTree(call.<String>getArgument(0));
            String request = command.path("headers").path("req_id").stringValue();
            switch (command.path("cmd").stringValue()) {
                case "aibot_subscribe" -> {
                    assertThat(command.path("body").path("bot_id").stringValue()).isEqualTo("fixture-bot");
                    assertThat(command.path("body").path("secret").stringValue()).isEqualTo("fixture-secret");
                    listener.get().onText(socket, wecomReceipt(request, 0), true);
                    listener.get().onText(socket, """
                            {"cmd":"aibot_msg_callback","headers":{"req_id":"original"},
                             "body":{"msgid":"m1","aibotid":"fixture-bot","chattype":"single","from":{"userid":"u1"},
                             "msgtype":"text","text":{"content":"hello"}}}
                            """, true);
                }
                case "aibot_respond_msg" -> {
                    assertThat(request).isEqualTo("original");
                    assertThat(received.get()).isNotNull();
                    assertThat(command.path("body").path("stream").path("finish").booleanValue()).isTrue();
                    acknowledged.complete(received.get());
                }
                case "aibot_send_msg" -> {
                    assertThat(command.path("body").path("chatid").stringValue()).isEqualTo("u1");
                    assertThat(command.path("body").path("markdown").path("content").stringValue()).isEqualTo("reply");
                    listener.get().onText(socket, wecomReceipt("wrong-request", 7), true);
                    listener.get().onText(socket, wecomReceipt(request, 0), true);
                }
                default -> throw new AssertionError("Unexpected WebSocket command");
            }
            return CompletableFuture.completedFuture(socket);
        });
        Thread reader = Thread.ofVirtual().start(() -> {
            try {
                adapter.listen(config, transport, new Receiver() {
                    @Override
                    public boolean accept(Inbound inbound) {
                        assertThat(inbound.subject()).isEqualTo("u1");
                        assertThat(inbound.text()).isEqualTo("hello");
                        received.set(inbound);
                        return true;
                    }

                    @Override
                    public boolean isActive() {
                        return true;
                    }
                });
                disconnected.complete(null);
            } catch (Throwable failure) {
                disconnected.completeExceptionally(failure);
                acknowledged.completeExceptionally(failure);
            }
        });
        try {
            Inbound inbound = acknowledged.get(5, TimeUnit.SECONDS);
            assertThat(adapter.send(config, inbound.address(), "reply", transport).outcome()).isEqualTo(Outcome.ACCEPTED);
            listener.get().onClose(socket, 1000, "fixture done");
            disconnected.get(5, TimeUnit.SECONDS);
            assertThat(adapter.send(config, inbound.address(), "reply", transport).outcome()).isEqualTo(Outcome.RETRYABLE);
        } finally {
            reader.interrupt();
        }
    }

    private static String wecomReceipt(String request, int code) {
        return "{\"headers\":{\"req_id\":\"" + request + "\"},\"errcode\":" + code + "}";
    }

    @Test
    void wecomEnrollmentWaitsForSocketAuthenticationAfterQrGrant() throws Exception {
        var adapter = new WecomImProviderAdapter(Clock.fixed(NOW, ZoneOffset.UTC));
        Transport transport = mock(Transport.class);
        WebSocket socket = mock(WebSocket.class);
        URI query = URI.create("https://work.weixin.qq.com/ai/qc/query_result?scode=fixture-private");
        when(transport.exchange(eq("GET"), eq(URI.create(
                "https://work.weixin.qq.com/ai/qc/generate?source=wecom-cli&plat=3")), any(), any(),
                eq(Duration.ofSeconds(8)))).thenReturn(response("""
                        {"data":{"scode":"fixture-private","auth_url":"https://work.weixin.qq.com/ai/qc/c?code=public"}}
                        """));
        when(transport.exchange(eq("GET"), eq(query), any(), any(), eq(Duration.ofSeconds(10))))
                .thenReturn(response("""
                        {"data":{"status":"success","bot_info":{"botid":"fixture-bot","secret":"fixture-secret"}}}
                        """));
        AtomicReference<WebSocket.Listener> listener = new AtomicReference<>();
        AtomicInteger subscriptions = new AtomicInteger();
        when(transport.socket(eq(URI.create("wss://openws.work.weixin.qq.com")), any())).thenAnswer(call -> {
            listener.set(call.getArgument(1));
            listener.get().onOpen(socket);
            return socket;
        });
        when(socket.sendText(any(), eq(true))).thenAnswer(call -> {
            JsonNode command = JSON.readTree(call.<String>getArgument(0));
            assertThat(command.path("cmd").stringValue()).isEqualTo("aibot_subscribe");
            assertThat(command.path("body").path("bot_id").stringValue()).isEqualTo("fixture-bot");
            assertThat(command.path("body").path("secret").stringValue()).isEqualTo("fixture-secret");
            int code = subscriptions.incrementAndGet() == 1 ? 600 : 0;
            listener.get().onText(socket, wecomReceipt(command.path("headers").path("req_id").stringValue(), code),
                    true);
            return CompletableFuture.completedFuture(socket);
        });
        var challenge = adapter.start(transport);
        assertThat(challenge.qrContent()).isEqualTo("https://work.weixin.qq.com/ai/qc/c?code=public")
                .doesNotContain("fixture-private");
        assertThat(challenge.expiresAt()).isEqualTo(NOW.plusSeconds(300));
        var unverified = adapter.poll(challenge.state(), null, transport);
        assertThat(unverified.phase()).isEqualTo(Phase.WAIT_SCAN);
        assertThat(unverified.accountId()).isNull();
        assertThat(unverified.secrets()).isEmpty();
        var verified = adapter.poll(unverified.state(), null, transport);
        assertThat(verified.phase()).isEqualTo(Phase.COMPLETE);
        assertThat(verified.accountId()).isEqualTo("fixture-bot");
        assertThat(verified.secrets()).containsOnlyKeys("app_secret").containsValue("fixture-secret");
        verify(transport).exchange(eq("GET"), eq(query), any(), any(), eq(Duration.ofSeconds(10)));
        verify(socket, times(2)).abort();
    }

    private static Receiver receiver(AtomicBoolean received, String text, boolean commit) {
        return new Receiver() {
            @Override
            public boolean accept(Inbound inbound) {
                assertThat(inbound.text()).isEqualTo(text);
                assertThat(received.compareAndSet(false, true)).isTrue();
                return commit;
            }

            @Override
            public boolean isActive() {
                return true;
            }
        };
    }

    private static ByteBuffer feishuFrame(byte[] payload, char sequence) {
        byte[] prefix = HexFormat.of().parseHex(
                "08011002181120012a0d0a047479706512056576656e742a130a0a6d6573736167655f696412056576742d312a080a0373756d1201322a080a037365711201");
        return ByteBuffer.allocate(prefix.length + payload.length + 4).put(prefix).put((byte) sequence)
                .put((byte) 0x42).put((byte) ((payload.length & 0x7f) | 0x80)).put((byte) (payload.length >> 7))
                .put(payload).flip();
    }

    private static Config feishuConfig() {
        return new Config("cli_sample", Mode.WEBHOOK,
                Map.of("tenant_key", "tenant_sample", "bot_user_id", "ou_bot"),
                Map.of("app_secret", "fixture-secret", "verification_token", "verification", "encrypt_key", "encrypt"));
    }

    private static Config wecomConfig() {
        return new Config("fixture-corp", Mode.WEBHOOK, Map.of("agent_id", "100001"),
                Map.of("app_secret", "fixture-secret", "token", "fixture-token", "encrypt_key",
                        Base64.getEncoder().withoutPadding().encodeToString(new byte[32])));
    }

    private static Config yunConfig() {
        return new Config("robot-id", Mode.WEBHOOK, Map.of("chat_id", "group-id"),
                Map.of("app_secret", "fixture-secret",
                        "send_url", "https://www.yunzhijia.com/gateway/robot/webhook/send?yzjtoken=fixture"));
    }

    private static Webhook feishuWebhook(String body) throws Exception {
        String signature = hexDigest("SHA-256", TIMESTAMP + "fixture-nonce" + "encrypt" + body);
        return new Webhook("POST", Map.of("X-Lark-Request-Timestamp", TIMESTAMP, "X-Lark-Request-Nonce",
                "fixture-nonce", "X-Lark-Signature", signature), Map.of(), bytes(body), NOW);
    }

    private static Webhook wecomWebhook(String method, String payload, String corp) throws Exception {
        byte[] clear = ByteBuffer.allocate(20 + bytes(payload).length + bytes(corp).length).put(new byte[16])
                .putInt(bytes(payload).length).put(bytes(payload)).put(bytes(corp)).array();
        String encrypted = Base64.getEncoder().encodeToString(encrypt(new byte[32], new byte[16], clear, 32));
        String signed = String.join("", List.of("fixture-token", TIMESTAMP, "fixture-nonce", encrypted).stream()
                .sorted().toList());
        return new Webhook(method, Map.of(), Map.of("timestamp", TIMESTAMP, "nonce", "fixture-nonce",
                "msg_signature", hexDigest("SHA-1", signed), "echostr", encrypted),
                bytes("<xml><Encrypt><![CDATA[" + encrypted + "]]></Encrypt></xml>"), NOW);
    }

    private static Webhook yunWebhook(String source, String body) throws Exception {
        JsonNode event = JSON.readTree(source);
        String joined = String.join(",", event.path("robotId").stringValue(), event.path("robotName").stringValue(),
                event.path("operatorOpenid").stringValue(), event.path("operatorName").stringValue(),
                Long.toString(event.path("time").longValue()), event.path("msgId").stringValue(),
                event.path("content").stringValue());
        Mac mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec(bytes("fixture-secret"), "HmacSHA1"));
        return new Webhook("POST", Map.of("Sign", Base64.getEncoder().encodeToString(mac.doFinal(bytes(joined)))),
                Map.of(), bytes(body), NOW);
    }

    private static byte[] encrypt(byte[] key, byte[] iv, byte[] clear, int block) throws Exception {
        int pad = block - clear.length % block;
        byte[] payload = Arrays.copyOf(clear, clear.length + pad);
        Arrays.fill(payload, clear.length, payload.length, (byte) pad);
        Cipher cipher = Cipher.getInstance("AES/CBC/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        return cipher.doFinal(payload);
    }

    private static String hexDigest(String algorithm, String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance(algorithm).digest(bytes(value)));
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static Inbound only(Callback callback) {
        assertThat(callback.status()).isEqualTo(200);
        assertThat(callback.messages()).hasSize(1);
        return callback.messages().getFirst();
    }

    private static Transport.Response response(String json) {
        return new Transport.Response(200, bytes(json));
    }
}

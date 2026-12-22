package io.saasforge.app.im.provider.east;

import io.saasforge.app.im.provider.ImProviderAdapter;
import io.saasforge.app.im.provider.ImProviderAttachments;
import java.io.IOException;
import java.net.URI;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import static io.saasforge.app.im.provider.east.EastImProtocol.INVALID_TARGET;
import static io.saasforge.app.im.provider.east.EastImProtocol.JSON;
import static io.saasforge.app.im.provider.east.EastImProtocol.JSON_HEADERS;
import static io.saasforge.app.im.provider.east.EastImProtocol.NO_RECEIPT;
import static io.saasforge.app.im.provider.east.EastImProtocol.REJECTED;
import static io.saasforge.app.im.provider.east.EastImProtocol.value;

public final class YunzhijiaImProviderAdapter implements ImProviderAdapter {
    private static final String CHAT_ID = "chat_id";
    private static final String APP_SECRET = "app_secret";
    private static final String SEND_URL = "send_url";
    public static final String SEND_ORIGIN = "send_origin";
    private static final String MEDIA_APP_ID = "media_app_id";
    private static final String MEDIA_APP_SECRET = "media_app_secret";
    private static final String MEDIA_ORIGIN = "https://yunzhijia.com";
    private static final Set<String> MEDIA_REDIRECT_HOSTS = Set.of("yunzhijia.com", "www.yunzhijia.com", "cdn.yunzhijia.com");
    private static final Duration SOCKET_POLL = Duration.ofSeconds(1);
    private static final long PING_NANOS = Duration.ofSeconds(15).toNanos();
    private static final long IDLE_NANOS = Duration.ofSeconds(45).toNanos();
    private final Clock clock;

    public YunzhijiaImProviderAdapter() {
        this(Clock.systemUTC());
    }

    public YunzhijiaImProviderAdapter(Clock clock) {
        this.clock = clock;
    }

    @Override
    public String id() {
        return "yunzhijia";
    }

    @Override
    public List<Mode> modes() {
        return List.of(Mode.WEBHOOK, Mode.STREAM);
    }

    @Override
    public List<Field> fields(Mode mode) {
        var chat = new Field(CHAT_ID, "群聊 ID", false, true);
        var origin = new Field(SEND_ORIGIN, "机器人发送 HTTPS 源站", false, true);
        var url = new Field(SEND_URL, "机器人发送地址", true, true);
        return mode == Mode.WEBHOOK ? List.of(chat, origin, new Field(APP_SECRET, "签名 Secret", true, true), url)
                : List.of(chat, origin, url, new Field(MEDIA_APP_ID, "图片下载应用 ID", false, false),
                        new Field(MEDIA_APP_SECRET, "图片下载应用 Secret", true, false));
    }

    @Override
    public Callback webhook(Config config, Webhook request) {
        if (!"POST".equals(request.method()) || config.secret(APP_SECRET).isBlank()) {
            return Callback.deny();
        }
        try {
            JsonNode event = JSON.readTree(request.body());
            String robot = value(event, "robotId");
            String group = value(event, "groupId");
            String sender = value(event, "operatorOpenid");
            String messageId = value(event, "msgId");
            JsonNode time = event.path("time");
            if (!robot.equals(config.accountId()) || !group.equals(config.setting(CHAT_ID))
                    || !EastImProtocol.id(robot) || !EastImProtocol.id(group) || !EastImProtocol.id(sender)
                    || !EastImProtocol.id(messageId) || !time.isIntegralNumber() || !time.canConvertToLong()
                    || !EastImProtocol.fresh(Long.toString(time.longValue()), request.receivedAt())) {
                return Callback.deny();
            }
            String robotName = value(event, "robotName");
            String original = value(event, "content");
            List<String> fields = List.of(robot, robotName, sender, value(event, "operatorName"),
                    Long.toString(time.longValue()), messageId);
            if (fields.stream().anyMatch(field -> field.contains(","))) {
                return Callback.deny();
            }
            String signed = String.join(",", fields) + "," + original;
            if (!MessageDigest.isEqual(EastImProtocol.hmacSha1(config.secret(APP_SECRET), signed),
                    Base64.getDecoder().decode(request.header("Sign")))) {
                return Callback.deny();
            }
            String content = mention(original, robotName).text();
            if (hasUnsignedAttachment(event)) {
                return Callback.deny();
            }
            Inbound incoming = message(sender, group, messageId, group, content);
            return new Callback(200, "application/json", "{\"success\":true}",
                    incoming == null ? List.of() : List.of(incoming));
        } catch (GeneralSecurityException | IllegalArgumentException | JacksonException invalid) {
            return Callback.deny();
        }
    }

    private static boolean hasUnsignedAttachment(JsonNode event) {
        String parameters = value(event, "msgParam");
        if (parameters.isEmpty()) {
            return false;
        }
        for (JsonNode item : JSON.readTree(parameters).path("desc")) {
            String type = value(item, "type");
            if ("image".equals(type) || "file".equals(type)) {
                return true;
            }
        }
        return false;
    }

    private static Inbound message(String sender, String group, String messageId, String conversation,
            String content) {
        if (content.contains("[图片]") || content.contains("[文件]")) {
            return null;
        }
        ObjectNode address = JSON.createObjectNode().put("group_id", group).put("message_id", messageId);
        return EastImProtocol.text(sender, conversation, messageId, group, content, address);
    }

    private static Mention mention(String content, String botName) {
        String text = content.strip();
        String mention = "@" + botName;
        if (botName.isEmpty() || !text.startsWith(mention)) {
            return new Mention(text, false);
        }
        int index = mention.length();
        while (index < text.length()) {
            int point = text.codePointAt(index);
            if (!Character.isWhitespace(point) && !Character.isSpaceChar(point) && ":：,，".indexOf(point) == -1) {
                return index == mention.length() ? new Mention(text, false)
                        : new Mention(text.substring(index), true);
            }
            index += Character.charCount(point);
        }
        return new Mention("", true);
    }

    @Override
    public void listen(Config config, Transport transport, Receiver receiver) throws InterruptedException {
        try {
            URI send = destination(config.secret(SEND_URL));
            if (send == null || !EastImProtocol.id(config.accountId())
                    || !EastImProtocol.id(config.setting(CHAT_ID))) {
                throw new IOException("IM_YUNZHIJIA_STREAM_BAD_CONFIG");
            }
            String token = EastImProtocol.queryValue(send, "yzjtoken");
            if (!EastImProtocol.token(token)) {
                throw new IOException("IM_YUNZHIJIA_STREAM_BAD_TOKEN");
            }
            URI target = URI.create("wss://" + send.getRawAuthority() + "/xuntong/websocket?yzjtoken="
                    + EastImProtocol.query(token));
            var inbox = new EastSocketInbox(1024 * 1024, false);
            WebSocket socket = transport.socket(target, inbox);
            try {
                runSocket(config, receiver, inbox, socket);
            } finally {
                socket.abort();
            }
        } catch (IOException | IllegalArgumentException | JacksonException unavailable) {
            throw new IllegalStateException("IM_PROVIDER_STREAM_UNAVAILABLE");
        }
    }

    private static void runSocket(Config config, Receiver receiver, EastSocketInbox inbox, WebSocket socket)
            throws IOException, InterruptedException {
        long lastPing = System.nanoTime();
        int invalid = 0;
        while (receiver.isActive() && !inbox.isClosed()) {
            byte[] raw = inbox.poll(socket, SOCKET_POLL);
            long now = System.nanoTime();
            if (now - inbox.activity() > IDLE_NANOS) {
                throw new IOException("IM_YUNZHIJIA_STREAM_TIMED_OUT");
            }
            if (now - lastPing >= PING_NANOS) {
                EastSocketInbox.sent(socket.sendPing(ByteBuffer.allocate(0)));
                lastPing = now;
            }
            if (raw != null) {
                StreamFrame frame = streamFrame(raw);
                if (frame == null) {
                    if (++invalid >= 3) {
                        throw new IOException("IM_YUNZHIJIA_STREAM_INVALID_FRAME");
                    }
                    continue;
                }
                invalid = 0;
                acknowledge(config, receiver, socket, frame);
            }
        }
    }

    private static void acknowledge(Config config, Receiver receiver, WebSocket socket, StreamFrame frame)
            throws IOException, InterruptedException {
        if (frame.message() != null) {
            Inbound incoming = streamMessage(config, frame.message());
            if (incoming != null && !receiver.accept(incoming)) {
                throw new IOException("IM_YUNZHIJIA_STREAM_INBOX_REJECTED");
            }
        }
        if (!receiver.isActive()) {
            return;
        }
        if (frame.sequence() != null) {
            String ack = JSON.writeValueAsString(Map.of("cmd", "ack", "seq", frame.sequence()));
            EastSocketInbox.sent(socket.sendText(ack, true));
        } else if (frame.pong()) {
            EastSocketInbox.sent(socket.sendText("pong", true));
        }
    }

    private static @Nullable StreamFrame streamFrame(byte[] raw) {
        String literal = new String(raw, StandardCharsets.UTF_8).strip().toLowerCase(Locale.ROOT);
        if ("ping".equals(literal) || "\"ping\"".equals(literal)) {
            return new StreamFrame(null, null, true);
        }
        if ("pong".equals(literal) || "\"pong\"".equals(literal)) {
            return new StreamFrame(null, null, false);
        }
        try {
            JsonNode envelope = JSON.readTree(raw);
            String kind = value(envelope, "type").strip();
            String command = value(envelope, "cmd").strip();
            JsonNode seq = envelope.path("seq");
            Long sequence = envelope.path("needAck").asBoolean(false) && seq.isIntegralNumber()
                    && seq.canConvertToLong() ? seq.longValue() : null;
            JsonNode message = null;
            if ("robotMessage".equalsIgnoreCase(kind)) {
                message = envelope.path("msg");
            } else if (envelope.path("type").isIntegralNumber() && envelope.path("type").intValue() > 0) {
                message = envelope;
            }
            if (message != null) {
                return value(message, "robotId").isEmpty() || value(message, "msgId").isEmpty()
                        || !message.path("type").isIntegralNumber() || message.path("type").intValue() == 0
                        ? null : new StreamFrame(message, sequence, false);
            }
            if ("directpush".equalsIgnoreCase(command) || "msgchg".equalsIgnoreCase(kind)) {
                return new StreamFrame(null, sequence, false);
            }
            String control = command.isEmpty() ? kind : command;
            if (control.isEmpty()) {
                control = value(envelope, "event").strip();
            }
            return control.isEmpty() ? null : new StreamFrame(null, null, "ping".equalsIgnoreCase(control));
        } catch (JacksonException invalid) {
            return null;
        }
    }

    private static @Nullable Inbound streamMessage(Config config, JsonNode message) {
        String chat = config.setting(CHAT_ID);
        String claimedGroup = value(message, "groupId");
        String robot = config.accountId();
        if (message.path("type").asInt(0) != 2 || message.path("time").asLong(0) <= 0
                || !robot.equals(value(message, "robotId")) || !claimedGroup.isEmpty() && !chat.equals(claimedGroup)) {
            return null;
        }
        String messageId = value(message, "msgId");
        String parameters = value(message, "msgParam");
        JsonNode param = parameters.isEmpty() ? JSON.createObjectNode() : JSON.readTree(parameters);
        Mention mention = mention(value(message, "content"), value(message, "robotName"));
        boolean mentioned = mention.present();
        List<Attachment> attachments = new ArrayList<>();
        for (JsonNode recipient : param.path("notifyTo")) {
            mentioned |= robot.equals(EastImProtocol.string(recipient));
        }
        for (JsonNode descriptor : param.path("desc")) {
            String type = value(descriptor, "type");
            String data = value(descriptor, "data");
            if ("file".equals(type)) {
                return null;
            }
            if ("image".equals(type)) {
                if (!hasMediaApplication(config) || !EastImProtocol.id(data)
                        || attachments.size() >= ImProviderAttachments.MAX_FILES) {
                    return null;
                }
                attachments.add(new Attachment(JSON.createObjectNode().put("file_id", data), "image", "", 0, true));
            }
            mentioned |= "at".equals(type) && robot.equals(data);
        }
        String root = value(param, "replyRootMsgId");
        if (!mentioned || !root.isEmpty() && !EastImProtocol.id(root)) {
            return null;
        }
        String content = mention.text();
        if (content.contains("[文件]") || attachments.isEmpty() && content.contains("[图片]")) {
            return null;
        }
        String conversation = chat + "/" + (root.isEmpty() ? messageId : root);
        ObjectNode address = JSON.createObjectNode().put("group_id", chat).put("message_id", messageId);
        return EastImProtocol.incoming(value(message, "operatorOpenid"), conversation, messageId, chat,
                content.replace("[图片]", ""), address, attachments);
    }

    @Override
    public AttachmentData download(Config config, Attachment attachment, int maxBytes, Transport transport)
            throws IOException, InterruptedException {
        String fileId = value(attachment.reference(), "file_id");
        if (!hasMediaApplication(config) || !attachment.image() || !EastImProtocol.id(fileId)) {
            throw new InvalidAttachment();
        }
        String accessToken = mediaToken(config, transport);
        URI endpoint = URI.create(MEDIA_ORIGIN + "/gateway/docrest/doc/file/downloadfileOpen?fileId="
                + EastImProtocol.query(fileId));
        return EastImProtocol.downloadMedia(endpoint, Map.of("Authorization", "Bearer " + accessToken),
                MEDIA_REDIRECT_HOSTS, attachment, maxBytes, transport);
    }

    private static boolean hasMediaApplication(Config config) {
        return config.mode() == Mode.STREAM && EastImProtocol.pathId(config.setting(MEDIA_APP_ID))
                && !config.secret(MEDIA_APP_SECRET).isBlank();
    }

    private String mediaToken(Config config, Transport transport) throws IOException, InterruptedException {
        var request = Map.of("appId", config.setting(MEDIA_APP_ID), "secret", config.secret(MEDIA_APP_SECRET),
                "timestamp", clock.millis());
        var response = transport.exchange("POST", URI.create(MEDIA_ORIGIN + "/api/oauth2_v12/auth/getAppAccessToken"),
                JSON_HEADERS, JSON.writeValueAsBytes(request));
        if (response.status() == 429 || response.status() >= 500) { throw new IOException("IM_PROVIDER_TOKEN_UNAVAILABLE"); }
        if (response.status() != 200) { throw new InvalidAttachment(); }
        try {
            JsonNode body = JSON.readTree(response.body());
            String token = value(body.path("data"), "accessToken");
            if (!body.path("success").isBoolean() || !body.path("success").booleanValue()
                    || body.path("errorCode").asInt(-1) != 0 || !EastImProtocol.token(token)) {
                throw new InvalidAttachment();
            }
            return token;
        } catch (JacksonException malformed) {
            throw new InvalidAttachment();
        }
    }

    private record Mention(String text, boolean present) { }

    private record StreamFrame(@Nullable JsonNode message, @Nullable Long sequence, boolean pong) { }

    @Override
    public SendResult send(Config config, JsonNode address, String text, Transport transport) {
        URI target = destination(config.secret(SEND_URL));
        String group = value(address, "group_id");
        String message = value(address, "message_id");
        if (target == null || !EastImProtocol.id(group) || !group.equals(config.setting(CHAT_ID))
                || !EastImProtocol.id(message) || text.isBlank()) {
            return SendResult.rejected(INVALID_TARGET);
        }
        try {
            Map<String, Object> reply = Map.of("formatType", "markdown", "replyMsgId", message, "isReference", true);
            var response = transport.send("POST", target, JSON_HEADERS, JSON.writeValueAsBytes(
                    Map.of("msgtype", 2, "content", text, "paramType", 3, "param", reply)));
            if (!EastImProtocol.success(response.status())) {
                return EastImProtocol.unexpectedDeliveryStatus(response.status());
            }
            JsonNode receipt = JSON.readTree(response.body()).path("success");
            if (!receipt.isBoolean()) {
                return SendResult.unknown(NO_RECEIPT);
            }
            return receipt.booleanValue() ? SendResult.accepted(null) : SendResult.rejected(REJECTED);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return SendResult.unknown(NO_RECEIPT);
        } catch (IOException | JacksonException unavailable) {
            return SendResult.unknown(NO_RECEIPT);
        }
    }

    public static String sendOrigin(String raw) {
        URI target = raw == null ? null : destination(raw);
        if (target == null) { throw new IllegalArgumentException("IM_YUNZHIJIA_SEND_ORIGIN_INVALID"); }
        return io.saasforge.common.http.HttpsOrigins.canonical(target);
    }

    private static @Nullable URI destination(String raw) {
        if (raw.isBlank() || raw.length() > 4096) {
            return null;
        }
        try {
            URI target = URI.create(raw);
            if (!"https".equals(target.getScheme()) || target.getHost() == null || target.getUserInfo() != null
                    || target.getFragment() != null || target.getRawPath().isBlank()
                    || target.getPort() != -1 && target.getPort() != 443) {
                return null;
            }
            String host = target.getHost().toLowerCase(Locale.ROOT);
            return "yunzhijia.com".equals(host) || host.endsWith(".yunzhijia.com")
                    || "dev.kdweibo.cn".equals(host) ? target : null;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}

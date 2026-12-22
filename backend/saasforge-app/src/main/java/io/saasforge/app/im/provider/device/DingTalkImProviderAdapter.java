package io.saasforge.app.im.provider.device;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.ToIntFunction;

import io.saasforge.app.im.provider.ImProviderAdapter;
import io.saasforge.app.im.provider.ImProviderAttachments;
import io.saasforge.app.im.provider.ImProviderMultipart;
import io.saasforge.app.im.provider.ImProviderEnrollment;
import tools.jackson.databind.JsonNode;

import static io.saasforge.app.im.provider.device.DeviceImProtocol.JSON;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.JSON_HEADERS;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.message;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.opaque;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.parse;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.post;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.string;

public final class DingTalkImProviderAdapter implements ImProviderAdapter, ImProviderEnrollment {
    private static final String API = "https://api.dingtalk.com";
    private static final String TOPIC = "/v1.0/im/bot/messages/get";
    private static final String PRIVATE_SEND = "/v1.0/robot/oToMessages/batchSend";
    private static final String GROUP_SEND = "/v1.0/robot/groupMessages/send";
    private static final String UNCONFIRMED = "IM_DINGTALK_RESPONSE_UNCONFIRMED";
    private static final String STREAM_UNAVAILABLE = "IM_DINGTALK_STREAM_UNAVAILABLE";
    private static final int FRAME_LIMIT = 256 * 1024;
    private final DingTalkDeviceEnrollment enrollment;

    public DingTalkImProviderAdapter() {
        this(Clock.systemUTC());
    }

    DingTalkImProviderAdapter(Clock clock) {
        this.enrollment = new DingTalkDeviceEnrollment(clock);
    }

    @Override
    public String id() { return "dingtalk"; }

    @Override
    public Mode mode() { return Mode.STREAM; }

    @Override
    public List<Mode> modes() { return List.of(mode()); }

    @Override
    public List<Field> fields(Mode mode) {
        return List.of(new Field("corp_id", "钉钉企业 CorpId", false, true),
                new Field("robot_code", "钉钉机器人 RobotCode", false, true),
                new Field(DingTalkCardProtocol.TEMPLATE_FIELD, "钉钉 AI 卡片模板 ID", false, false),
                new Field("app_secret", "钉钉应用 Client Secret", true, true));
    }

    @Override
    public Challenge start(Transport transport) {
        return enrollment.start(transport);
    }

    @Override
    public Status poll(String state, String pin, Transport transport) {
        return enrollment.poll(state, transport);
    }

    @Override
    public void listen(Config config, Transport transport, Receiver receiver) throws InterruptedException {
        if (!configured(config)) {
            throw new IllegalArgumentException("IM_DINGTALK_CONFIG_INVALID");
        }
        try {
            observe(transport, config.accountId(), config.secret("app_secret"), receiver::isActive,
                    data -> receive(config, receiver, data));
        } catch (IOException | IllegalArgumentException failure) {
            throw new IllegalStateException(STREAM_UNAVAILABLE);
        }
    }

    private static int receive(Config config, Receiver receiver, JsonNode data) {
        Inbound event = inbound(config, data);
        if (event == null) {
            return 400;
        }
        if (event.text().isBlank() || (event.groupId() == null && DingTalkDeviceEnrollment.proofCommand(event.text()))) {
            return 200;
        }
        try {
            return receiver.isActive() && receiver.accept(event) ? 200 : 500;
        } catch (RuntimeException unavailable) {
            return 500;
        }
    }

    static void observe(Transport transport, String clientId, String clientSecret, BooleanSupplier active,
            ToIntFunction<JsonNode> callbacks) throws IOException, InterruptedException {
        if (!active.getAsBoolean()) {
            return;
        }
        var request = Map.of("clientId", clientId, "clientSecret", clientSecret, "ua", "SaaSForge/1.0",
                "subscriptions", List.of(Map.of("type", "CALLBACK", "topic", TOPIC)));
        Transport.Response opened = transport.exchange("POST", URI.create(API + "/v1.0/gateway/connections/open"),
                JSON_HEADERS, JSON.writeValueAsBytes(request), Duration.ofSeconds(6));
        JsonNode response = parse(opened.body());
        if (opened.status() != 200) {
            throw new IllegalStateException(STREAM_UNAVAILABLE);
        }
        URI target = socketTarget(string(response, "endpoint"), string(response, "ticket"));
        var listener = new DingTalkListener(active, callbacks);
        WebSocket socket = transport.socket(target, listener);
        try {
            listener.waitForDisconnect(socket);
        } finally {
            socket.abort();
        }
    }

    static URI socketTarget(String endpoint, String ticket) {
        URI uri = URI.create(endpoint);
        String host = uri.getHost();
        if (!"wss".equals(uri.getScheme()) || !"/connect".equals(uri.getRawPath()) || uri.getRawQuery() != null
                || uri.getRawFragment() != null || uri.getUserInfo() != null || (uri.getPort() != -1 && uri.getPort() != 443)
                || !("wss-open-connection.dingtalk.com".equals(host) || "wss-open-connection-union.dingtalk.com".equals(host))
                || !opaque(ticket, 4096)) {
            throw new IllegalArgumentException(STREAM_UNAVAILABLE);
        }
        return URI.create(endpoint + "?ticket=" + URLEncoder.encode(ticket, StandardCharsets.UTF_8));
    }

    private static boolean configured(Config config) {
        return config.mode() == Mode.STREAM && opaque(config.accountId(), 256) && opaque(config.secret("app_secret"), 4096)
                && opaque(config.setting("corp_id"), 256) && opaque(config.setting("robot_code"), 256);
    }

    static Inbound inbound(Config config, JsonNode data) {
        String subject = string(data, "senderStaffId");
        String chat = string(data, "conversationId");
        String id = string(data, "msgId");
        String corp = config.setting("corp_id");
        if (!opaque(subject, 256) || !opaque(chat, 256) || !opaque(id, 256)
                || !corp.equals(string(data, "chatbotCorpId")) || !corp.equals(string(data, "senderCorpId"))
                || !config.setting("robot_code").equals(string(data, "robotCode"))) {
            return null;
        }
        String type = string(data, "conversationType");
        boolean group = "2".equals(type);
        if (!(group && data.path("isInAtList").isBoolean() && data.path("isInAtList").asBoolean()) && !"1".equals(type)) {
            return null;
        }
        String typeOfMessage = string(data, "msgtype").toLowerCase(java.util.Locale.ROOT);
        var attachments = new ArrayList<Attachment>();
        String text = string(data.path("text"), "content");
        var body = data.path("content");
        if (body.isTextual()) { body = parse(body.asText().getBytes(StandardCharsets.UTF_8)); }
        switch (typeOfMessage) {
            case "file", "picture" -> {
                var attachment = attachment(typeOfMessage, body);
                if (attachment == null) { return null; }
                attachments.add(attachment);
            }
            case "richtext" -> {
                var caption = new StringBuilder();
                for (var part : body.path("richText")) {
                    String kind = string(part, "type");
                    if ("file".equals(kind) || "picture".equals(kind)) {
                        var attachment = attachment(kind, part);
                        if (attachment == null || attachments.size() == ImProviderAttachments.MAX_FILES) { return null; }
                        attachments.add(attachment);
                    } else {
                        caption.append(string(part, "text"));
                    }
                }
                text = caption.toString();
            }
            case "text" -> { }
            default -> { return new Inbound(subject, chat, id, group ? chat : null, "", JSON.createObjectNode()); }
        }
        String content = group ? stripMention(text.strip(), data) : text.strip();
        return new Inbound(subject, chat, id, group ? chat : null, message(content, 8192) ? content : "",
                JSON.createObjectNode().put("kind", group ? "GROUP" : "PRIVATE").put("recipient", group ? chat : subject),
                attachments);
    }

    private static Attachment attachment(String kind, JsonNode content) {
        boolean image = "picture".equals(kind);
        String code = string(content, "downloadCode");
        if (code.isEmpty() && image) { code = string(content, "pictureDownloadCode"); }
        var rawSize = content.path("fileSize");
        long size = rawSize.isNull() || rawSize.isMissingNode() ? -1 : rawSize.asLong(-2);
        if (!opaque(code, 4096) || size < -1) { return null; }
        return new Attachment(JSON.createObjectNode().put("downloadCode", code),
                ImProviderAttachments.filename(string(content, "fileName"), image ? "image" : "file"), "", size, image);
    }

    @Override
    public AttachmentData download(Config config, Attachment attachment, int maxBytes, Transport transport)
            throws IOException, InterruptedException {
        String code = string(attachment.reference(), "downloadCode");
        if (!configured(config) || !opaque(code, 4096)) { throw new InvalidAttachment(); }
        String token = accessToken(config, transport);
        var response = post(transport, API + "/v1.0/robot/messageFiles/download", authorized(token),
                Map.of("robotCode", config.setting("robot_code"), "downloadCode", code));
        if (response.status() == 429 || response.status() >= 500) { throw new IOException("IM_DINGTALK_FILE_UNAVAILABLE"); }
        if (response.status() != 200) { throw new InvalidAttachment(); }
        var url = ImProviderAttachments.trustedUrl(string(parse(response.body()), "downloadUrl"),
                host -> host.equals("dingtalk.com") || host.endsWith(".dingtalk.com") || host.endsWith(".aliyuncs.com"));
        return ImProviderAttachments.downloaded(transport.download(url, Map.of(), maxBytes), attachment);
    }

    private static String stripMention(String text, JsonNode data) {
        String bot = string(data, "chatbotUserId");
        if (!bot.isEmpty()) {
            String stripped = removeMention(text, bot);
            if (!stripped.equals(text)) {
                return stripped;
            }
            for (JsonNode user : data.path("atUsers")) {
                if (bot.equals(string(user, "dingtalkId"))) {
                    return removeMention(text, string(user, "staffId"));
                }
            }
        }
        return text;
    }

    private static String removeMention(String text, String name) {
        int end = name.length() + 1;
        if (!name.isEmpty() && text.startsWith("@" + name)
                && (text.length() == end || Character.isWhitespace(text.codePointAt(end)))) {
            return text.substring(end).strip();
        }
        return text;
    }

    @Override
    public SendResult send(Config config, JsonNode address, String text, Transport transport) {
        String recipient = string(address, "recipient");
        String kind = string(address, "kind");
        if (!configured(config) || !opaque(recipient, 256) || !("PRIVATE".equals(kind) || "GROUP".equals(kind)) || !message(text, 4096)) {
            return SendResult.rejected("IM_DINGTALK_TARGET_OR_MESSAGE_INVALID");
        }
        String token;
        try {
            token = accessToken(config, transport);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return SendResult.retryable("IM_DINGTALK_SEND_NOT_STARTED");
        } catch (IOException unavailable) {
            return SendResult.retryable("IM_DINGTALK_ACCESS_TOKEN_UNAVAILABLE");
        }
        boolean group = "GROUP".equals(kind);
        var payload = JSON.createObjectNode().put("robotCode", config.setting("robot_code")).put("msgKey", "sampleMarkdown")
                .put("msgParam", JSON.writeValueAsString(Map.of("title", "SaaSForge", "text", text)));
        if (group) {
            payload.put("openConversationId", recipient);
        } else {
            payload.putArray("userIds").add(recipient);
        }
        try {
            Transport.Response response = DeviceImProtocol.send(transport, API + (group ? GROUP_SEND : PRIVATE_SEND),
                    Map.of("Content-Type", DeviceImProtocol.JSON_TYPE, "Accept", DeviceImProtocol.JSON_TYPE,
                            "x-acs-dingtalk-access-token", token), payload);
            return classify(response, recipient, group);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return SendResult.unknown(UNCONFIRMED);
        } catch (IOException unavailable) {
            return SendResult.unknown(UNCONFIRMED);
        }
    }

    @Override public boolean supportsAttachmentSend(Mode mode) { return mode == Mode.STREAM; }

    @Override
    public SendResult sendAttachments(Config config, JsonNode address, String text, List<AttachmentData> files,
            String deliveryKey, Transport transport) {
        String recipient = string(address, "recipient");
        String kind = string(address, "kind");
        if (!configured(config) || !opaque(recipient, 256) || !("PRIVATE".equals(kind) || "GROUP".equals(kind))
                || !text.isBlank() || files.size() != 1) {
            return SendResult.rejected("IM_DINGTALK_ATTACHMENT_COMBINATION_UNSUPPORTED");
        }
        AttachmentData file = files.getFirst();
        String extension = file.filename().contains(".") ? file.filename().substring(file.filename().lastIndexOf('.') + 1) : "bin";
        if (!extension.matches("[a-zA-Z0-9]{1,12}")) { return SendResult.rejected("IM_DINGTALK_FILE_TYPE_REQUIRED"); }
        boolean image = "image/png".equals(file.mime()) || "image/jpeg".equals(file.mime());
        String token;
        String media;
        try {
            token = accessToken(config, transport);
            var parts = new ImProviderMultipart().file("media", file);
            var uploaded = transport.upload(URI.create("https://oapi.dingtalk.com/media/upload?type="
                    + (image ? "image" : "file") + "&access_token=" + URLEncoder.encode(token, StandardCharsets.UTF_8)),
                    parts.headers(), parts.bytes());
            var response = parse(uploaded.body());
            media = string(response, "media_id");
            if (uploaded.status() == 429 || uploaded.status() >= 500) {
                return SendResult.retryable("IM_DINGTALK_MEDIA_UNAVAILABLE");
            }
            if (uploaded.status() != 200 || response.path("errcode").asInt(-1) != 0 || !opaque(media, 1024)) {
                return SendResult.rejected("IM_DINGTALK_MEDIA_REJECTED");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return SendResult.retryable("IM_DINGTALK_MEDIA_UNAVAILABLE");
        } catch (IOException unavailable) {
            return SendResult.retryable("IM_DINGTALK_MEDIA_UNAVAILABLE");
        }
        boolean group = "GROUP".equals(kind);
        var payload = JSON.createObjectNode().put("robotCode", config.setting("robot_code"))
                .put("msgKey", image ? "sampleImageMsg" : "sampleFile")
                .put("msgParam", JSON.writeValueAsString(image ? Map.of("photoURL", media)
                        : Map.of("mediaId", media, "fileName", file.filename(), "fileType", extension)));
        if (group) { payload.put("openConversationId", recipient); }
        else { payload.putArray("userIds").add(recipient); }
        try {
            return classify(DeviceImProtocol.send(transport, API + (group ? GROUP_SEND : PRIVATE_SEND),
                    authorized(token), payload), recipient, group);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException unavailable) {
            return SendResult.unknown(UNCONFIRMED);
        }
        return SendResult.unknown(UNCONFIRMED);
    }

    private static String accessToken(Config config, Transport transport) throws IOException, InterruptedException {
        var response = post(transport, API + "/v1.0/oauth2/accessToken", JSON_HEADERS,
                Map.of("appKey", config.accountId(), "appSecret", config.secret("app_secret")));
        var payload = parse(response.body());
        String token = string(payload, "accessToken");
        if (response.status() != 200 || !opaque(token, 4096) || !payload.path("expireIn").isIntegralNumber()
                || payload.path("expireIn").asLong() <= 0) {
            throw new IOException("IM_DINGTALK_ACCESS_TOKEN_UNAVAILABLE");
        }
        return token;
    }

    private static Map<String, String> authorized(String token) {
        return Map.of("Content-Type", DeviceImProtocol.JSON_TYPE, "Accept", DeviceImProtocol.JSON_TYPE,
                "x-acs-dingtalk-access-token", token);
    }

    private static SendResult classify(Transport.Response response, String recipient, boolean group) {
        var result = parse(response.body());
        String receipt = string(result, "processQueryKey");
        String code = string(result, "code");
        if (List.of(400, 401, 403, 404).contains(response.status()) && opaque(code, 128) && receipt.isEmpty()) {
            return SendResult.rejected("IM_DINGTALK_REQUEST_REJECTED");
        }
        if (response.status() != 200 || !result.isObject() || result.has("code") && !result.path("code").isTextual() || !code.isEmpty()) {
            return SendResult.unknown(UNCONFIRMED);
        }
        JsonNode invalid = result.path("invalidStaffIdList");
        JsonNode limited = result.path("flowControlledStaffIdList");
        if ((!invalid.isMissingNode() && !invalid.isArray()) || (!limited.isMissingNode() && !limited.isArray())) {
            return SendResult.unknown(UNCONFIRMED);
        }
        if (!group && invalid.size() == 1 && limited.isEmpty() && recipient.equals(invalid.path(0).asString())) {
            return SendResult.rejected("IM_DINGTALK_RECIPIENT_REJECTED");
        }
        if (!group && limited.size() == 1 && invalid.isEmpty() && recipient.equals(limited.path(0).asString())) {
            return SendResult.retryable("IM_DINGTALK_RECIPIENT_LIMITED");
        }
        return invalid.isEmpty() && limited.isEmpty() && opaque(receipt, 512)
                ? SendResult.accepted(receipt) : SendResult.unknown(UNCONFIRMED);
    }

    private static final class DingTalkListener implements WebSocket.Listener {
        private final BooleanSupplier active;
        private final ToIntFunction<JsonNode> callbacks;
        private final CountDownLatch closed = new CountDownLatch(1);
        private final StringBuilder fragmented = new StringBuilder();
        private volatile long lastInbound = System.nanoTime();

        private DingTalkListener(BooleanSupplier active, ToIntFunction<JsonNode> callbacks) {
            this.active = active;
            this.callbacks = callbacks;
        }

        @Override
        public void onOpen(WebSocket socket) {
            socket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket socket, CharSequence part, boolean last) {
            lastInbound = System.nanoTime();
            if (!active.getAsBoolean() || part.length() > FRAME_LIMIT - fragmented.length()) {
                stop(socket);
                return CompletableFuture.completedFuture(null);
            }
            fragmented.append(part);
            if (!last) {
                socket.request(1);
                return CompletableFuture.completedFuture(null);
            }
            JsonNode frame = parse(fragmented.toString());
            fragmented.setLength(0);
            JsonNode headers = frame.path("headers");
            String id = string(headers, "messageId");
            String type = string(frame, "type");
            String topic = string(headers, "topic");
            if (!opaque(id, 256)) {
                socket.request(1);
                return CompletableFuture.completedFuture(null);
            }
            if ("SYSTEM".equals(type)) {
                return acknowledge(socket, id, 200, string(frame, "data"), "disconnect".equals(topic));
            }
            int code = "CALLBACK".equals(type) && TOPIC.equals(topic) ? callbacks.applyAsInt(parse(string(frame, "data"))) : 200;
            return acknowledge(socket, id, code, "{\"response\":null}", false);
        }

        private CompletionStage<?> acknowledge(WebSocket socket, String id, int code, String data, boolean disconnect) {
            String json = JSON.writeValueAsString(Map.of("code", code, "headers", Map.of("messageId", id, "contentType", "application/json"),
                    "message", code == 200 ? "OK" : "Callback rejected", "data", data));
            return socket.sendText(json, true).whenComplete((sent, error) -> {
                if (error != null || disconnect) {
                    stop(socket);
                } else {
                    socket.request(1);
                }
            });
        }

        @Override
        public CompletionStage<?> onPing(WebSocket socket, ByteBuffer payload) {
            lastInbound = System.nanoTime();
            return WebSocket.Listener.super.onPing(socket, payload);
        }

        @Override
        public CompletionStage<?> onPong(WebSocket socket, ByteBuffer payload) {
            lastInbound = System.nanoTime();
            return WebSocket.Listener.super.onPong(socket, payload);
        }

        @Override
        public CompletionStage<?> onClose(WebSocket socket, int code, String reason) {
            closed.countDown();
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void onError(WebSocket socket, Throwable error) {
            stop(socket);
        }

        private void stop(WebSocket socket) {
            socket.abort();
            closed.countDown();
        }

        private void waitForDisconnect(WebSocket socket) throws InterruptedException {
            long pingInterval = Duration.ofSeconds(20).toNanos();
            long nextPing = System.nanoTime() + pingInterval;
            while (active.getAsBoolean() && !closed.await(1, TimeUnit.SECONDS)) {
                long now = System.nanoTime();
                if (now - lastInbound > 2 * pingInterval) {
                    return;
                }
                if (now - nextPing >= 0) {
                    nextPing = now + pingInterval;
                    socket.sendPing(ByteBuffer.allocate(0)).whenComplete((sent, error) -> {
                        if (error != null) {
                            stop(socket);
                        }
                    });
                }
            }
        }
    }
}

package io.saasforge.app.im.provider.west;

import io.saasforge.app.im.provider.ImProviderAdapter;
import tools.jackson.databind.JsonNode;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static io.saasforge.app.im.provider.west.WestImProtocol.JSON;
import static io.saasforge.app.im.provider.west.WestImProtocol.text;
import static java.nio.charset.StandardCharsets.UTF_8;

public final class SlackImProviderAdapter implements ImProviderAdapter {
    private static final URI SEND = URI.create("https://slack.com/api/chat.postMessage");
    private static final URI OPEN_SOCKET = URI.create("https://slack.com/api/apps.connections.open");
    private static final Pattern PROVIDER_ID = Pattern.compile("[A-Za-z0-9]{2,64}");
    private static final Pattern THREAD_ID = Pattern.compile("[0-9]{1,16}\\.[0-9]{1,12}");
    private static final Pattern SIGNATURE = Pattern.compile("v0=[0-9a-f]{64}");
    private static final Pattern SOCKET_HOST = Pattern.compile("wss(?:-[a-z0-9-]+)?\\.slack\\.com");
    private static final Pattern ENVELOPE_ID = Pattern.compile("[A-Za-z0-9_-]{1,128}");
    private static final Duration PING_INTERVAL = Duration.ofSeconds(25);
    private static final Duration SOCKET_IDLE = Duration.ofSeconds(75);
    private static final Set<Integer> REJECTION_STATUSES = Set.of(200, 400, 401, 403);
    private static final Set<String> PERMANENT_ERRORS = Set.of("not_authed", "invalid_auth", "account_inactive",
            "token_revoked", "missing_scope", "channel_not_found", "not_in_channel", "is_archived", "msg_too_long",
            "no_text", "invalid_arguments", "restricted_action", "thread_not_found", "invalid_thread_ts");

    @Override public String id() { return "slack"; }

    @Override public List<Mode> modes() { return List.of(Mode.WEBHOOK, Mode.STREAM); }

    @Override public boolean supportsAttachmentSend(Mode mode) { return modes().contains(mode); }

    @Override
    public List<Field> fields(Mode mode) {
        return switch (mode) {
            case WEBHOOK -> List.of(new Field("appId", "Slack App ID", false, true),
                    new Field("botUserId", "机器人用户 ID", false, true),
                    new Field("botToken", "机器人令牌", true, true), new Field("signingSecret", "签名密钥", true, true));
            case STREAM -> List.of(new Field("appId", "Slack App ID", false, true),
                    new Field("botUserId", "机器人用户 ID", false, true),
                    new Field("botToken", "机器人令牌", true, true), new Field("appToken", "应用级连接令牌", true, true));
            default -> List.of();
        };
    }

    @Override
    public Callback webhook(Config config, Webhook request) {
        byte[] body = request.body();
        if (config.mode() != Mode.WEBHOOK || !validIdentity(config) || !"POST".equals(request.method())
                || body.length > WestImProtocol.WEBHOOK_LIMIT || !signed(config, request, body)) {
            return Callback.deny();
        }
        JsonNode wire = WestImProtocol.json(body);
        String type = text(wire, "type");
        if (type.isEmpty()) {
            return WestImProtocol.response(400);
        }
        if ("url_verification".equals(type)) {
            String challenge = text(wire, "challenge");
            if (!WestImProtocol.token(challenge) || challenge.length() > 256) {
                return WestImProtocol.response(400);
            }
            return Callback.json(JSON.createObjectNode().put("challenge", challenge).toString());
        }
        if (!"event_callback".equals(type)) {
            return Callback.ok();
        }
        if (!matchesAudience(config, wire)) {
            return WestImProtocol.response(403);
        }
        Inbound inbound = normalize(config, wire);
        return inbound == null ? Callback.ok() : Callback.ok(inbound);
    }

    @Override
    public SendResult send(Config config, JsonNode address, String message, Transport transport) {
        String botToken = config.secret("botToken");
        String channel = text(address, "channel");
        String thread = text(address, "thread_ts");
        if (!validDestination(config, address) || !WestImProtocol.validText(message, 4096)) {
            return SendResult.rejected("IM_SLACK_INVALID_DELIVERY");
        }
        var payload = JSON.createObjectNode().put("channel", channel).put("text", message).put("mrkdwn", false)
                .put("parse", "none").put("unfurl_links", false).put("unfurl_media", false);
        if (!thread.isEmpty()) {
            payload.put("thread_ts", thread);
        }
        try {
            var response = transport.send("POST", SEND, WestImProtocol.jsonHeaders(botToken), JSON.writeValueAsBytes(payload));
            if (response.status() == 429) {
                return SendResult.retryable("IM_SLACK_RATE_LIMITED");
            }
            JsonNode result = WestImProtocol.json(response.body());
            String receipt = text(result, "ts");
            JsonNode ok = result.path("ok");
            if (response.status() == 200 && ok.isBoolean() && ok.asBoolean() && channel.equals(text(result, "channel"))
                    && THREAD_ID.matcher(receipt).matches() && text(result, "error").isEmpty()) {
                return SendResult.accepted(receipt);
            }
            if (REJECTION_STATUSES.contains(response.status()) && ok.isBoolean() && !ok.asBoolean() && receipt.isEmpty()
                    && PERMANENT_ERRORS.contains(text(result, "error"))) {
                return SendResult.rejected("IM_SLACK_REJECTED");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        } catch (IOException exception) {
            return SendResult.unknown("IM_SLACK_RESPONSE_UNCONFIRMED");
        }
        return SendResult.unknown("IM_SLACK_RESPONSE_UNCONFIRMED");
    }

    @Override
    public AttachmentData download(Config config, Attachment attachment, int maxBytes, Transport transport)
            throws IOException, InterruptedException {
        if (!modes().contains(config.mode()) || !validIdentity(config) || !prefixedToken(config.secret("botToken"), "xoxb-")) {
            throw new InvalidAttachment();
        }
        return SlackImMedia.download(config.accountId(), config.secret("botToken"), attachment, maxBytes, transport);
    }

    @Override
    public SendResult sendAttachments(Config config, JsonNode address, String message, List<AttachmentData> attachments,
            String deliveryKey, Transport transport) {
        if (!validDestination(config, address) || !WestImProtocol.validMediaDelivery(message, attachments)) {
            return SendResult.rejected("IM_SLACK_INVALID_DELIVERY");
        }
        return SlackImMedia.publish(config.secret("botToken"), text(address, "channel"), text(address, "thread_ts"),
                message, attachments, transport);
    }

    private boolean validDestination(Config config, JsonNode address) {
        String thread = text(address, "thread_ts");
        return modes().contains(config.mode()) && validIdentity(config) && prefixedToken(config.secret("botToken"), "xoxb-")
                && matchesAudience(config, address) && PROVIDER_ID.matcher(text(address, "channel")).matches()
                && (thread.isEmpty() || THREAD_ID.matcher(thread).matches());
    }

    @Override
    public void listen(Config config, Transport transport, Receiver receiver) throws InterruptedException {
        String appToken = config.secret("appToken");
        if (config.mode() != Mode.STREAM || !validIdentity(config) || !prefixedToken(appToken, "xapp-")) {
            throw new IllegalStateException("IM_SLACK_SOCKET_CONFIGURATION_INVALID");
        }
        if (!receiver.isActive()) {
            return;
        }
        var listener = new SocketListener(config, receiver);
        try {
            var response = transport.exchange("POST", OPEN_SOCKET, WestImProtocol.jsonHeaders(appToken), "{}".getBytes(UTF_8));
            JsonNode result = WestImProtocol.json(response.body());
            URI endpoint = socketEndpoint(text(result, "url"));
            JsonNode ok = result.path("ok");
            if (response.status() != 200 || !ok.isBoolean() || !ok.asBoolean() || endpoint == null) {
                throw new IllegalStateException("IM_SLACK_SOCKET_UNAVAILABLE");
            }
            WebSocket socket = transport.socket(endpoint, listener);
            try {
                listener.await(socket);
            } finally {
                socket.abort();
            }
        } catch (IOException exception) {
            throw new IllegalStateException("IM_SLACK_SOCKET_UNAVAILABLE");
        }
    }

    private static boolean signed(Config config, Webhook request, byte[] body) {
        String secret = config.secret("signingSecret");
        String timestamp = request.header("X-Slack-Request-Timestamp");
        String signature = request.header("X-Slack-Signature");
        if (!WestImProtocol.token(secret) || !SIGNATURE.matcher(signature).matches()
                || !WestImProtocol.recent(WestImProtocol.integer(timestamp), false, request.receivedAt())) {
            return false;
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(UTF_8), "HmacSHA256"));
            mac.update(("v0:" + timestamp + ":").getBytes(UTF_8));
            return MessageDigest.isEqual(HexFormat.of().parseHex(signature, 3, signature.length()), mac.doFinal(body));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("IM_SLACK_SIGNATURE_UNAVAILABLE");
        }
    }

    private static boolean validIdentity(Config config) {
        return config.accountId() != null && PROVIDER_ID.matcher(config.accountId()).matches()
                && PROVIDER_ID.matcher(config.setting("appId")).matches() && PROVIDER_ID.matcher(config.setting("botUserId")).matches();
    }

    private static boolean matchesAudience(Config config, JsonNode event) {
        return config.accountId().equals(text(event, "team_id")) && config.setting("appId").equals(text(event, "api_app_id"));
    }

    private static Inbound normalize(Config config, JsonNode wire) {
        JsonNode event = wire.path("event");
        String type = text(event, "type");
        String messageId = text(wire, "event_id");
        String channel = text(event, "channel");
        String user = text(event, "user");
        String bot = config.setting("botUserId");
        String subtype = text(event, "subtype");
        String thread = text(event, "thread_ts");
        boolean privateChat = "message".equals(type) && "im".equals(text(event, "channel_type")) && channel.startsWith("D");
        boolean groupChat = "app_mention".equals(type) && (channel.startsWith("C") || channel.startsWith("G"));
        if ((!privateChat && !groupChat) || !PROVIDER_ID.matcher(messageId).matches() || !PROVIDER_ID.matcher(channel).matches()
                || !PROVIDER_ID.matcher(user).matches() || user.equals(bot) || event.hasNonNull("bot_id")
                || (!subtype.isEmpty() && !"file_share".equals(subtype))) {
            return null;
        }
        if (groupChat && thread.isEmpty()) {
            thread = text(event, "ts");
        }
        if ((groupChat || !thread.isEmpty()) && !THREAD_ID.matcher(thread).matches()) {
            return null;
        }
        String message = text(event, "text").replace("<@" + bot + ">", "").strip();
        List<Attachment> attachments = SlackImMedia.inbound(event.path("files"), config.accountId(), channel);
        if (attachments == null || (message.isEmpty() ? attachments.isEmpty() : !WestImProtocol.validText(message, 8192))) {
            return null;
        }
        String conversation = thread.isEmpty() ? channel : channel + ":" + thread;
        var address = JSON.createObjectNode().put("team_id", config.accountId()).put("api_app_id", config.setting("appId"))
                .put("channel", channel).put("thread_ts", thread);
        return new Inbound(user, conversation, messageId, groupChat ? channel : null, message, address, attachments);
    }

    private static boolean prefixedToken(String token, String prefix) {
        return WestImProtocol.token(token) && token.startsWith(prefix) && token.length() > prefix.length();
    }

    private static URI socketEndpoint(String raw) {
        URI uri = raw.length() <= 4096 ? WestImProtocol.uri(raw) : null;
        if (uri == null || !"wss".equals(uri.getScheme()) || uri.getHost() == null || !SOCKET_HOST.matcher(uri.getHost()).matches()
                || (uri.getPort() != -1 && uri.getPort() != 443) || uri.getRawUserInfo() != null || uri.getRawFragment() != null
                || !("/link/".equals(uri.getRawPath()) || "/link".equals(uri.getRawPath())) || uri.getRawQuery() == null) {
            return null;
        }
        boolean foundTicket = false;
        for (String parameter : uri.getRawQuery().split("&")) {
            String[] parts = parameter.split("=", 2);
            if ("ticket".equals(URLDecoder.decode(parts[0], UTF_8))) {
                if (foundTicket || parts.length != 2 || !WestImProtocol.token(URLDecoder.decode(parts[1], UTF_8))) {
                    return null;
                }
                foundTicket = true;
            }
        }
        return foundTicket ? uri : null;
    }

    private static final class SocketListener implements WebSocket.Listener {
        private final Config config;
        private final Receiver receiver;
        private final CountDownLatch closed = new CountDownLatch(1);
        private final StringBuilder textBuffer = new StringBuilder();
        private volatile long lastFrame = System.nanoTime();

        SocketListener(Config config, Receiver receiver) {
            this.config = config;
            this.receiver = receiver;
        }

        void await(WebSocket socket) throws InterruptedException {
            long lastPing = System.nanoTime();
            while (receiver.isActive() && !closed.await(1, TimeUnit.SECONDS)) {
                long now = System.nanoTime();
                if (now - lastFrame > SOCKET_IDLE.toNanos()) {
                    return;
                }
                if (now - lastPing > PING_INTERVAL.toNanos()) {
                    lastPing = now;
                    socket.sendPing(ByteBuffer.allocate(0)).whenComplete((sent, failure) -> {
                        if (failure != null) { closed.countDown(); }
                    });
                }
            }
        }

        @Override
        public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
            lastFrame = System.nanoTime();
            if (!receiver.isActive() || textBuffer.length() + data.length() > WestImProtocol.WEBHOOK_LIMIT) {
                closed.countDown();
                return null;
            }
            textBuffer.append(data);
            if (!last) {
                socket.request(1);
                return null;
            }
            String frame = textBuffer.toString();
            textBuffer.setLength(0);
            byte[] body = frame.getBytes(UTF_8);
            if (body.length > WestImProtocol.WEBHOOK_LIMIT) {
                closed.countDown();
                return null;
            }
            try {
                return handleFrame(socket, WestImProtocol.json(body));
            } catch (RuntimeException exception) {
                closed.countDown();
                return null;
            }
        }

        private CompletionStage<?> handleFrame(WebSocket socket, JsonNode frame) {
            String type = text(frame, "type");
            if ("hello".equals(type)) {
                socket.request(1);
                return null;
            }
            String envelope = text(frame, "envelope_id");
            if ("disconnect".equals(type) || !ENVELOPE_ID.matcher(envelope).matches()) {
                closed.countDown();
                return null;
            }
            JsonNode payload = frame.path("payload");
            if ("events_api".equals(type) && "event_callback".equals(text(payload, "type")) && matchesAudience(config, payload)) {
                Inbound inbound = normalize(config, payload);
                if (inbound != null && (!receiver.accept(inbound) || !receiver.isActive())) {
                    closed.countDown();
                    return null;
                }
            }
            return socket.sendText(JSON.createObjectNode().put("envelope_id", envelope).toString(), true)
                    .whenComplete((sent, failure) -> {
                        if (failure == null) { socket.request(1); }
                        else { closed.countDown(); }
                    });
        }

        @Override
        public CompletionStage<?> onPong(WebSocket socket, ByteBuffer message) {
            lastFrame = System.nanoTime();
            return WebSocket.Listener.super.onPong(socket, message);
        }

        @Override
        public CompletionStage<?> onPing(WebSocket socket, ByteBuffer message) {
            lastFrame = System.nanoTime();
            return WebSocket.Listener.super.onPing(socket, message);
        }

        @Override
        public CompletionStage<?> onBinary(WebSocket socket, ByteBuffer data, boolean last) {
            closed.countDown();
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket socket, int statusCode, String reason) {
            closed.countDown();
            return null;
        }

        @Override public void onError(WebSocket socket, Throwable error) { closed.countDown(); }
    }
}

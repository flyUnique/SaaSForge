package io.saasforge.app.im.provider.east;

import io.saasforge.app.im.provider.ImProviderAdapter;
import io.saasforge.app.im.provider.ImProviderAttachments;
import io.saasforge.app.im.provider.ImProviderEnrollment;
import io.saasforge.app.im.provider.ImProviderMultipart;
import java.io.IOException;
import java.net.URI;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import static io.saasforge.app.im.provider.east.EastImProtocol.INVALID_TARGET;
import static io.saasforge.app.im.provider.east.EastImProtocol.JSON;
import static io.saasforge.app.im.provider.east.EastImProtocol.JSON_HEADERS;
import static io.saasforge.app.im.provider.east.EastImProtocol.NO_RECEIPT;
import static io.saasforge.app.im.provider.east.EastImProtocol.REJECTED;
import static io.saasforge.app.im.provider.east.EastImProtocol.TOKEN_UNAVAILABLE;
import static io.saasforge.app.im.provider.east.EastImProtocol.bytes;
import static io.saasforge.app.im.provider.east.EastImProtocol.value;

abstract class LarkPlatformImProviderAdapter implements ImProviderAdapter, ImProviderEnrollment {
    private static final String APP_ID = "app_id";
    private static final String TENANT_KEY = "tenant_key";
    private static final String BOT_USER_ID = "bot_user_id";
    private static final String APP_SECRET = "app_secret";
    private static final String VERIFY_TOKEN = "verification_token";
    private static final String ENCRYPT_KEY = "encrypt_key";
    private static final String MESSAGE_ID = "message_id";
    private static final Duration SOCKET_POLL = Duration.ofSeconds(1);
    private final String id;
    private final String origin;
    private final LarkDeviceEnrollment enrollment;

    LarkPlatformImProviderAdapter(String id, String origin, Clock clock) {
        this.id = id;
        this.origin = origin;
        enrollment = new LarkDeviceEnrollment(id, origin, clock);
    }

    @Override
    public final String id() {
        return id;
    }

    @Override
    public List<Mode> modes() {
        return List.of(Mode.WEBHOOK, Mode.STREAM);
    }

    @Override
    public List<Field> fields(Mode mode) {
        List<Field> fields = new ArrayList<>(List.of(new Field(TENANT_KEY, "Tenant Key", false, true),
                new Field(BOT_USER_ID, "机器人 Open ID", false, false),
                new Field(APP_SECRET, "App Secret", true, true)));
        if (mode == Mode.WEBHOOK) {
            fields.add(new Field(VERIFY_TOKEN, "Verification Token", true, true));
            fields.add(new Field(ENCRYPT_KEY, "Encrypt Key", true, true));
        }
        return List.copyOf(fields);
    }

    @Override
    public final Mode mode() {
        return Mode.STREAM;
    }

    @Override
    public final Challenge start(Transport transport) {
        return enrollment.start(transport);
    }

    @Override
    public final Status poll(String state, String pin, Transport transport) {
        return enrollment.poll(state, pin, transport, this::verifyProof);
    }

    @Override
    public Callback webhook(Config config, Webhook request) {
        String verification = config.secret(VERIFY_TOKEN);
        String encryptKey = config.secret(ENCRYPT_KEY);
        if (!"POST".equals(request.method()) || verification.isBlank() || encryptKey.isBlank()
                || !EastImProtocol.pathId(config.accountId()) || !EastImProtocol.id(config.setting(TENANT_KEY))) {
            return Callback.deny();
        }
        try {
            byte[] body = request.body();
            JsonNode event = JSON.readTree(body);
            if (event.has("encrypt")) {
                byte[] encrypted = Base64.getDecoder().decode(value(event, "encrypt"));
                if (encrypted.length <= 16) {
                    return Callback.deny();
                }
                byte[] key = EastImProtocol.digest("SHA-256", bytes(encryptKey));
                event = JSON.readTree(EastImProtocol.decryptCbc(key, Arrays.copyOf(encrypted, 16),
                        Arrays.copyOfRange(encrypted, 16, encrypted.length), 16));
            }
            if ("url_verification".equals(value(event, "type"))) {
                String challenge = value(event, "challenge");
                return challenge.isBlank() || !EastImProtocol.equalsSecret(value(event, "token"), verification)
                        ? Callback.deny() : Callback.json(JSON.writeValueAsString(Map.of("challenge", challenge)));
            }
            String timestamp = request.header("X-Lark-Request-Timestamp");
            String nonce = request.header("X-Lark-Request-Nonce");
            JsonNode header = event.path("header");
            if (!EastImProtocol.fresh(timestamp, request.receivedAt()) || nonce.isBlank()
                    || !EastImProtocol.equalsHex(request.header("X-Lark-Signature"),
                            EastImProtocol.digest("SHA-256", bytes(timestamp + nonce + encryptKey), body))
                    || !config.accountId().equals(value(header, APP_ID))
                    || !config.setting(TENANT_KEY).equals(value(header, TENANT_KEY))
                    || !EastImProtocol.equalsSecret(value(header, "token"), verification)) {
                return Callback.deny();
            }
            Inbound incoming = message(config, event);
            return new Callback(200, "application/json", "{\"code\":0}",
                    incoming == null ? List.of() : List.of(incoming));
        } catch (GeneralSecurityException | IllegalArgumentException | JacksonException invalid) {
            return Callback.deny();
        }
    }

    private Inbound message(Config config, JsonNode event) {
        if (!"im.message.receive_v1".equals(value(event.path("header"), "event_type"))) {
            return null;
        }
        JsonNode payload = event.path("event");
        JsonNode sender = payload.path("sender");
        JsonNode message = payload.path("message");
        String chatType = value(message, "chat_type");
        String type = value(message, "message_type");
        boolean group = "group".equals(chatType);
        if (!"user".equals(value(sender, "sender_type")) || !Set.of("text", "image", "file").contains(type)
                || !group && !"p2p".equals(chatType)) {
            return null;
        }
        String chat = value(message, "chat_id");
        String messageId = value(message, MESSAGE_ID);
        if (!EastImProtocol.pathId(chat) || !EastImProtocol.pathId(messageId)) {
            return null;
        }
        JsonNode detail = JSON.readTree(value(message, "content"));
        String content = value(detail, "text");
        if (group) {
            String bot = config.setting(BOT_USER_ID);
            if (bot.isBlank()) {
                return null;
            }
            boolean mentioned = false;
            for (JsonNode mention : message.path("mentions")) {
                String key = value(mention, "key");
                if (bot.equals(value(mention.path("id"), "open_id")) && !key.isBlank()) {
                    mentioned = true;
                    content = content.replace(key, "");
                }
            }
            if (!mentioned) {
                return null;
            }
        }
        String root = value(message, "root_id");
        String thread = value(message, "thread_id");
        String conversation = group ? chat + "/" + (EastImProtocol.pathId(root) ? root : messageId) : chat;
        ObjectNode address = JSON.createObjectNode()
                .put(MESSAGE_ID, messageId)
                .put("reply_in_thread", group || EastImProtocol.pathId(root) || EastImProtocol.pathId(thread));
        List<Attachment> attachments = List.of();
        if (!"text".equals(type)) {
            boolean image = "image".equals(type);
            String key = value(detail, image ? "image_key" : "file_key");
            if (!EastImProtocol.pathId(key)) { return null; }
            var reference = JSON.createObjectNode().put(MESSAGE_ID, messageId).put("key", key);
            String filename = image ? "image" : ImProviderAttachments.filename(value(detail, "file_name"), "file");
            attachments = List.of(new Attachment(reference, filename, "", 0, image));
        }
        return EastImProtocol.incoming(value(sender.path("sender_id"), "open_id"), conversation, messageId,
                group ? chat : null, content, address, attachments);
    }

    @Override
    public void listen(Config config, Transport transport, Receiver receiver) throws InterruptedException {
        try {
            if (!EastImProtocol.id(config.setting(TENANT_KEY))) {
                throw new IOException("IM_LARK_STREAM_BAD_CONFIG");
            }
            socket(config.accountId(), config.secret(APP_SECRET), transport, receiver::isActive,
                    event -> dispatch(config, receiver, event));
        } catch (IOException | IllegalArgumentException | JacksonException unavailable) {
            throw new IllegalStateException("IM_PROVIDER_STREAM_UNAVAILABLE");
        }
    }

    private String verifyProof(String application, String secret, String scanner, String command, Transport transport)
            throws InterruptedException {
        FutureTask<String> capture = new FutureTask<>(() -> {
            AtomicReference<String> tenant = new AtomicReference<>("");
            socket(application, secret, transport, () -> !Thread.currentThread().isInterrupted(), event -> {
                String confirmed = LarkDeviceEnrollment.proofTenant(event, application, scanner, command);
                if (confirmed.isEmpty()) {
                    return Acknowledgement.ACCEPT;
                }
                tenant.set(confirmed);
                return Acknowledgement.PROOF;
            });
            return tenant.get();
        });
        Thread.ofVirtual().start(capture);
        try {
            return capture.get(8, TimeUnit.SECONDS);
        } catch (ExecutionException | TimeoutException unavailable) {
            return "";
        } finally {
            capture.cancel(true);
        }
    }

    private void socket(String application, String secret, Transport transport, BooleanSupplier active,
            Function<JsonNode, Acknowledgement> eventHandler) throws IOException, InterruptedException {
        if (!EastImProtocol.pathId(application) || secret.isBlank()) {
            throw new IOException("IM_LARK_STREAM_BAD_CONFIG");
        }
        var response = transport.exchange("POST", URI.create(origin + "/callback/ws/endpoint"),
                Map.of("Content-Type", "application/json", "Locale", "zh"),
                JSON.writeValueAsBytes(Map.of("AppID", application, "AppSecret", secret)));
        JsonNode bootstrap = JSON.readTree(response.body());
        if (!EastImProtocol.success(response.status()) || bootstrap.path("code").asInt(-1) != 0) {
            throw new IOException("IM_LARK_STREAM_BOOTSTRAP_REJECTED");
        }
        JsonNode data = bootstrap.path("data");
        URI endpoint = streamEndpoint(value(data, "URL"));
        int service = Integer.parseInt(EastImProtocol.queryValue(endpoint, "service_id"));
        if (service <= 0) {
            throw new IOException("IM_LARK_STREAM_INVALID_SERVICE");
        }
        var inbox = new EastSocketInbox(LarkSocketFrame.LIMIT, true);
        WebSocket socket = transport.socket(endpoint, inbox);
        try {
            runSocket(active, eventHandler, data.path("ClientConfig"), inbox, socket, service);
        } finally {
            socket.abort();
        }
    }

    private URI streamEndpoint(String raw) throws IOException {
        if (raw.length() > 4096) {
            throw new IOException("IM_LARK_STREAM_INVALID_ENDPOINT");
        }
        URI target = URI.create(raw);
        String domain = "feishu".equals(id) ? "\\.feishu\\.cn" : "\\.larksuite\\.com";
        String host = target.getHost();
        if (!"wss".equals(target.getScheme()) || host == null || target.getUserInfo() != null
                || target.getFragment() != null || target.getPort() != -1 && target.getPort() != 443
                || !"/ws/v2".equals(target.getRawPath())
                || !Pattern.matches("msg-frontier(?:-[a-z0-9-]+)?" + domain, host)) {
            throw new IOException("IM_LARK_STREAM_INVALID_ENDPOINT");
        }
        return target;
    }

    private void runSocket(BooleanSupplier active, Function<JsonNode, Acknowledgement> eventHandler,
            JsonNode clientConfig, EastSocketInbox inbox, WebSocket socket, int service)
            throws IOException, InterruptedException {
        byte[] ping = LarkSocketFrame.ping(service);
        EastSocketInbox.sent(socket.sendBinary(ByteBuffer.wrap(ping), true));
        long lastPing = System.nanoTime();
        Duration interval = pingInterval(clientConfig, Duration.ofMinutes(2));
        LarkSocketFrame.Fragments fragments = new LarkSocketFrame.Fragments();
        while (active.getAsBoolean() && !inbox.isClosed()) {
            byte[] raw = inbox.poll(socket, SOCKET_POLL);
            long now = System.nanoTime();
            if (now - inbox.activity() > interval.multipliedBy(2).plusSeconds(15).toNanos()) {
                throw new IOException("IM_LARK_STREAM_TIMED_OUT");
            }
            if (now - lastPing >= interval.toNanos()) {
                EastSocketInbox.sent(socket.sendBinary(ByteBuffer.wrap(ping), true));
                lastPing = now;
            }
            if (raw == null) {
                continue;
            }
            LarkSocketFrame frame = LarkSocketFrame.decode(raw);
            if (frame.service() != service) {
                throw new IOException("IM_LARK_STREAM_INVALID_SERVICE");
            }
            String type = frame.headers().get("type");
            if (frame.method() == 0 && "pong".equals(type) && frame.payload().length > 0) {
                interval = pingInterval(JSON.readTree(frame.payload()), interval);
            } else if (frame.method() == 1 && "event".equals(type)) {
                byte[] payload = fragments.accept(frame, now);
                if (payload != null && acknowledge(active, eventHandler, socket, frame, payload)) {
                    return;
                }
            }
        }
    }

    private static boolean acknowledge(BooleanSupplier active, Function<JsonNode, Acknowledgement> eventHandler,
            WebSocket socket, LarkSocketFrame frame, byte[] payload) throws IOException, InterruptedException {
        long started = System.nanoTime();
        Acknowledgement action;
        try {
            action = eventHandler.apply(JSON.readTree(payload));
        } catch (JacksonException invalid) {
            action = Acknowledgement.RETRY;
        }
        if (!active.getAsBoolean()) {
            return true;
        }
        int response = action == Acknowledgement.ACCEPT ? 200 : 500;
        EastSocketInbox.sent(socket.sendBinary(ByteBuffer.wrap(frame.acknowledge(response, started)), true));
        if (action == Acknowledgement.RETRY) {
            throw new IOException("IM_LARK_STREAM_INBOX_REJECTED");
        }
        return action == Acknowledgement.PROOF;
    }

    private Acknowledgement dispatch(Config config, Receiver receiver, JsonNode event) {
        JsonNode header = event.path("header");
        if (!config.accountId().equals(value(header, APP_ID))) {
            return Acknowledgement.RETRY;
        }
        if (!config.setting(TENANT_KEY).equals(value(header, TENANT_KEY))) {
            return Acknowledgement.ACCEPT;
        }
        Inbound incoming = message(config, event);
        return incoming == null || LarkDeviceEnrollment.isInstruction(incoming.text()) || receiver.accept(incoming)
                ? Acknowledgement.ACCEPT : Acknowledgement.RETRY;
    }

    // The enrollment transaction commits after capture returns. Keep the proof eligible for redelivery until then.
    private enum Acknowledgement { ACCEPT, RETRY, PROOF }

    private static Duration pingInterval(JsonNode config, Duration fallback) {
        int seconds = config.path("PingInterval").asInt(0);
        return seconds > 0 ? Duration.ofSeconds(Math.min(seconds, 120)) : fallback;
    }

    @Override
    public SendResult send(Config config, JsonNode address, String text, Transport transport) {
        String messageId = value(address, MESSAGE_ID);
        if (!EastImProtocol.pathId(messageId) || text.isBlank() || !hasApplication(config)) {
            return SendResult.rejected(INVALID_TARGET);
        }
        String token;
        try {
            token = tenantToken(config, transport);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return SendResult.retryable(TOKEN_UNAVAILABLE);
        } catch (IOException | JacksonException unavailable) {
            return SendResult.retryable(TOKEN_UNAVAILABLE);
        }
        return reply(address, token, "text", Map.of("text", text), transport);
    }

    @Override
    public AttachmentData download(Config config, Attachment attachment, int maxBytes, Transport transport)
            throws IOException, InterruptedException {
        JsonNode reference = attachment.reference();
        String message = value(reference, MESSAGE_ID);
        String key = value(reference, "key");
        if (!hasApplication(config) || !EastImProtocol.pathId(message) || !EastImProtocol.pathId(key)) {
            throw new InvalidAttachment();
        }
        String token = tenantToken(config, transport);
        String type = attachment.image() ? "image" : "file";
        URI uri = URI.create(origin + "/open-apis/im/v1/messages/" + message + "/resources/" + key + "?type=" + type);
        return ImProviderAttachments.downloaded(transport.download(uri, Map.of("Authorization", "Bearer " + token),
                maxBytes), attachment);
    }

    @Override
    public boolean supportsAttachmentSend(Mode mode) {
        return mode == Mode.WEBHOOK || mode == Mode.STREAM;
    }

    @Override
    public SendResult sendAttachments(Config config, JsonNode address, String text, List<AttachmentData> attachments,
            String deliveryKey, Transport transport) {
        if (!supportsAttachmentSend(config.mode()) || !hasApplication(config)
                || !EastImProtocol.pathId(value(address, MESSAGE_ID)) || attachments.isEmpty()
                || attachments.size() > ImProviderAttachments.MAX_FILES) {
            return SendResult.rejected(INVALID_TARGET);
        }
        boolean images = attachments.stream().allMatch(item -> item.mime().startsWith("image/"));
        if (!images && (attachments.size() != 1 || !text.isBlank())) {
            return SendResult.rejected("IM_PROVIDER_ATTACHMENT_COMBINATION_UNSUPPORTED");
        }
        String token;
        List<String> keys = new ArrayList<>();
        try {
            token = tenantToken(config, transport);
            for (var attachment : attachments) {
                keys.add(upload(attachment, images, token, transport));
            }
        } catch (InvalidAttachment | IllegalArgumentException invalid) {
            return SendResult.rejected("IM_PROVIDER_ATTACHMENT_INVALID");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return SendResult.retryable("IM_PROVIDER_ATTACHMENT_UNAVAILABLE");
        } catch (IOException | JacksonException unavailable) {
            return SendResult.retryable("IM_PROVIDER_ATTACHMENT_UNAVAILABLE");
        }
        if (!images) { return reply(address, token, "file", Map.of("file_key", keys.getFirst()), transport); }
        if (text.isBlank() && keys.size() == 1) {
            return reply(address, token, "image", Map.of("image_key", keys.getFirst()), transport);
        }
        List<List<Map<String, String>>> lines = new ArrayList<>();
        if (!text.isBlank()) { lines.add(List.of(Map.of("tag", "text", "text", text))); }
        keys.forEach(key -> lines.add(List.of(Map.of("tag", "img", "image_key", key))));
        return reply(address, token, "post", Map.of("zh_cn", Map.of("content", lines)), transport);
    }

    private static boolean hasApplication(Config config) {
        return EastImProtocol.pathId(config.accountId()) && !config.secret(APP_SECRET).isBlank();
    }

    private String tenantToken(Config config, Transport transport) throws IOException, InterruptedException {
        var response = transport.exchange("POST", URI.create(origin + "/open-apis/auth/v3/tenant_access_token/internal"),
                JSON_HEADERS, JSON.writeValueAsBytes(Map.of(APP_ID, config.accountId(), APP_SECRET, config.secret(APP_SECRET))));
        JsonNode body = JSON.readTree(response.body());
        String token = value(body, "tenant_access_token");
        if (!EastImProtocol.success(response.status()) || body.path("code").asInt(-1) != 0 || !EastImProtocol.token(token)) {
            throw new IOException(TOKEN_UNAVAILABLE);
        }
        return token;
    }

    private String upload(AttachmentData attachment, boolean image, String token, Transport transport)
            throws IOException, InterruptedException {
        var multipart = new ImProviderMultipart();
        if (image) {
            multipart.field("image_type", "message").file("image", attachment);
        } else {
            multipart.field("file_type", "stream").field("file_name", attachment.filename()).file("file", attachment);
        }
        var headers = new HashMap<>(multipart.headers());
        headers.put("Authorization", "Bearer " + token);
        var response = transport.upload(URI.create(origin + "/open-apis/im/v1/" + (image ? "images" : "files")),
                headers, multipart.bytes());
        if (response.status() == 429 || response.status() >= 500) { throw new IOException("IM_PROVIDER_ATTACHMENT_UNAVAILABLE"); }
        if (!EastImProtocol.success(response.status())) { throw new InvalidAttachment(); }
        JsonNode body = JSON.readTree(response.body());
        String key = value(body.path("data"), image ? "image_key" : "file_key");
        if (body.path("code").asInt(-1) != 0 || !EastImProtocol.pathId(key)) { throw new InvalidAttachment(); }
        return key;
    }

    private SendResult reply(JsonNode address, String token, String type, Map<String, ?> content, Transport transport) {
        try {
            Map<String, Object> payload = Map.of("content", JSON.writeValueAsString(content),
                    "msg_type", type, "reply_in_thread", address.path("reply_in_thread").asBoolean(false));
            var response = transport.send("POST",
                    URI.create(origin + "/open-apis/im/v1/messages/" + value(address, MESSAGE_ID) + "/reply"),
                    Map.of("Content-Type", "application/json", "Authorization", "Bearer " + token),
                    JSON.writeValueAsBytes(payload));
            if (!EastImProtocol.success(response.status())) {
                return EastImProtocol.unexpectedDeliveryStatus(response.status());
            }
            JsonNode body = JSON.readTree(response.body());
            JsonNode code = body.path("code");
            String receipt = value(body.path("data"), MESSAGE_ID);
            if (code.isIntegralNumber() && code.longValue() != 0) {
                return SendResult.rejected(REJECTED);
            }
            return code.isIntegralNumber() && EastImProtocol.pathId(receipt)
                    ? SendResult.accepted(receipt) : SendResult.unknown(NO_RECEIPT);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return SendResult.unknown(NO_RECEIPT);
        } catch (IOException | JacksonException unavailable) {
            return SendResult.unknown(NO_RECEIPT);
        }
    }
}

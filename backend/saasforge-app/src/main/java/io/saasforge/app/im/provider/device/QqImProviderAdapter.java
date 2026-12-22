package io.saasforge.app.im.provider.device;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.spec.EdECPrivateKeySpec;
import java.security.spec.NamedParameterSpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import io.saasforge.app.im.provider.ImProviderAdapter;
import io.saasforge.app.im.provider.ImProviderAttachments;
import io.saasforge.app.im.provider.ImProviderEnrollment;
import tools.jackson.databind.JsonNode;

import static io.saasforge.app.im.provider.device.DeviceImProtocol.JSON;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.JSON_HEADERS;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.JSON_TYPE;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.message;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.nonzeroResultCode;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.opaque;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.parse;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.post;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.string;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.validResultCode;

public final class QqImProviderAdapter implements ImProviderAdapter, ImProviderEnrollment {
    private static final String TOKEN_API = "https://bots.qq.com/app/getAppAccessToken";
    private static final String MESSAGES_API = "https://api.sgroup.qq.com/v2/";
    private static final String ACK = "{\"op\":12}";
    private static final String UNKNOWN = "IM_QQ_NO_RECEIPT";
    private static final String TOKEN_UNAVAILABLE = "IM_QQ_ACCESS_TOKEN_UNAVAILABLE";
    private static final int MAX_CALLBACK_BYTES = 256 * 1024;
    private static final Duration MAX_SKEW = Duration.ofMinutes(5);
    private static final Pattern ACCOUNT_ID = Pattern.compile("[0-9]{1,32}");
    private static final Pattern OPEN_ID = Pattern.compile("[A-Za-z0-9_-]{1,256}");
    private static final Pattern CHALLENGE_TOKEN = Pattern.compile("[A-Za-z0-9_-]{8,128}");
    private static final Pattern SIGNED_TIMESTAMP = Pattern.compile("(?:[0-9]{10}|[0-9]{13})");
    private static final HexFormat HEX = HexFormat.of();
    private final QqDeviceEnrollment enrollment;

    public QqImProviderAdapter() {
        this(Clock.systemUTC());
    }

    QqImProviderAdapter(Clock clock) {
        this.enrollment = new QqDeviceEnrollment(clock);
    }

    @Override
    public String id() { return "qqbot"; }

    @Override
    public Mode mode() { return Mode.STREAM; }

    @Override
    public List<Mode> modes() { return List.of(Mode.WEBHOOK, mode()); }

    @Override
    public List<Field> fields(Mode mode) {
        return List.of(new Field("app_secret", "QQ 机器人 App Secret", true, true));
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
        if (config.mode() != Mode.STREAM || !configured(config)) {
            throw new IllegalArgumentException("IM_QQ_CONFIG_INVALID");
        }
        try {
            QqImGateway.listen(config, transport, receiver);
        } catch (IOException unavailable) {
            throw new IllegalStateException(QqImGateway.UNAVAILABLE);
        }
    }

    @Override
    public Callback webhook(Config config, Webhook request) {
        byte[] body = request.body();
        if (config.mode() != Mode.WEBHOOK || !configured(config) || !"POST".equals(request.method()) || body.length > MAX_CALLBACK_BYTES
                || !config.accountId().equals(request.header("X-Bot-Appid"))) {
            return deny();
        }
        JsonNode frame = parse(body);
        JsonNode op = frame.path("op");
        if (!op.isIntegralNumber() || !op.canConvertToInt()) {
            return deny();
        }
        String secret = config.secret("app_secret");
        if (op.asInt() == 13) {
            return challenge(secret, frame.path("d"), request.receivedAt());
        }
        String timestamp = request.header("X-Signature-Timestamp");
        String signature = request.header("X-Signature-Ed25519");
        if (op.asInt() != 0 || !fresh(timestamp, request.receivedAt()) || !verify(secret, timestamp, body, signature)) {
            return deny();
        }
        Inbound event = normalize(string(frame, "t"), frame.path("d"));
        return event == null ? Callback.json(ACK) : new Callback(200, JSON_TYPE, ACK, List.of(event));
    }

    private static Callback challenge(String secret, JsonNode data, Instant receivedAt) {
        String token = string(data, "plain_token");
        String timestamp = string(data, "event_ts");
        // QQ challenge signatures use the same key as dispatch. Only sign the provider's token format.
        if (!CHALLENGE_TOKEN.matcher(token).matches() || !fresh(timestamp, receivedAt)) {
            return deny();
        }
        byte[] signature = sign(secret, timestamp, token.getBytes(StandardCharsets.UTF_8));
        return Callback.json(JSON.writeValueAsString(Map.of("plain_token", token, "signature", HEX.formatHex(signature))));
    }

    private static Callback deny() {
        return new Callback(403, JSON_TYPE, "{}", List.of());
    }

    private static boolean fresh(String timestamp, Instant receivedAt) {
        if (receivedAt == null || !SIGNED_TIMESTAMP.matcher(timestamp).matches()) {
            return false;
        }
        long value = Long.parseLong(timestamp);
        var signedAt = timestamp.length() == 13 ? Instant.ofEpochMilli(value) : Instant.ofEpochSecond(value);
        return Duration.between(signedAt, receivedAt).abs().compareTo(MAX_SKEW) <= 0;
    }

    private static boolean verify(String secret, String timestamp, byte[] body, String signature) {
        if (signature.length() != 128) {
            return false;
        }
        try {
            // RFC 8032 Ed25519 produces a deterministic signature for these exact bytes.
            return MessageDigest.isEqual(sign(secret, timestamp, body), HEX.parseHex(signature));
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private static byte[] sign(String secret, String timestamp, byte[] body) {
        byte[] raw = secret.getBytes(StandardCharsets.UTF_8);
        byte[] seed = new byte[32];
        for (int index = 0; index < seed.length; index++) {
            seed[index] = raw[index % raw.length];
        }
        try {
            var key = KeyFactory.getInstance("Ed25519").generatePrivate(new EdECPrivateKeySpec(NamedParameterSpec.ED25519, seed));
            var signature = Signature.getInstance("Ed25519");
            signature.initSign(key);
            signature.update(timestamp.getBytes(StandardCharsets.UTF_8));
            signature.update(body);
            return signature.sign();
        } catch (GeneralSecurityException unavailable) {
            throw new IllegalStateException("IM_QQ_SIGNATURE_UNAVAILABLE");
        } finally {
            Arrays.fill(raw, (byte) 0);
            Arrays.fill(seed, (byte) 0);
        }
    }

    static Inbound normalize(String type, JsonNode data) {
        if (!"C2C_MESSAGE_CREATE".equals(type) && !"GROUP_AT_MESSAGE_CREATE".equals(type)) {
            return null;
        }
        boolean group = "GROUP_AT_MESSAGE_CREATE".equals(type);
        String sender = string(data.path("author"), group ? "member_openid" : "user_openid");
        String chat = group ? string(data, "group_openid") : sender;
        String messageId = string(data, "id");
        String text = string(data, "content").strip();
        if (!OPEN_ID.matcher(sender).matches() || !OPEN_ID.matcher(chat).matches() || !opaque(messageId, 256)
                || text.length() > 32_000) { return null; }
        var files = new ArrayList<Attachment>();
        for (var file : data.path("attachments")) {
            String link = string(file, "url");
            if (link.startsWith("//")) { link = "https:" + link; }
            String mime = string(file, "content_type");
            long size = file.path("size").asLong(-1);
            try {
                var url = ImProviderAttachments.trustedUrl(link, QqImProviderAdapter::mediaHost);
                if (files.size() == ImProviderAttachments.MAX_FILES) { return null; }
                files.add(new Attachment(JSON.createObjectNode().put("url", url.toString()),
                        ImProviderAttachments.filename(string(file, "filename"), "file"), mime, size, mime.startsWith("image/")));
            } catch (InvalidAttachment invalid) {
                return null;
            }
        }
        if (text.isBlank() && files.isEmpty()) { return null; }
        return new Inbound(sender, chat, messageId, group ? chat : null, text,
                JSON.createObjectNode().put("kind", group ? "GROUP" : "PRIVATE").put("recipient", chat).put("messageId", messageId),
                files);
    }

    @Override
    public AttachmentData download(Config config, Attachment attachment, int maxBytes, Transport transport)
            throws IOException, InterruptedException {
        if (!configured(config)) { throw new InvalidAttachment(); }
        var url = ImProviderAttachments.trustedUrl(string(attachment.reference(), "url"), QqImProviderAdapter::mediaHost);
        return ImProviderAttachments.downloaded(transport.download(url, Map.of(), maxBytes), attachment);
    }

    private static boolean mediaHost(String host) {
        return List.of("multimedia.nt.qq.com.cn", "multimedia.nt.qq.com", "c2cpicdw.qpic.cn",
                "gchat.qpic.cn", "gchatpic.qpic.cn").contains(host);
    }

    private static boolean configured(Config config) {
        return (config.mode() == Mode.WEBHOOK || config.mode() == Mode.STREAM) && accountId(config.accountId())
                && opaque(config.secret("app_secret"), 4096);
    }

    static boolean accountId(String id) {
        return id != null && ACCOUNT_ID.matcher(id).matches();
    }

    @Override
    public SendResult send(Config config, JsonNode address, String text, Transport transport) {
        return send(config, address, text, null, transport);
    }

    @Override
    public SendResult send(Config config, JsonNode address, String text, String deliveryKey, Transport transport) {
        String recipient = string(address, "recipient");
        String kind = string(address, "kind");
        String messageId = string(address, "messageId");
        if (!configured(config) || !OPEN_ID.matcher(recipient).matches() || !opaque(messageId, 256) || !message(text, 32_000)
                || !("PRIVATE".equals(kind) || "GROUP".equals(kind))) {
            return SendResult.rejected("IM_QQ_TARGET_OR_MESSAGE_INVALID");
        }
        final String token;
        try {
            token = accessToken(config, transport);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return SendResult.retryable("IM_QQ_SEND_NOT_STARTED");
        } catch (IOException unavailable) {
            return SendResult.retryable(TOKEN_UNAVAILABLE);
        }
        String target = "GROUP".equals(kind) ? "groups" : "users";
        try {
            var result = DeviceImProtocol.send(transport, MESSAGES_API + target + "/" + recipient + "/messages",
                    Map.of("Content-Type", JSON_TYPE, "Accept", JSON_TYPE, "Authorization", "QQBot " + token),
                    Map.of("msg_type", 0, "content", text, "msg_id", messageId, "msg_seq", sequence(deliveryKey)));
            return classify(result);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return SendResult.unknown(UNKNOWN);
        } catch (IOException unavailable) {
            return SendResult.unknown(UNKNOWN);
        }
    }

    static String accessToken(Config config, Transport transport) throws IOException, InterruptedException {
        var response = post(transport, TOKEN_API, JSON_HEADERS,
                Map.of("appId", config.accountId(), "clientSecret", config.secret("app_secret")));
        JsonNode result = parse(response.body());
        String token = string(result, "access_token");
        if (response.status() != 200 || !opaque(token, 4096) || !expiry(result.path("expires_in"))) {
            throw new IOException(TOKEN_UNAVAILABLE);
        }
        return token;
    }

    private static int sequence(String deliveryKey) {
        if (deliveryKey == null || deliveryKey.isBlank()) {
            return 1;
        }
        int key = UUID.nameUUIDFromBytes(deliveryKey.getBytes(StandardCharsets.UTF_8)).hashCode();
        return Math.max(1, key & Integer.MAX_VALUE);
    }

    private static boolean expiry(JsonNode value) {
        String raw = value.isTextual() || value.isIntegralNumber() ? value.asString() : "";
        return raw.matches("[1-9][0-9]{0,9}");
    }

    private static SendResult classify(Transport.Response response) {
        JsonNode data = parse(response.body());
        String receipt = string(data, "id");
        if (!data.isObject() || !validResultCode(data, "code")) {
            return SendResult.unknown(UNKNOWN);
        }
        if (response.status() >= 200 && response.status() < 300 && !nonzeroResultCode(data, "code") && opaque(receipt, 512)) {
            return SendResult.accepted(receipt);
        }
        if (receipt.isEmpty() && nonzeroResultCode(data, "code")) {
            if (response.status() == 429 || data.path("code").asInt() == 22009) {
                return SendResult.retryable("IM_QQ_RATE_LIMITED");
            }
            if (response.status() >= 200 && response.status() < 300 || List.of(400, 401, 403, 404).contains(response.status())) {
                return SendResult.rejected("IM_QQ_PROVIDER_REJECTED");
            }
        }
        return SendResult.unknown(UNKNOWN);
    }
}

package io.saasforge.app.im.provider.device;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HexFormat;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import io.saasforge.app.im.provider.ImProviderAdapter;
import io.saasforge.app.im.provider.ImProviderAttachments;
import io.saasforge.app.im.provider.ImProviderEnrollment;
import tools.jackson.databind.JsonNode;

import static io.saasforge.app.im.provider.device.DeviceImProtocol.JSON;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.message;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.nonzeroResultCode;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.opaque;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.parse;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.post;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.string;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.validResultCode;

public final class WechatImProviderAdapter implements ImProviderAdapter, ImProviderEnrollment {
    private static final String ORIGIN = "https://ilinkai.weixin.qq.com";
    private static final String CDN_HOST = "novac2c.cdn.weixin.qq.com";
    private static final String CDN = "https://" + CDN_HOST + "/c2c/";
    private static final String BOT_API = "/ilink/bot/";
    private static final String CONFIG_INVALID = "IM_WECHAT_CONFIG_INVALID";
    private static final String POLL_REJECTED = "IM_WECHAT_POLL_REJECTED";
    private static final String NO_RECEIPT = "IM_WECHAT_NO_RECEIPT";
    private static final String ENROLLMENT_UNAVAILABLE = "IM_WECHAT_ENROLLMENT_UNAVAILABLE";
    private static final Map<String, String> APP_HEADERS = Map.of("iLink-App-Id", "bot", "iLink-App-ClientVersion", "196609",
            "Content-Type", DeviceImProtocol.JSON_TYPE, "Accept", DeviceImProtocol.JSON_TYPE);
    private static final Map<String, String> BASE = Map.of("channel_version", "3.0.1/saasforge-1.0", "bot_agent", "SaaSForge");
    private static final Pattern REGION = Pattern.compile("ilinkai[-a-z0-9]{0,30}\\.weixin\\.qq\\.com");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Duration POLL_TIMEOUT = Duration.ofSeconds(50);
    private static final int CURSOR_LIMIT = 16 * 1024;
    private final Clock clock;

    public WechatImProviderAdapter() {
        this(Clock.systemUTC());
    }

    WechatImProviderAdapter(Clock clock) {
        this.clock = clock;
    }

    @Override
    public String id() { return "wechat"; }

    @Override
    public Mode mode() { return Mode.POLLING; }

    @Override
    public List<Mode> modes() { return List.of(mode()); }

    @Override
    public List<Field> fields(Mode mode) {
        return List.of(new Field("bot_token", "微信 iLink Bot Token", true, true),
                new Field("owner_id", "微信 iLink 用户 ID", false, false),
                new Field("api_origin", "微信 iLink 服务地址", false, false));
    }

    @Override
    public Poll poll(Config config, String cursor, Transport transport) {
        String origin = origin(config);
        String previous = cursor == null ? "" : cursor;
        if (!previous.isEmpty() && !opaque(previous, CURSOR_LIMIT)) {
            throw new IllegalArgumentException(POLL_REJECTED);
        }
        final Transport.Response response;
        try {
            response = transport.exchange("POST", URI.create(origin + BOT_API + "getupdates"), headers(config.secret("bot_token")),
                    JSON.writeValueAsBytes(Map.of("get_updates_buf", previous, "base_info", BASE)), POLL_TIMEOUT);
        } catch (HttpTimeoutException timedOut) {
            return new Poll(previous, List.of());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("IM_WECHAT_POLL_INTERRUPTED");
        } catch (IOException unavailable) {
            throw new IllegalStateException("IM_WECHAT_POLL_UNAVAILABLE");
        }
        var payload = parse(response.body());
        JsonNode events = payload.path("msgs");
        JsonNode next = payload.path("get_updates_buf");
        String updated = string(payload, "get_updates_buf");
        if (response.status() != 200 || !payload.isObject() || !validResultCode(payload, "ret") || !validResultCode(payload, "errcode")
                || nonzeroResultCode(payload, "ret") || nonzeroResultCode(payload, "errcode")
                || (!events.isMissingNode() && !events.isNull() && !events.isArray()) || (!next.isMissingNode() && !next.isTextual())
                || (!updated.isEmpty() && !opaque(updated, CURSOR_LIMIT)) || (!payload.has("ret") && updated.isEmpty() && !events.isArray())) {
            throw new IllegalStateException(POLL_REJECTED);
        }
        var messages = new ArrayList<Inbound>();
        for (JsonNode event : events) {
            Inbound message = inbound(event, config.setting("owner_id"));
            if (message != null) {
                messages.add(message);
            }
        }
        return new Poll(updated.isEmpty() ? previous : updated, messages);
    }

    private static Inbound inbound(JsonNode event, String owner) {
        JsonNode id = event.path("message_id");
        String sender = string(event, "from_user_id");
        String session = string(event, "session_id");
        String context = string(event, "context_token");
        if (!id.isIntegralNumber() || !id.canConvertToLong() || id.asLong() <= 0 || !event.path("message_type").isIntegralNumber()
                || event.path("message_type").asInt() != 1 || !opaque(sender, 256) || !opaque(context, 4096)
                || (!session.isEmpty() && !opaque(session, 256)) || (!owner.isEmpty() && !owner.equals(sender))) {
            return null;
        }
        var text = new ArrayList<String>();
        var files = new ArrayList<Attachment>();
        for (JsonNode item : event.path("item_list")) {
            if (!item.path("type").isIntegralNumber()) { continue; }
            int type = item.path("type").asInt();
            if (type == 1) {
                String itemText = string(item.path("text_item"), "text");
                if (!itemText.isBlank()) { text.add(itemText); }
            } else if (type == 2 || type == 4) {
                boolean image = type == 2;
                var part = item.path(image ? "image_item" : "file_item");
                String key = string(part, "aeskey");
                if (key.isEmpty()) { key = string(part.path("media"), "aes_key"); }
                String query = string(part.path("media"), "encrypt_query_param");
                String fullUrl = string(part.path("media"), "full_url");
                if (!opaque(key, 128) || (!opaque(query, 4096) && !opaque(fullUrl, 8192))
                        || files.size() == ImProviderAttachments.MAX_FILES) { return null; }
                long size = image ? -1 : part.path("len").asLong(-1);
                files.add(new Attachment(JSON.createObjectNode().put("key", key).put("query", query).put("url", fullUrl),
                        ImProviderAttachments.filename(string(part, "file_name"), image ? "image" : "file"), "", size, image));
            }
        }
        String content = String.join("\n", text).strip();
        if (content.length() > 32000 || (content.isBlank() && files.isEmpty())) { return null; }
        return new Inbound(sender, session.isEmpty() ? sender : session, id.asString(), null, content,
                JSON.createObjectNode().put("recipient", sender).put("context_token", context), files);
    }

    @Override
    public AttachmentData download(Config config, Attachment attachment, int maxBytes, Transport transport)
            throws IOException, InterruptedException {
        origin(config);
        var ref = attachment.reference();
        String url = string(ref, "url");
        String query = string(ref, "query");
        if (url.isEmpty() && opaque(query, 4096)) { url = CDN + "download?encrypted_query_param=" + encode(query); }
        var target = ImProviderAttachments.trustedUrl(url, CDN_HOST::equals);
        if (!"/c2c/download".equals(target.getPath())) { throw new InvalidAttachment(); }
        byte[] key = key(string(ref, "key"));
        try {
            var ciphertext = ImProviderAttachments.downloaded(transport.download(target, Map.of(), maxBytes + 16), attachment);
            var bytes = crypt(javax.crypto.Cipher.DECRYPT_MODE, ciphertext.bytes(), key);
            if (bytes.length > maxBytes) { throw new InvalidAttachment(); }
            return new AttachmentData(attachment.filename(), "", bytes);
        } catch (GeneralSecurityException invalid) {
            throw new InvalidAttachment();
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    @Override public boolean supportsAttachmentSend(Mode mode) { return mode == Mode.POLLING; }

    @Override
    public SendResult sendAttachments(Config config, JsonNode address, String text, List<AttachmentData> files,
            String deliveryKey, Transport transport) {
        if (!text.isBlank() || files.size() != 1) {
            return SendResult.rejected("IM_WECHAT_ATTACHMENT_COMBINATION_UNSUPPORTED");
        }
        String endpoint;
        try { endpoint = origin(config); }
        catch (IllegalArgumentException invalid) { return SendResult.rejected(CONFIG_INVALID); }
        String recipient = string(address, "recipient");
        String context = string(address, "context_token");
        String owner = config.setting("owner_id");
        if (!opaque(recipient, 256) || !opaque(context, 4096) || (!owner.isEmpty() && !owner.equals(recipient))) {
            return SendResult.rejected("IM_WECHAT_TARGET_OR_MESSAGE_INVALID");
        }
        var file = files.getFirst();
        boolean image = file.mime().startsWith("image/");
        byte[] key = new byte[16];
        RANDOM.nextBytes(key);
        String hex = HexFormat.of().formatHex(key);
        String fileKey = UUID.randomUUID().toString().replace("-", "");
        String sendId = deliveryKey == null ? UUID.randomUUID().toString()
                : UUID.nameUUIDFromBytes(deliveryKey.getBytes(StandardCharsets.UTF_8)).toString();
        JsonNode item;
        try {
            byte[] clear = file.bytes();
            byte[] encrypted = crypt(javax.crypto.Cipher.ENCRYPT_MODE, clear, key);
            String md5 = HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(clear));
            var reservation = post(transport, endpoint + BOT_API + "getuploadurl", headers(config.secret("bot_token")),
                    Map.of("filekey", fileKey, "media_type", image ? 1 : 3, "to_user_id", recipient, "rawsize", clear.length,
                            "rawfilemd5", md5, "filesize", encrypted.length, "no_need_thumb", true, "aeskey", hex, "base_info", BASE));
            var request = parse(reservation.body());
            if (reservation.status() != 200 || nonzeroResultCode(request, "ret") || nonzeroResultCode(request, "errcode")) {
                return SendResult.retryable("IM_WECHAT_MEDIA_UPLOAD_UNAVAILABLE");
            }
            String raw = string(request, "upload_full_url");
            String uploadParam = string(request, "upload_param");
            if (raw.isEmpty() && opaque(uploadParam, 4096)) {
                raw = CDN + "upload?encrypted_query_param=" + encode(uploadParam) + "&filekey=" + fileKey;
            }
            var url = ImProviderAttachments.trustedUrl(raw, CDN_HOST::equals);
            if (!"/c2c/upload".equals(url.getPath())) { return SendResult.rejected("IM_WECHAT_MEDIA_UPLOAD_TARGET_INVALID"); }
            var uploaded = transport.upload(url, Map.of("Content-Type", "application/octet-stream"), encrypted);
            String readback = uploaded.header("x-encrypted-param");
            if (uploaded.status() != 200 || !opaque(readback, 4096)) {
                return SendResult.retryable("IM_WECHAT_MEDIA_UPLOAD_UNAVAILABLE");
            }
            var media = JSON.createObjectNode().put("encrypt_query_param", readback)
                    .put("aes_key", Base64.getEncoder().encodeToString(hex.getBytes(StandardCharsets.US_ASCII)))
                    .put("encrypt_type", 1);
            var message = JSON.createObjectNode().put("type", image ? 2 : 4);
            var part = message.putObject(image ? "image_item" : "file_item");
            part.set("media", media);
            if (image) { part.put("mid_size", encrypted.length); }
            else { part.put("file_name", file.filename()).put("len", Integer.toString(file.size())); }
            item = message;
        } catch (InvalidAttachment invalid) {
            return SendResult.rejected("IM_WECHAT_MEDIA_UPLOAD_TARGET_INVALID");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return SendResult.retryable("IM_WECHAT_MEDIA_UPLOAD_UNAVAILABLE");
        } catch (IOException | GeneralSecurityException unavailable) {
            return SendResult.retryable("IM_WECHAT_MEDIA_UPLOAD_UNAVAILABLE");
        } finally {
            Arrays.fill(key, (byte) 0);
        }
        var body = Map.of("base_info", BASE, "msg", Map.of("from_user_id", "", "to_user_id", recipient,
                "client_id", sendId, "message_type", 2, "message_state", 2, "context_token", context,
                "item_list", List.of(item)));
        try {
            return classify(DeviceImProtocol.send(transport, endpoint + BOT_API + "sendmessage", headers(config.secret("bot_token")), body), sendId);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException unavailable) {
            return SendResult.unknown(NO_RECEIPT);
        }
        return SendResult.unknown(NO_RECEIPT);
    }

    private static String encode(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }

    private static byte[] key(String raw) throws InvalidAttachment {
        try {
            if (raw.matches("[a-fA-F0-9]{32}")) { return HexFormat.of().parseHex(raw); }
            byte[] decoded = Base64.getDecoder().decode(raw);
            if (decoded.length == 16) { return decoded; }
            if (decoded.length == 32) { return HexFormat.of().parseHex(new String(decoded, StandardCharsets.US_ASCII)); }
        } catch (IllegalArgumentException ignored) { }
        throw new InvalidAttachment();
    }

    private static byte[] crypt(int mode, byte[] input, byte[] key) throws GeneralSecurityException {
        var cipher = javax.crypto.Cipher.getInstance("AES/ECB/PKCS5Padding");
        cipher.init(mode, new javax.crypto.spec.SecretKeySpec(key, "AES"));
        return cipher.doFinal(input);
    }

    @Override
    public SendResult send(Config config, JsonNode address, String text, Transport transport) {
        return send(config, address, text, null, transport);
    }

    @Override
    public SendResult send(Config config, JsonNode address, String text, String deliveryKey, Transport transport) {
        String origin;
        try {
            origin = origin(config);
        } catch (IllegalArgumentException invalid) {
            return SendResult.rejected(CONFIG_INVALID);
        }
        String recipient = string(address, "recipient");
        String context = string(address, "context_token");
        String owner = config.setting("owner_id");
        if (!opaque(recipient, 256) || !opaque(context, 4096) || !message(text, 32_000) || (!owner.isEmpty() && !owner.equals(recipient))) {
            return SendResult.rejected("IM_WECHAT_TARGET_OR_MESSAGE_INVALID");
        }
        String sendId = (deliveryKey == null || deliveryKey.isBlank() ? UUID.randomUUID()
                : UUID.nameUUIDFromBytes(deliveryKey.getBytes(StandardCharsets.UTF_8))).toString();
        var body = Map.of("base_info", BASE, "msg", Map.of("from_user_id", "", "to_user_id", recipient,
                "client_id", sendId, "message_type", 2, "message_state", 2, "context_token", context,
                "item_list", List.of(Map.of("type", 1, "text_item", Map.of("text", text)))));
        try {
            Transport.Response response = DeviceImProtocol.send(transport, origin + BOT_API + "sendmessage", headers(config.secret("bot_token")), body);
            return classify(response, sendId);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return SendResult.unknown(NO_RECEIPT);
        } catch (IOException unavailable) {
            return SendResult.unknown(NO_RECEIPT);
        }
    }

    private static SendResult classify(Transport.Response response, String sendId) {
        JsonNode result = parse(response.body());
        if (response.status() != 200 || !result.isObject() || !validResultCode(result, "ret") || !validResultCode(result, "errcode")) {
            return SendResult.unknown(NO_RECEIPT);
        }
        if (nonzeroResultCode(result, "ret") || nonzeroResultCode(result, "errcode")) {
            return SendResult.rejected("IM_WECHAT_PROVIDER_REJECTED");
        }
        return result.has("ret") ? SendResult.accepted(sendId) : SendResult.unknown(NO_RECEIPT);
    }

    private static String origin(Config config) {
        String owner = config.setting("owner_id");
        if (config.mode() != Mode.POLLING || !opaque(config.accountId(), 256) || !opaque(config.secret("bot_token"), 4096)
                || (!owner.isEmpty() && !opaque(owner, 256))) {
            throw new IllegalArgumentException(CONFIG_INVALID);
        }
        String value = config.setting("api_origin");
        return value.isEmpty() ? ORIGIN : checkedOrigin(value);
    }

    private static String checkedOrigin(String origin) {
        var uri = URI.create(origin);
        if (!"https".equals(uri.getScheme()) || uri.getHost() == null || !REGION.matcher(uri.getHost()).matches()
                || uri.getUserInfo() != null || uri.getPort() != -1 || uri.getRawQuery() != null || uri.getRawFragment() != null
                || !(uri.getRawPath().isEmpty() || "/".equals(uri.getRawPath()))) {
            throw new IllegalArgumentException(CONFIG_INVALID);
        }
        return "https://" + uri.getHost();
    }

    private static Map<String, String> headers(String token) {
        String value = Integer.toUnsignedString(RANDOM.nextInt());
        var headers = new HashMap<>(APP_HEADERS);
        headers.put("X-Wechat-Uin", Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8)));
        headers.put("AuthorizationType", "ilink_bot_token");
        if (!token.isEmpty()) {
            headers.put("Authorization", "Bearer " + token);
        }
        return Map.copyOf(headers);
    }

    @Override
    public Challenge start(Transport transport) {
        JsonNode result = enroll(transport, "POST", ORIGIN + BOT_API + "get_bot_qrcode?bot_type=3", headers(""),
                JSON.writeValueAsBytes(Map.of("local_token_list", List.of())), Duration.ofSeconds(8));
        String device = string(result, "qrcode");
        String link = string(result, "qrcode_img_content");
        Instant now = clock.instant();
        long expiry = result.path("expire_time").isIntegralNumber() ? result.path("expire_time").asLong() : 0;
        long ttl = expiry > 0 ? Math.min(300, expiry - now.getEpochSecond()) : 300;
        if (!opaque(device, 4096) || !DeviceImProtocol.officialQrLink(link, "liteapp.weixin.qq.com", "/q/") || ttl <= 0) {
            throw new IllegalStateException(ENROLLMENT_UNAVAILABLE);
        }
        return new Challenge(link, enrollmentState(device, ORIGIN), now.plusSeconds(ttl));
    }

    @Override
    public Status poll(String state, String pin, Transport transport) {
        JsonNode stored = parse(state);
        String device = string(stored, "device");
        String origin = checkedOrigin(string(stored, "origin"));
        if (!opaque(device, 4096) || (pin != null && !pin.isEmpty() && !pin.matches("[0-9]{4,12}"))) {
            throw new IllegalArgumentException(ENROLLMENT_UNAVAILABLE);
        }
        String query = "?qrcode=" + URLEncoder.encode(device, StandardCharsets.UTF_8);
        if (pin != null && !pin.isEmpty()) {
            query += "&verify_code=" + URLEncoder.encode(pin, StandardCharsets.UTF_8);
        }
        var result = enroll(transport, "GET", origin + BOT_API + "get_qrcode_status" + query,
                APP_HEADERS, new byte[0], Duration.ofSeconds(35));
        return switch (string(result, "status")) {
            case "wait", "scaned" -> progress(Phase.WAIT_SCAN, state);
            case "need_verifycode", "confirmed_but_need_verifycode" -> progress(Phase.WAIT_PIN, state);
            case "expired", "verify_code_blocked", "binded_redirect" -> progress(Phase.EXPIRED, state);
            case "scaned_but_redirect" -> progress(Phase.WAIT_SCAN,
                    enrollmentState(device, checkedOrigin("https://" + string(result, "redirect_host"))));
            case "confirmed" -> completedEnrollment(state, origin, result);
            default -> throw new IllegalStateException(ENROLLMENT_UNAVAILABLE);
        };
    }

    private static Status completedEnrollment(String state, String origin, JsonNode result) {
        String endpoint = string(result, "baseurl");
        String owner = string(result, "ilink_user_id");
        String bot = string(result, "ilink_bot_id");
        String token = string(result, "bot_token");
        if (!opaque(bot, 256) || !opaque(owner, 256) || !opaque(token, 4096)) {
            throw new IllegalStateException(ENROLLMENT_UNAVAILABLE);
        }
        return new Status(Phase.COMPLETE, state, bot,
                Map.of("api_origin", endpoint.isEmpty() ? origin : checkedOrigin(endpoint), "owner_id", owner), Map.of("bot_token", token));
    }

    private static Status progress(Phase phase, String state) {
        return new Status(phase, state, null, Map.of(), Map.of());
    }

    private static String enrollmentState(String device, String origin) {
        return JSON.writeValueAsString(Map.of("device", device, "origin", origin));
    }

    private static JsonNode enroll(Transport transport, String method, String uri, Map<String, String> headers, byte[] body,
            Duration timeout) {
        try {
            Transport.Response response = transport.exchange(method, URI.create(uri), headers, body, timeout);
            JsonNode data = parse(response.body());
            if (response.status() == 200 && data.isObject()) {
                return data;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("IM_WECHAT_ENROLLMENT_INTERRUPTED");
        } catch (IOException unavailable) {
            throw new IllegalStateException(ENROLLMENT_UNAVAILABLE);
        }
        throw new IllegalStateException(ENROLLMENT_UNAVAILABLE);
    }
}

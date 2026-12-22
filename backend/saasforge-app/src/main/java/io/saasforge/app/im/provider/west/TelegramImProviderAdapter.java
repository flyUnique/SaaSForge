package io.saasforge.app.im.provider.west;

import io.saasforge.app.im.provider.ImProviderAdapter;
import io.saasforge.app.im.provider.ImProviderAttachments;
import io.saasforge.app.im.provider.ImProviderMultipart;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static io.saasforge.app.im.provider.west.WestImProtocol.JSON;
import static io.saasforge.app.im.provider.west.WestImProtocol.integer;
import static io.saasforge.app.im.provider.west.WestImProtocol.text;

public final class TelegramImProviderAdapter implements ImProviderAdapter {
    private static final Pattern BOT_TOKEN = Pattern.compile("([1-9][0-9]{0,17}):[A-Za-z0-9_-]{1,256}");
    private static final Pattern WEBHOOK_SECRET = Pattern.compile("[A-Za-z0-9_-]{1,256}");
    private static final Pattern FILE_ID = Pattern.compile("[A-Za-z0-9_-]{1,512}");
    private static final Pattern FILE_PART = Pattern.compile("[A-Za-z0-9_.-]{1,128}");
    private static final Pattern BOT_USERNAME = Pattern.compile("[A-Za-z][A-Za-z0-9_]{4,31}");
    private static final Duration POLL_TIMEOUT = Duration.ofSeconds(35);
    private static final Duration UPDATE_RETENTION = Duration.ofDays(1);
    private static final int POLL_LIMIT = 20;
    private static final Map<String, String> JSON_HEADERS = Map.of("Accept", "application/json", "Content-Type", "application/json");

    private final Clock clock;

    public TelegramImProviderAdapter() { this(Clock.systemUTC()); }

    TelegramImProviderAdapter(Clock clock) { this.clock = clock; }

    @Override public String id() { return "telegram"; }

    @Override public List<Mode> modes() { return List.of(Mode.WEBHOOK, Mode.POLLING); }

    @Override
    public List<Field> fields(Mode mode) {
        return switch (mode) {
            case WEBHOOK -> List.of(new Field("botUsername", "机器人用户名", false, false),
                    new Field("botToken", "机器人令牌", true, true), new Field("webhookSecret", "Webhook 校验令牌", true, true));
            case POLLING -> List.of(new Field("botUsername", "机器人用户名", false, false), new Field("botToken", "机器人令牌", true, true));
            default -> List.of();
        };
    }

    @Override
    public Callback webhook(Config config, Webhook request) {
        byte[] body = request.body();
        String secret = config.secret("webhookSecret");
        if (config.mode() != Mode.WEBHOOK || !validConfig(config) || !"POST".equals(request.method())
                || body.length > WestImProtocol.WEBHOOK_LIMIT || !WEBHOOK_SECRET.matcher(secret).matches()
                || !WestImProtocol.sameSecret(secret, request.header("X-Telegram-Bot-Api-Secret-Token"))) {
            return Callback.deny();
        }
        JsonNode update = WestImProtocol.json(body);
        if (!validUpdateId(integer(update, "update_id"))) {
            return WestImProtocol.response(400);
        }
        Inbound inbound = normalize(config, update);
        return inbound == null ? Callback.ok() : Callback.ok(inbound);
    }

    @Override
    public Poll poll(Config config, String cursor, Transport transport) {
        if (config.mode() != Mode.POLLING || !validConfig(config)) {
            throw new IllegalStateException("IM_TELEGRAM_POLL_CONFIGURATION_INVALID");
        }
        long now = clock.instant().getEpochSecond();
        long offset = pollOffset(cursor, now);
        var request = JSON.createObjectNode().put("offset", offset).put("timeout", 25).put("limit", POLL_LIMIT);
        request.putArray("allowed_updates").add("message");
        try {
            var response = transport.exchange("POST", endpoint(config, "getUpdates"), JSON_HEADERS,
                    JSON.writeValueAsBytes(request), POLL_TIMEOUT);
            JsonNode body = WestImProtocol.json(response.body());
            JsonNode updates = body.path("result");
            if (response.status() != 200 || !isOk(body) || !updates.isArray() || updates.size() > POLL_LIMIT) {
                throw new IllegalStateException("IM_TELEGRAM_POLL_UNAVAILABLE");
            }
            var ordered = new ArrayList<JsonNode>();
            updates.forEach(ordered::add);
            ordered.sort(Comparator.comparingLong(update -> integer(update, "update_id")));
            List<Inbound> messages = new ArrayList<>();
            long nextOffset = offset;
            for (JsonNode update : ordered) {
                long id = integer(update, "update_id");
                if (!validUpdateId(id)) {
                    throw new IllegalStateException("IM_TELEGRAM_POLL_UNAVAILABLE");
                }
                if (id >= nextOffset) {
                    Inbound inbound = normalize(config, update);
                    if (inbound != null) {
                        messages.add(inbound);
                    }
                    nextOffset = id + 1;
                }
            }
            String nextCursor = nextOffset > offset ? nextOffset + ":" + clock.instant().getEpochSecond() : offset == 0 ? null : cursor;
            return new Poll(nextCursor, messages);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("IM_TELEGRAM_POLL_INTERRUPTED");
        } catch (IOException exception) {
            throw new IllegalStateException("IM_TELEGRAM_POLL_UNAVAILABLE");
        }
    }

    @Override
    public SendResult send(Config config, JsonNode address, String message, Transport transport) {
        long chat = integer(address, "chat_id");
        long thread = integer(address, "message_thread_id");
        if (!validConfig(config) || !modes().contains(config.mode()) || !config.accountId().equals(text(address, "bot_id"))
                || chat == 0 || (address.has("message_thread_id") && thread <= 0) || !WestImProtocol.validText(message, 4096)) {
            return SendResult.rejected("IM_TELEGRAM_INVALID_DELIVERY");
        }
        var payload = JSON.createObjectNode().put("chat_id", chat).put("text", message);
        payload.putObject("link_preview_options").put("is_disabled", true);
        if (thread > 0) {
            payload.put("message_thread_id", thread);
        }
        try {
            var response = transport.send("POST", endpoint(config, "sendMessage"), JSON_HEADERS, JSON.writeValueAsBytes(payload));
            JsonNode result = WestImProtocol.json(response.body());
            JsonNode receipt = result.path("result");
            long id = integer(receipt, "message_id");
            long receiptThread = integer(receipt, "message_thread_id");
            if (response.status() == 200 && isOk(result) && integer(result, "error_code") == 0 && id > 0
                    && integer(receipt.path("chat"), "id") == chat && (thread == 0 || receiptThread == thread)) {
                return SendResult.accepted(Long.toString(id));
            }
            if (result.path("ok").isBoolean() && !isOk(result) && integer(result, "error_code") == response.status()) {
                return switch (response.status()) {
                    case 400, 401, 403, 404 -> SendResult.rejected("IM_TELEGRAM_REJECTED");
                    case 429 -> SendResult.retryable("IM_TELEGRAM_RATE_LIMITED");
                    default -> SendResult.unknown("IM_TELEGRAM_RESPONSE_UNCONFIRMED");
                };
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        } catch (IOException exception) {
            return SendResult.unknown("IM_TELEGRAM_RESPONSE_UNCONFIRMED");
        }
        return SendResult.unknown("IM_TELEGRAM_RESPONSE_UNCONFIRMED");
    }

    @Override public boolean supportsAttachmentSend(Mode mode) { return modes().contains(mode); }

    @Override
    public AttachmentData download(Config config, Attachment attachment, int maxBytes, Transport transport)
            throws IOException, InterruptedException {
        String id = text(attachment.reference(), "file_id");
        if (!validConfig(config) || !FILE_ID.matcher(id).matches() || maxBytes < 1) { throw new InvalidAttachment(); }
        var response = transport.exchange("POST", endpoint(config, "getFile"), JSON_HEADERS,
                JSON.writeValueAsBytes(Map.of("file_id", id)));
        var parsed = WestImProtocol.json(response.body());
        if (response.status() == 429 || response.status() >= 500) { throw new IOException("IM_TELEGRAM_FILE_UNAVAILABLE"); }
        var result = parsed.path("result");
        String path = text(result, "file_path");
        long size = integer(result, "file_size");
        if (response.status() != 200 || !isOk(parsed) || !id.equals(text(result, "file_id")) || size > maxBytes
                || path.isBlank() || path.length() > 512 || java.util.Arrays.stream(path.split("/", -1)).anyMatch(
                        item -> ".".equals(item) || "..".equals(item) || !FILE_PART.matcher(item).matches())) {
            throw new InvalidAttachment();
        }
        var reply = transport.download(URI.create("https://api.telegram.org/file/bot" + config.secret("botToken")
                + "/" + path), Map.of(), maxBytes);
        if (size > 0 && reply.size() != size) { throw new InvalidAttachment(); }
        return ImProviderAttachments.downloaded(reply, attachment);
    }

    @Override
    public SendResult sendAttachments(Config config, JsonNode address, String caption, List<AttachmentData> files,
            String deliveryKey, Transport transport) {
        long chat = integer(address, "chat_id");
        long thread = integer(address, "message_thread_id");
        if (!validConfig(config) || !config.accountId().equals(text(address, "bot_id")) || chat == 0
                || (address.has("message_thread_id") && thread <= 0) || caption.length() > 1024
                || files.isEmpty() || files.size() > ImProviderAttachments.MAX_FILES) {
            return SendResult.rejected("IM_TELEGRAM_INVALID_DELIVERY");
        }
        var payload = new ImProviderMultipart().field("chat_id", Long.toString(chat));
        if (thread > 0) { payload.field("message_thread_id", Long.toString(thread)); }
        String endpoint;
        if (files.size() == 1) {
            var file = files.getFirst();
            boolean photo = List.of("image/jpeg", "image/png").contains(file.mime());
            endpoint = photo ? "sendPhoto" : "sendDocument";
            payload.file(photo ? "photo" : "document", file);
            if (!caption.isBlank()) { payload.field("caption", caption); }
        } else {
            endpoint = "sendMediaGroup";
            var media = JSON.createArrayNode();
            for (int index = 0; index < files.size(); index++) {
                String key = "file" + index;
                payload.file(key, files.get(index));
                var item = media.addObject().put("type", "document").put("media", "attach://" + key);
                if (index == 0 && !caption.isBlank()) { item.put("caption", caption); }
            }
            payload.field("media", media.toString());
        }
        try {
            var response = transport.sendUpload(endpoint(config, endpoint), payload.headers(), payload.bytes());
            var body = WestImProtocol.json(response.body());
            var value = body.path("result");
            if (response.status() == 200 && isOk(body)) {
                if (files.size() == 1 && confirmsMedia(value, chat, thread)) {
                    return SendResult.accepted(Long.toString(integer(value, "message_id")));
                }
                if (files.size() > 1 && value.isArray() && value.size() == files.size()
                        && value.valueStream().allMatch(item -> confirmsMedia(item, chat, thread))) {
                    return SendResult.accepted(Long.toString(integer(value.get(0), "message_id")));
                }
            }
            if (!isOk(body) && body.path("ok").isBoolean() && integer(body, "error_code") == response.status()) {
                if (response.status() == 429) { return SendResult.retryable("IM_TELEGRAM_RATE_LIMITED"); }
                if (List.of(400, 401, 403, 404).contains(response.status())) {
                    return SendResult.rejected("IM_TELEGRAM_REJECTED");
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException unavailable) {
            return SendResult.unknown("IM_TELEGRAM_RESPONSE_UNCONFIRMED");
        }
        return SendResult.unknown("IM_TELEGRAM_RESPONSE_UNCONFIRMED");
    }

    private static boolean confirmsMedia(JsonNode receipt, long chat, long thread) {
        return integer(receipt, "message_id") > 0 && integer(receipt.path("chat"), "id") == chat
                && (thread == 0 || integer(receipt, "message_thread_id") == thread);
    }

    private static boolean validConfig(Config config) {
        var token = BOT_TOKEN.matcher(config.secret("botToken"));
        String username = username(config);
        return token.matches() && token.group(1).equals(config.accountId())
                && (username.isEmpty() || BOT_USERNAME.matcher(username).matches());
    }

    private static String username(Config config) {
        String username = config.setting("botUsername");
        return username.startsWith("@") ? username.substring(1) : username;
    }

    private static URI endpoint(Config config, String method) {
        return URI.create("https://api.telegram.org/bot" + config.secret("botToken") + "/" + method);
    }

    private static boolean isOk(JsonNode body) {
        JsonNode ok = body.path("ok");
        return ok.isBoolean() && ok.asBoolean();
    }

    private static boolean validUpdateId(long id) { return id > 0 && id < Long.MAX_VALUE; }

    private static long pollOffset(String cursor, long now) {
        if (cursor == null || cursor.isEmpty()) {
            return 0;
        }
        String[] components = cursor.split(":", -1);
        if (components.length != 2) {
            throw new IllegalStateException("IM_TELEGRAM_POLL_CURSOR_INVALID");
        }
        long offset = integer(components[0]);
        long epoch = integer(components[1]);
        if (offset <= 0 || epoch <= 0) {
            throw new IllegalStateException("IM_TELEGRAM_POLL_CURSOR_INVALID");
        }
        // Telegram retains updates for one day and can choose a new update ID after one week of silence.
        return now - epoch >= UPDATE_RETENTION.toSeconds() ? 0 : offset;
    }

    private static Inbound normalize(Config config, JsonNode update) {
        JsonNode wire = update.path("message");
        JsonNode from = wire.path("from");
        JsonNode chat = wire.path("chat");
        long userId = integer(from, "id");
        long chatId = integer(chat, "id");
        if (integer(wire, "message_id") <= 0 || userId <= 0 || userId == integer(config.accountId())
                || !from.path("is_bot").isBoolean() || from.path("is_bot").asBoolean() || wire.hasNonNull("sender_chat")) {
            return null;
        }
        String chatType = text(chat, "type");
        boolean direct = "private".equals(chatType) && chatId == userId;
        boolean group = ("group".equals(chatType) || "supergroup".equals(chatType)) && chatId < 0;
        if (!direct && !group) {
            return null;
        }
        String message = text(wire, "text");
        JsonNode entities = wire.path("entities");
        if (message.isEmpty()) {
            message = text(wire, "caption");
            entities = wire.path("caption_entities");
        }
        String mentionStripped = stripMention(message, entities, username(config));
        long repliedTo = integer(wire.path("reply_to_message").path("from"), "id");
        if (group && mentionStripped == null && repliedTo != integer(config.accountId())) {
            return null;
        }
        String normalizedText = (mentionStripped == null ? message : mentionStripped).strip();
        var attachment = incomingAttachment(wire);
        if (normalizedText.length() > 8192 || (normalizedText.isBlank() && attachment == null)) { return null; }
        long thread = wire.path("is_topic_message").asBoolean(false) ? integer(wire, "message_thread_id") : 0;
        String conversation = Long.toString(chatId);
        var address = JSON.createObjectNode().put("bot_id", config.accountId()).put("chat_id", chatId);
        if (thread > 0) {
            conversation += ":" + thread;
            address.put("message_thread_id", thread);
        }
        return new Inbound(Long.toString(userId), conversation, Long.toString(integer(update, "update_id")),
                group ? Long.toString(chatId) : null, normalizedText, address, attachment == null ? List.of() : List.of(attachment));
    }

    private static Attachment incomingAttachment(JsonNode message) {
        JsonNode document = message.path("document");
        JsonNode photos = message.path("photo");
        boolean photo = photos.isArray() && !photos.isEmpty() && !document.isObject();
        var item = photo ? photos.get(photos.size() - 1) : document;
        if (!item.isObject()) { return null; }
        String id = text(item, "file_id");
        if (!FILE_ID.matcher(id).matches()) { return null; }
        String mime = photo ? "image/jpeg" : text(item, "mime_type");
        boolean image = photo || mime.startsWith("image/");
        String filename = photo ? "telegram-photo.jpg" : ImProviderAttachments.filename(text(item, "file_name"), "file");
        return new Attachment(JSON.createObjectNode().put("file_id", id), filename, mime,
                integer(item, "file_size"), image);
    }

    private static String stripMention(String message, JsonNode entities, String username) {
        if (username.isEmpty() || !entities.isArray()) {
            return null;
        }
        String mention = "@" + username;
        for (JsonNode entity : entities) {
            long offset = integer(entity, "offset");
            long length = integer(entity, "length");
            if (!entity.path("offset").isIntegralNumber() || offset < 0 || offset > message.length()
                    || length <= 0 || length > message.length() - offset) {
                continue;
            }
            int start = (int) offset;
            int end = start + (int) length;
            String value = message.substring(start, end);
            String type = text(entity, "type");
            if ("mention".equals(type) && mention.equalsIgnoreCase(value)) {
                return message.substring(0, start) + message.substring(end);
            }
            if ("bot_command".equals(type) && value.startsWith("/") && value.length() > mention.length()
                    && value.regionMatches(true, value.length() - mention.length(), mention, 0, mention.length())) {
                return message.substring(0, end - mention.length()) + message.substring(end);
            }
        }
        return null;
    }
}

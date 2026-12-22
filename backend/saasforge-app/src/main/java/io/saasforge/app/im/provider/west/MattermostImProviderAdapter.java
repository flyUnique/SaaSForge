package io.saasforge.app.im.provider.west;

import io.saasforge.app.im.provider.ImProviderAdapter;
import io.saasforge.app.im.provider.ImProviderAttachments;
import io.saasforge.app.im.provider.ImProviderMultipart;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import static io.saasforge.app.im.provider.west.WestImProtocol.JSON;
import static io.saasforge.app.im.provider.west.WestImProtocol.integer;
import static io.saasforge.app.im.provider.west.WestImProtocol.text;
import static java.nio.charset.StandardCharsets.UTF_8;

public final class MattermostImProviderAdapter implements ImProviderAdapter {
    private static final Pattern PROVIDER_ID = Pattern.compile("[A-Za-z0-9_-]{2,128}");
    private static final Pattern SERVER_PATH = Pattern.compile("(?:/[A-Za-z0-9._~-]+)*/?");

    @Override public String id() { return "mattermost"; }

    @Override public List<Mode> modes() { return List.of(Mode.WEBHOOK); }

    @Override public boolean supportsAttachmentSend(Mode mode) { return mode == Mode.WEBHOOK; }

    @Override
    public List<Field> fields(Mode mode) {
        return mode == Mode.WEBHOOK ? List.of(new Field("serverUrl", "Mattermost HTTPS 地址", false, true),
                new Field("botUserId", "机器人用户 ID", false, true), new Field("triggerWord", "触发词", false, false),
                new Field("botToken", "机器人令牌", true, true), new Field("webhookToken", "Webhook 校验令牌", true, true)) : List.of();
    }

    @Override
    public Callback webhook(Config config, Webhook request) {
        byte[] body = request.body();
        URI endpoint = createPostEndpoint(config.setting("serverUrl"));
        if (!validIdentity(config) || endpoint == null || !"POST".equals(request.method())
                || body.length > WestImProtocol.WEBHOOK_LIMIT) {
            return Callback.deny();
        }
        JsonNode event = parseEvent(request.header("Content-Type"), body);
        if (event.isEmpty()) {
            return WestImProtocol.response(400);
        }
        if (!WestImProtocol.sameSecret(config.secret("webhookToken"), text(event, "token"))) {
            return Callback.deny();
        }
        JsonNode timestamp = event.path("timestamp");
        long sentAt = timestamp.isString() ? integer(timestamp.asString()) : integer(event, "timestamp");
        if (!config.accountId().equals(text(event, "team_id"))
                || !WestImProtocol.recent(sentAt, sentAt > 100_000_000_000L, request.receivedAt())) {
            return WestImProtocol.response(403);
        }
        String user = text(event, "user_id");
        String channel = text(event, "channel_id");
        String post = text(event, "post_id");
        String root = text(event, "root_id");
        if (!PROVIDER_ID.matcher(user).matches() || !PROVIDER_ID.matcher(channel).matches() || !PROVIDER_ID.matcher(post).matches()
                || (!root.isEmpty() && !PROVIDER_ID.matcher(root).matches())) {
            return WestImProtocol.response(400);
        }
        String trigger = config.setting("triggerWord");
        if (user.equals(config.setting("botUserId")) || (!trigger.isEmpty() && !trigger.equals(text(event, "trigger_word")))) {
            return Callback.ok();
        }
        String message = stripTrigger(text(event, "text"), trigger);
        List<Attachment> attachments = inboundFiles(event.path("file_ids"), config.accountId(), channel, post);
        if (attachments == null || (message.isEmpty() ? attachments.isEmpty() : !WestImProtocol.validText(message, 8192))) {
            return Callback.ok();
        }
        var address = JSON.createObjectNode().put("team_id", config.accountId()).put("channel_id", channel).put("root_id", root)
                .put("post_endpoint", endpoint.toASCIIString());
        String conversation = root.isEmpty() ? channel : channel + ":" + root;
        return Callback.ok(new Inbound(user, conversation, post, channel, message, address, attachments));
    }

    @Override
    public SendResult send(Config config, JsonNode address, String message, Transport transport) {
        URI endpoint = createPostEndpoint(config.setting("serverUrl"));
        if (!validDestination(config, address, endpoint) || !WestImProtocol.validText(message, 4096)) {
            return SendResult.rejected("IM_MATTERMOST_INVALID_DELIVERY");
        }
        return post(endpoint, config.secret("botToken"), text(address, "channel_id"), text(address, "root_id"),
                message, List.of(), transport);
    }

    @Override
    public AttachmentData download(Config config, Attachment attachment, int maxBytes, Transport transport)
            throws IOException, InterruptedException {
        var source = attachment.reference();
        String id = text(source, "id");
        String post = text(source, "post_id");
        String channel = text(source, "channel_id");
        String token = config.secret("botToken");
        URI endpoint = PROVIDER_ID.matcher(id).matches() ? endpoint(config.setting("serverUrl"), "files/" + id) : null;
        if (!validIdentity(config) || endpoint == null || !WestImProtocol.token(token) || maxBytes <= 0
                || !config.accountId().equals(text(source, "team_id")) || !PROVIDER_ID.matcher(post).matches()
                || !PROVIDER_ID.matcher(channel).matches()) { throw new InvalidAttachment(); }
        var headers = Map.of("Authorization", "Bearer " + token);
        var info = transport.download(URI.create(endpoint + "/info"), headers, 32 * 1024);
        if (info.status() >= 500 || info.status() == 429) { throw new IOException("IM_MATTERMOST_ATTACHMENT_UNAVAILABLE"); }
        JsonNode file = WestImProtocol.json(info.body());
        String metadataChannel = text(file, "channel_id");
        long size = integer(file, "size");
        if (info.status() != 200 || !id.equals(text(file, "id")) || !post.equals(text(file, "post_id"))
                || (!metadataChannel.isEmpty() && !channel.equals(metadataChannel)) || size < 1 || size > maxBytes) {
            throw new InvalidAttachment();
        }
        String filename = ImProviderAttachments.filename(text(file, "name"), attachment.filename());
        var response = transport.download(endpoint, headers, Math.toIntExact(size));
        var verified = ImProviderAttachments.downloaded(response,
                new Attachment(source, filename, text(file, "mime_type"), size, attachment.image()));
        if (verified.size() != size) { throw new InvalidAttachment(); }
        return verified.mime().isEmpty() ? new AttachmentData(filename, text(file, "mime_type"), verified.bytes()) : verified;
    }

    @Override
    public SendResult sendAttachments(Config config, JsonNode address, String message, List<AttachmentData> attachments,
            String deliveryKey, Transport transport) {
        URI post = createPostEndpoint(config.setting("serverUrl"));
        if (!validDestination(config, address, post) || !WestImProtocol.validMediaDelivery(message, attachments)) {
            return SendResult.rejected("IM_MATTERMOST_INVALID_DELIVERY");
        }
        String token = config.secret("botToken");
        String channel = text(address, "channel_id");
        var payload = new ImProviderMultipart().field("channel_id", channel);
        try {
            for (AttachmentData file : attachments) { payload.file("files", file); }
        } catch (IllegalArgumentException invalid) {
            return SendResult.rejected("IM_MATTERMOST_INVALID_DELIVERY");
        }
        Map<String, String> headers = new HashMap<>(payload.headers());
        headers.put("Authorization", "Bearer " + token);
        List<String> ids;
        try {
            var upload = transport.upload(endpoint(config.setting("serverUrl"), "files"), headers, payload.bytes());
            var result = WestImProtocol.json(upload.body());
            if (upload.status() != 201) {
                return integer(result, "status_code") == upload.status() && List.of(400, 401, 403, 404, 413).contains(upload.status())
                        ? SendResult.rejected("IM_MATTERMOST_ATTACHMENT_REJECTED")
                        : SendResult.retryable("IM_MATTERMOST_ATTACHMENT_UNAVAILABLE");
            }
            ids = uploaded(result.path("file_infos"), channel, attachments);
            if (ids.isEmpty()) { return SendResult.retryable("IM_MATTERMOST_ATTACHMENT_UNAVAILABLE"); }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return SendResult.retryable("IM_MATTERMOST_ATTACHMENT_UNAVAILABLE");
        } catch (IOException unavailable) {
            return SendResult.retryable("IM_MATTERMOST_ATTACHMENT_UNAVAILABLE");
        }
        return post(post, token, channel, text(address, "root_id"), message, ids, transport);
    }

    private static List<String> uploaded(JsonNode infos, String channel, List<AttachmentData> attachments) {
        if (!infos.isArray() || infos.size() != attachments.size()) { return List.of(); }
        var ids = new ArrayList<String>();
        for (int index = 0; index < infos.size(); index++) {
            var info = infos.get(index);
            String id = text(info, "id");
            String uploadedChannel = text(info, "channel_id");
            if (!PROVIDER_ID.matcher(id).matches() || ids.contains(id) || !text(info, "post_id").isEmpty()
                    || (!uploadedChannel.isEmpty() && !channel.equals(uploadedChannel))
                    || integer(info, "size") != attachments.get(index).size()) { return List.of(); }
            ids.add(id);
        }
        return List.copyOf(ids);
    }

    private static SendResult post(URI endpoint, String botToken, String channel, String root, String message,
            List<String> files, Transport transport) {
        var payload = JSON.createObjectNode().put("channel_id", channel).put("message", message);
        if (!root.isEmpty()) {
            payload.put("root_id", root);
        }
        if (!files.isEmpty()) {
            var array = payload.putArray("file_ids");
            files.forEach(array::add);
        }
        try {
            var response = transport.send("POST", endpoint, WestImProtocol.jsonHeaders(botToken), JSON.writeValueAsBytes(payload));
            if (response.status() == 429) {
                return SendResult.retryable("IM_MATTERMOST_RATE_LIMITED");
            }
            JsonNode result = WestImProtocol.json(response.body());
            String id = text(result, "id");
            if (response.status() == 201 && integer(result, "status_code") == 0 && PROVIDER_ID.matcher(id).matches()
                    && channel.equals(text(result, "channel_id")) && root.equals(text(result, "root_id"))
                    && (files.isEmpty() || sameFiles(result.path("file_ids"), files))) {
                return SendResult.accepted(id);
            }
            if (integer(result, "status_code") == response.status() && !id.isEmpty() && text(result, "channel_id").isEmpty()) {
                return switch (response.status()) {
                    case 400, 401, 403, 404 -> SendResult.rejected("IM_MATTERMOST_REJECTED");
                    default -> SendResult.unknown("IM_MATTERMOST_RESPONSE_UNCONFIRMED");
                };
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        } catch (IOException exception) {
            return SendResult.unknown("IM_MATTERMOST_RESPONSE_UNCONFIRMED");
        }
        return SendResult.unknown("IM_MATTERMOST_RESPONSE_UNCONFIRMED");
    }

    private static boolean sameFiles(JsonNode returned, List<String> ids) {
        if (!returned.isArray() || returned.size() != ids.size()) { return false; }
        var remaining = new HashSet<>(ids);
        for (var id : returned) {
            if (!id.isString() || !remaining.remove(id.asString())) { return false; }
        }
        return remaining.isEmpty();
    }

    private static List<Attachment> inboundFiles(JsonNode field, String team, String channel, String post) {
        if (field.isNull() || field.isMissingNode() || (field.isString() && field.asString().isEmpty())) { return List.of(); }
        var files = new ArrayList<String>();
        if (field.isString()) { files.addAll(List.of(field.asString().split(",", -1))); }
        else if (field.isArray()) {
            for (JsonNode value : field) {
                if (!value.isString()) { return null; }
                files.add(value.asString());
            }
        } else { return null; }
        if (files.size() > ImProviderAttachments.MAX_FILES || new HashSet<>(files).size() != files.size()
                || files.stream().anyMatch(id -> !PROVIDER_ID.matcher(id).matches())) { return null; }
        return files.stream().map(id -> new Attachment(JSON.createObjectNode().put("id", id).put("team_id", team)
                .put("channel_id", channel).put("post_id", post), "mattermost-" + id, "", -1, false)).toList();
    }

    private static boolean validDestination(Config config, JsonNode address, URI endpoint) {
        String root = text(address, "root_id");
        return validIdentity(config) && endpoint != null && WestImProtocol.token(config.secret("botToken"))
                && config.accountId().equals(text(address, "team_id")) && endpoint.toASCIIString().equals(text(address, "post_endpoint"))
                && PROVIDER_ID.matcher(text(address, "channel_id")).matches()
                && (root.isEmpty() || PROVIDER_ID.matcher(root).matches());
    }

    private static boolean validIdentity(Config config) {
        String trigger = config.setting("triggerWord");
        return config.mode() == Mode.WEBHOOK && config.accountId() != null && PROVIDER_ID.matcher(config.accountId()).matches()
                && PROVIDER_ID.matcher(config.setting("botUserId")).matches() && trigger.length() <= 128
                && trigger.codePoints().noneMatch(codePoint -> Character.isWhitespace(codePoint) || Character.isISOControl(codePoint));
    }

    private static URI createPostEndpoint(String raw) {
        return endpoint(raw, "posts");
    }

    private static URI endpoint(String raw, String path) {
        URI base = raw.length() <= 2048 ? WestImProtocol.uri(raw) : null;
        if (base == null || !"https".equals(base.getScheme()) || base.getHost() == null || base.getRawUserInfo() != null
                || base.getRawQuery() != null || base.getRawFragment() != null || !base.normalize().equals(base)
                || !SERVER_PATH.matcher(base.getRawPath()).matches() || base.getPort() == 0 || base.getPort() > 65535) {
            return null;
        }
        String url = base.toASCIIString();
        return URI.create((url.endsWith("/") ? url.substring(0, url.length() - 1) : url) + "/api/v4/" + path);
    }

    private static JsonNode parseEvent(String contentType, byte[] body) {
        String mediaType = contentType.split(";", 2)[0].strip().toLowerCase(Locale.ROOT);
        if ("application/json".equals(mediaType)) {
            return WestImProtocol.json(body);
        }
        var event = JSON.createObjectNode();
        if (!"application/x-www-form-urlencoded".equals(mediaType)) {
            return event;
        }
        var names = new HashSet<String>();
        try {
            for (String pair : new String(body, UTF_8).split("&")) {
                int separator = pair.indexOf('=');
                if (separator <= 0) {
                    return JSON.createObjectNode();
                }
                String name = URLDecoder.decode(pair.substring(0, separator), UTF_8);
                if (!names.add(name)) {
                    return JSON.createObjectNode();
                }
                event.put(name, URLDecoder.decode(pair.substring(separator + 1), UTF_8));
            }
            return event;
        } catch (IllegalArgumentException exception) {
            return JSON.createObjectNode();
        }
    }

    private static String stripTrigger(String message, String trigger) {
        String stripped = message.strip();
        if (!trigger.isEmpty() && stripped.startsWith(trigger)
                && (stripped.length() == trigger.length() || Character.isWhitespace(stripped.codePointAt(trigger.length())))) {
            return stripped.substring(trigger.length()).strip();
        }
        return stripped;
    }
}

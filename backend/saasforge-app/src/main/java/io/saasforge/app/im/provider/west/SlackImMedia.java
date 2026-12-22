package io.saasforge.app.im.provider.west;

import io.saasforge.app.im.provider.ImProviderAdapter.Attachment;
import io.saasforge.app.im.provider.ImProviderAdapter.AttachmentData;
import io.saasforge.app.im.provider.ImProviderAdapter.InvalidAttachment;
import io.saasforge.app.im.provider.ImProviderAdapter.SendResult;
import io.saasforge.app.im.provider.ImProviderAdapter.Transport;
import io.saasforge.app.im.provider.ImProviderAttachments;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static io.saasforge.app.im.provider.west.WestImProtocol.JSON;
import static io.saasforge.app.im.provider.west.WestImProtocol.integer;
import static io.saasforge.app.im.provider.west.WestImProtocol.text;

final class SlackImMedia {
    private static final URI START = URI.create("https://slack.com/api/files.getUploadURLExternal");
    private static final URI COMPLETE = URI.create("https://slack.com/api/files.completeUploadExternal");
    private static final String INFO = "https://slack.com/api/files.info?file=";
    private static final Pattern FILE_ID = Pattern.compile("F[A-Za-z0-9]{1,63}");
    private static final Set<String> REJECTIONS = Set.of("not_authed", "invalid_auth", "account_inactive", "token_revoked",
            "missing_scope", "channel_not_found", "not_in_channel", "is_archived", "invalid_arguments", "restricted_action",
            "thread_not_found", "invalid_thread_ts", "file_not_found", "file_upload_size_restricted");

    private SlackImMedia() { }

    static List<Attachment> inbound(JsonNode files, String team, String channel) {
        if (files.isMissingNode() || files.isNull()) { return List.of(); }
        if (!files.isArray() || files.size() > ImProviderAttachments.MAX_FILES) { return null; }
        var attachments = new ArrayList<Attachment>();
        var seen = new HashSet<String>();
        for (JsonNode file : files) {
            String id = text(file, "id");
            if (!FILE_ID.matcher(id).matches() || remote(file) || !seen.add(id)) { return null; }
            String mime = text(file, "mimetype");
            long size = integer(file, "size");
            if (size < 0 || size > ImProviderAttachments.MAX_FILE_BYTES) { return null; }
            var reference = JSON.createObjectNode().put("id", id).put("team", team).put("channel", channel);
            attachments.add(new Attachment(reference, ImProviderAttachments.filename(text(file, "name"), "slack-" + id),
                    mime, size == 0 ? -1 : size, mime.startsWith("image/")));
        }
        return List.copyOf(attachments);
    }

    static AttachmentData download(String team, String bearer, Attachment attachment, int limit, Transport transport)
            throws IOException, InterruptedException {
        var reference = attachment.reference();
        String id = text(reference, "id");
        String channel = text(reference, "channel");
        if (limit <= 0 || !team.equals(text(reference, "team")) || !FILE_ID.matcher(id).matches()
                || !channel.matches("[CDG][A-Za-z0-9]{1,63}")) { throw new InvalidAttachment(); }
        Map<String, String> headers = Map.of("Authorization", "Bearer " + bearer);
        var info = transport.download(URI.create(INFO + id), headers, 64 * 1024);
        if (retryable(info.status())) { throw new IOException("IM_SLACK_ATTACHMENT_UNAVAILABLE"); }
        JsonNode metadata = WestImProtocol.json(info.body());
        JsonNode file = metadata.path("file");
        long size = integer(file, "size");
        String location = text(file, "url_private_download");
        if (location.isEmpty()) { location = text(file, "url_private"); }
        URI endpoint = fileEndpoint(location, "/files-pri/");
        if (info.status() != 200 || !ok(metadata) || !id.equals(text(file, "id")) || remote(file)
                || !matchesChannel(file, channel) || endpoint == null || size < 1 || size > limit
                || (attachment.size() > 0 && attachment.size() != size)) { throw new InvalidAttachment(); }
        var response = transport.download(endpoint, headers, Math.toIntExact(size));
        var verified = ImProviderAttachments.downloaded(response, new Attachment(reference,
                ImProviderAttachments.filename(text(file, "name"), attachment.filename()), text(file, "mimetype"),
                size, attachment.image()));
        if (verified.size() != size) { throw new InvalidAttachment(); }
        return verified.mime().isEmpty() ? new AttachmentData(verified.filename(), text(file, "mimetype"), verified.bytes()) : verified;
    }

    static SendResult publish(String bearer, String channel, String thread, String message, List<AttachmentData> data,
            Transport transport) {
        var payload = JSON.createObjectNode().put("channel_id", channel);
        if (!thread.isEmpty()) { payload.put("thread_ts", thread); }
        if (!message.isBlank()) { payload.put("initial_comment", message.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")); }
        var files = payload.putArray("files");
        var ids = new ArrayList<String>();
        try {
            for (AttachmentData file : data) {
                String filename = ImProviderAttachments.filename(file.filename(), "attachment");
                var start = JSON.createObjectNode().put("filename", filename).put("length", file.size());
                var reservation = transport.exchange("POST", START, WestImProtocol.jsonHeaders(bearer), JSON.writeValueAsBytes(start));
                var handle = WestImProtocol.json(reservation.body());
                String id = text(handle, "file_id");
                URI endpoint = fileEndpoint(text(handle, "upload_url"), "/upload/");
                if (denied(reservation.status(), handle)) { return SendResult.rejected("IM_SLACK_ATTACHMENT_REJECTED"); }
                if (reservation.status() != 200 || !ok(handle) || !FILE_ID.matcher(id).matches()
                        || ids.contains(id) || endpoint == null) { return SendResult.retryable("IM_SLACK_ATTACHMENT_UNAVAILABLE"); }
                var uploaded = transport.upload(endpoint, Map.of("Content-Type", "application/octet-stream"), file.bytes());
                if (uploaded.status() != 200) { return SendResult.retryable("IM_SLACK_ATTACHMENT_UNAVAILABLE"); }
                ids.add(id);
                files.addObject().put("id", id).put("title", filename);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return SendResult.retryable("IM_SLACK_ATTACHMENT_UNAVAILABLE");
        } catch (IOException unavailable) {
            return SendResult.retryable("IM_SLACK_ATTACHMENT_UNAVAILABLE");
        }

        try {
            var response = transport.send("POST", COMPLETE, WestImProtocol.jsonHeaders(bearer), JSON.writeValueAsBytes(payload));
            var result = WestImProtocol.json(response.body());
            if (response.status() == 200 && ok(result) && text(result, "error").isEmpty()
                    && matchesIfPresent(result, "channel_id", channel) && matchesIfPresent(result, "thread_ts", thread)
                    && matchesReceipt(result.path("files"), ids, channel)) { return SendResult.accepted(ids.getFirst()); }
            if (response.status() == 429) { return SendResult.retryable("IM_SLACK_RATE_LIMITED"); }
            if (denied(response.status(), result) && result.path("files").isEmpty()) {
                return SendResult.rejected("IM_SLACK_ATTACHMENT_REJECTED");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException unavailable) {
            return SendResult.unknown("IM_SLACK_RESPONSE_UNCONFIRMED");
        }
        return SendResult.unknown("IM_SLACK_RESPONSE_UNCONFIRMED");
    }

    private static boolean ok(JsonNode response) {
        return response.path("ok").isBoolean() && response.path("ok").asBoolean();
    }

    private static boolean denied(int status, JsonNode response) {
        return Set.of(200, 400, 401, 403).contains(status) && response.path("ok").isBoolean()
                && !response.path("ok").asBoolean() && REJECTIONS.contains(text(response, "error"));
    }

    private static boolean retryable(int status) { return status == 429 || status >= 500; }

    private static boolean remote(JsonNode file) {
        return "external".equals(text(file, "mode")) || "remote".equals(text(file, "filetype"))
                || file.path("is_external").asBoolean(false);
    }

    private static URI fileEndpoint(String raw, String pathPrefix) {
        URI endpoint = raw.length() <= 4096 ? WestImProtocol.uri(raw) : null;
        return endpoint != null && "https".equals(endpoint.getScheme()) && "files.slack.com".equals(endpoint.getHost())
                && (endpoint.getPort() == -1 || endpoint.getPort() == 443) && endpoint.getRawUserInfo() == null
                && endpoint.getRawFragment() == null && endpoint.getRawPath().startsWith(pathPrefix)
                && endpoint.normalize().equals(endpoint) ? endpoint : null;
    }

    private static boolean matchesReceipt(JsonNode files, List<String> expected, String channel) {
        if (!files.isArray() || files.size() != expected.size()) { return false; }
        var remaining = new HashSet<>(expected);
        for (var file : files) {
            if (!remaining.remove(text(file, "id")) || !matchesChannel(file, channel)) { return false; }
        }
        return remaining.isEmpty();
    }

    private static boolean matchesIfPresent(JsonNode node, String key, String expected) {
        return !node.hasNonNull(key) || expected.equals(text(node, key));
    }

    private static boolean matchesChannel(JsonNode file, String channel) {
        boolean hasChannels = false;
        for (String key : List.of("channels", "groups", "ims")) {
            JsonNode ids = file.path(key);
            if (ids.isArray() && !ids.isEmpty()) {
                hasChannels = true;
                for (JsonNode id : ids) {
                    if (id.isString() && channel.equals(id.asString())) { return true; }
                }
            }
        }
        for (String type : List.of("public", "private")) {
            JsonNode shares = file.path("shares").path(type);
            if (shares.isObject() && !shares.isEmpty()) {
                hasChannels = true;
                if (shares.hasNonNull(channel)) { return true; }
            }
        }
        // Slack may only return IDs. The authenticated source event retains the original destination.
        return !hasChannels;
    }
}

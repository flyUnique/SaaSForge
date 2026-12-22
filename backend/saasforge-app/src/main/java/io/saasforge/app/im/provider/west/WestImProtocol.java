package io.saasforge.app.im.provider.west;

import io.saasforge.app.im.provider.ImProviderAdapter.Callback;
import io.saasforge.app.im.provider.ImProviderAdapter.AttachmentData;
import io.saasforge.app.im.provider.ImProviderAttachments;
import io.saasforge.common.json.JsonContractSupport;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.URISyntaxException;
import java.security.MessageDigest;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.UTF_8;

final class WestImProtocol {
    static final JsonMapper JSON = JsonContractSupport.strictMapper();
    static final int WEBHOOK_LIMIT = 256 * 1024;
    private static final Duration WEBHOOK_SKEW = Duration.ofMinutes(5);
    private static final Pattern TOKEN = Pattern.compile("[!-~]{1,4096}");

    private WestImProtocol() { }

    static Callback response(int status) {
        return new Callback(status, "application/json", "{}", List.of());
    }

    static JsonNode json(byte[] body) {
        try {
            JsonNode node = JSON.readTree(body);
            return node != null && node.isObject() ? node : JSON.createObjectNode();
        } catch (JacksonException exception) {
            return JSON.createObjectNode();
        }
    }

    static String text(JsonNode node, String key) {
        JsonNode value = node.path(key);
        return value.isString() ? value.asString() : "";
    }

    static long integer(JsonNode node, String key) {
        JsonNode value = node.path(key);
        return value.isIntegralNumber() && value.canConvertToLong() ? value.asLong() : 0;
    }

    static long integer(String value) {
        try {
            long number = Long.parseLong(value);
            return value.equals(Long.toString(number)) ? number : 0;
        } catch (NumberFormatException exception) {
            return 0;
        }
    }

    static boolean recent(long timestamp, boolean milliseconds, Instant now) {
        if (timestamp <= 0) {
            return false;
        }
        try {
            Instant time = milliseconds ? Instant.ofEpochMilli(timestamp) : Instant.ofEpochSecond(timestamp);
            return Duration.between(time, now).abs().compareTo(WEBHOOK_SKEW) <= 0;
        } catch (DateTimeException exception) {
            return false;
        }
    }

    static boolean token(String value) {
        return value != null && TOKEN.matcher(value).matches();
    }

    static boolean sameSecret(String configured, String received) {
        return token(configured) && MessageDigest.isEqual(configured.getBytes(UTF_8), received.getBytes(UTF_8));
    }

    static boolean validText(String value, int maxCharacters) {
        return value != null && !value.isBlank() && value.length() <= 2 * maxCharacters
                && value.codePointCount(0, value.length()) <= maxCharacters && value.indexOf('\0') < 0
                && UTF_8.newEncoder().canEncode(value);
    }

    static boolean validMediaDelivery(String caption, List<AttachmentData> files) {
        return caption != null && (caption.isEmpty() || validText(caption, 4096)) && !files.isEmpty()
                && files.size() <= ImProviderAttachments.MAX_FILES
                && files.stream().allMatch(file -> file.size() > 0 && file.size() <= ImProviderAttachments.MAX_FILE_BYTES)
                && files.stream().mapToLong(AttachmentData::size).sum() <= ImProviderAttachments.MAX_BATCH_BYTES;
    }

    static Map<String, String> jsonHeaders(String bearer) {
        return Map.of("Accept", "application/json", "Content-Type", "application/json", "Authorization", "Bearer " + bearer);
    }

    static URI uri(String raw) {
        try {
            return new URI(raw);
        } catch (URISyntaxException exception) {
            return null;
        }
    }
}

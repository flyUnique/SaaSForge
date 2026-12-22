package io.saasforge.notification.application.http;

import io.saasforge.notification.domain.MessageContentFormat;
import tools.jackson.databind.json.JsonMapper;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/** Version-one wire contract. No credentials, execution identity or variable payload is included. */
public final class NotificationHttpEnvelope {
    private static final JsonMapper JSON = new JsonMapper();
    private NotificationHttpEnvelope() { }

    public static byte[] encode(Long deliveryId, String templateCode, Instant occurredAt, String title,
            String content, MessageContentFormat format) {
        if (deliveryId == null || deliveryId <= 0 || templateCode == null || occurredAt == null || content == null || format == null) {
            throw new IllegalArgumentException("NOTIFICATION_HTTP_CONTENT_INVALID");
        }
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("title", title);
        message.put("content", content);
        message.put("format", format.name());
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("schemaVersion", "1");
        envelope.put("deliveryId", deliveryId.toString());
        envelope.put("templateCode", templateCode);
        envelope.put("occurredAt", occurredAt.toString());
        envelope.put("message", message);
        byte[] bytes = JSON.writeValueAsString(envelope).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > 2 * 1024 * 1024) throw new IllegalArgumentException("NOTIFICATION_HTTP_CONTENT_TOO_LARGE");
        return bytes;
    }
}

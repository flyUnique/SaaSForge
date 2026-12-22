package io.saasforge.app.im.provider;

import io.saasforge.im.port.ImDeliveryPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.WebSocket;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/** A provider authenticates its envelope before exposing a normalized event to SaaSForge. */
public interface ImProviderAdapter {
    String id();
    List<Mode> modes();
    List<Field> fields(Mode mode);

    default Callback webhook(Config config, Webhook request) { return Callback.deny(); }
    default Poll poll(Config config, String cursor, Transport transport) { throw new UnsupportedOperationException(); }
    default void listen(Config config, Transport transport, Receiver receiver) throws InterruptedException {
        throw new UnsupportedOperationException();
    }

    SendResult send(Config config, JsonNode address, String text, Transport transport);

    default SendResult send(Config config, JsonNode address, String text, String deliveryKey, Transport transport) {
        return send(config, address, text, transport);
    }

    default AttachmentData download(Config config, Attachment attachment, int maxBytes, Transport transport)
            throws IOException, InterruptedException {
        throw new InvalidAttachment();
    }

    default SendResult sendAttachments(Config config, JsonNode address, String text, List<AttachmentData> attachments,
            String deliveryKey, Transport transport) {
        return SendResult.rejected("IM_PROVIDER_ATTACHMENT_SEND_UNSUPPORTED");
    }

    default boolean supportsAttachmentSend(Mode mode) { return false; }

    /** Provider references are private metadata and may contain signed URLs or ephemeral keys. */
    record Attachment(JsonNode reference, String filename, String mime, long size, boolean image) {
        public Attachment { reference = reference.deepCopy(); }
        @Override public JsonNode reference() { return reference.deepCopy(); }
        @Override public String toString() { return "ImProviderAttachment[REDACTED]"; }
    }

    record AttachmentData(String filename, String mime, byte[] bytes) {
        public AttachmentData { bytes = bytes.clone(); }
        @Override public byte[] bytes() { return bytes.clone(); }
        public int size() { return bytes.length; }
        @Override public String toString() { return "ImProviderAttachmentData[size=" + bytes.length + "]"; }
    }

    final class InvalidAttachment extends IOException {
        public InvalidAttachment() { super("IM_PROVIDER_ATTACHMENT_INVALID"); }
    }

    enum Mode { WEBHOOK, POLLING, STREAM }

    record Field(String key, String label, boolean secret, boolean required) { }

    record Config(String accountId, Mode mode, Map<String, String> settings, Map<String, String> secrets,
                  String connectionKey, Runnable checkCurrent) {
        public Config(String accountId, Mode mode, Map<String, String> settings, Map<String, String> secrets) {
            this(accountId, mode, settings, secrets, accountId);
        }
        public Config(String accountId, Mode mode, Map<String, String> settings, Map<String, String> secrets,
                String connectionKey) {
            this(accountId, mode, settings, secrets, connectionKey, () -> { });
        }
        public Config { settings = Map.copyOf(settings); secrets = Map.copyOf(secrets); }
        public void requireCurrent() { checkCurrent.run(); }
        public String setting(String key) { return settings.getOrDefault(key, ""); }
        public String secret(String key) { return secrets.getOrDefault(key, ""); }
        @Override public String toString() { return "ImProviderConfig[mode=" + mode + "]"; }
    }

    record Webhook(String method, Map<String, String> headers, Map<String, String> query, byte[] body, Instant receivedAt) {
        public Webhook {
            headers = headers.entrySet().stream().collect(Collectors.toUnmodifiableMap(
                    entry -> entry.getKey().toLowerCase(Locale.ROOT), Map.Entry::getValue));
            query = Map.copyOf(query);
            body = body.clone();
        }
        public String header(String name) { return headers.getOrDefault(name.toLowerCase(Locale.ROOT), ""); }
        @Override public byte[] body() { return body.clone(); }
        @Override public String toString() { return "ImProviderWebhook[method=" + method + "]"; }
    }

    record Callback(int status, String contentType, String body, List<Inbound> messages) {
        public Callback { messages = List.copyOf(messages); }
        public static Callback ok() { return json("{}"); }
        public static Callback ok(Inbound message) {
            return new Callback(200, "application/json", "{}", List.of(message));
        }
        public static Callback json(String body) { return new Callback(200, "application/json", body, List.of()); }
        public static Callback deny() { return new Callback(401, "application/json", "{}", List.of()); }
        @Override public String toString() { return "ImProviderCallback[status=" + status + "]"; }
    }

    record Inbound(String subject, String conversation, String messageId, String groupId, String text, JsonNode address,
                   List<Attachment> attachments) {
        public Inbound(String subject, String conversation, String messageId, String groupId, String text, JsonNode address) {
            this(subject, conversation, messageId, groupId, text, address, List.of());
        }
        public Inbound { attachments = List.copyOf(attachments); }
        @Override public String toString() { return "ImProviderInbound[REDACTED]"; }
    }

    record Poll(String cursor, List<Inbound> messages) {
        public Poll { messages = List.copyOf(messages); }
        @Override public String toString() { return "ImProviderPoll[count=" + messages.size() + "]"; }
    }

    record SendResult(ImDeliveryPort.Outcome outcome, String receipt, String failureCode) {
        public static SendResult accepted(String receipt) { return new SendResult(ImDeliveryPort.Outcome.ACCEPTED, receipt, null); }
        public static SendResult retryable(String code) { return new SendResult(ImDeliveryPort.Outcome.RETRYABLE, null, code); }
        public static SendResult rejected(String code) { return new SendResult(ImDeliveryPort.Outcome.REJECTED, null, code); }
        public static SendResult unknown(String code) { return new SendResult(ImDeliveryPort.Outcome.UNKNOWN, null, code); }
    }

    interface Transport {
        Response exchange(String method, URI uri, Map<String, String> headers, byte[] body)
                throws IOException, InterruptedException;

        default Response exchange(String method, URI uri, Map<String, String> headers, byte[] body, Duration timeout)
                throws IOException, InterruptedException {
            return exchange(method, uri, headers, body);
        }

        /** Final user-message write. Token, registration, challenge and listener exchanges use exchange instead. */
        default Response send(String method, URI uri, Map<String, String> headers, byte[] body)
                throws IOException, InterruptedException {
            beforeDelivery();
            return exchange(method, uri, headers, body);
        }

        /** Socket adapters invoke this under their write lock immediately before the user-message frame. */
        default void beforeDelivery() { }

        default Response download(URI uri, Map<String, String> headers, int maxBytes)
                throws IOException, InterruptedException {
            var response = exchange("GET", uri, headers, new byte[0]);
            if (response.size() > maxBytes) { throw new InvalidAttachment(); }
            return response;
        }

        /** Upload of temporary provider media without publishing to a conversation. */
        default Response upload(URI uri, Map<String, String> headers, byte[] body)
                throws IOException, InterruptedException {
            return exchange("POST", uri, headers, body);
        }

        default Response upload(URI uri, Map<String, String> headers, byte[] body, Duration timeout)
                throws IOException, InterruptedException {
            return upload(uri, headers, body);
        }

        /** Multipart message carrying the final provider-visible effect. */
        default Response sendUpload(URI uri, Map<String, String> headers, byte[] body)
                throws IOException, InterruptedException {
            beforeDelivery();
            return upload(uri, headers, body);
        }

        default WebSocket socket(URI uri, WebSocket.Listener listener) throws IOException, InterruptedException {
            throw new IOException("IM_PROVIDER_SOCKET_UNAVAILABLE");
        }

        record Response(int status, Map<String, String> headers, byte[] body) {
            public Response(int status, byte[] body) { this(status, Map.of(), body); }
            public Response {
                headers = Map.copyOf(headers);
                body = body.clone();
            }
            @Override public byte[] body() { return body.clone(); }
            public int size() { return body.length; }
            public String header(String name) { return headers.getOrDefault(name.toLowerCase(Locale.ROOT), ""); }
            public JsonNode json() { return JsonHolder.JSON.readTree(body); }
            @Override public String toString() { return "ImProviderResponse[status=" + status + "]"; }
        }
    }

    interface Receiver {
        boolean accept(Inbound inbound);
        boolean isActive();
        default String checkpoint() { return null; }
        default boolean checkpoint(String cursor) { return false; }
    }

    final class JsonHolder {
        private static final JsonMapper JSON = new JsonMapper();
        private JsonHolder() { }
    }
}

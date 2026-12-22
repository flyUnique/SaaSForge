package io.saasforge.app.im.channel;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.im.port.ImDeliveryPort;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;

/** Only a signed matching receipt can establish acceptance or authoritative nonacceptance. */
public final class ImHttpReceipt {
    private final ImSignedProtocol protocol;
    private final ObjectMapper json;
    public ImHttpReceipt(ImSignedProtocol protocol, ObjectMapper json) {
        this.protocol = protocol; this.json = json.rebuild().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    }
    public record Envelope(String deliveryKey, ImDeliveryPort.Outcome outcome, String receipt, Boolean recipientApplied) { }
    public ImDeliveryPort.Result interpret(byte[] key, String channel, String deliveryKey, ImHttpTransport.Response response) {
        try {
            protocol.verify(key, "receipt", "POST", channel, header(response.headers(), "X-Im-Timestamp"), response.body(),
                    header(response.headers(), "X-Im-Signature"));
            Envelope receipt = json.readValue(response.body(), Envelope.class);
            if (!deliveryKey.equals(receipt.deliveryKey()) || receipt.outcome() == null) { return unknown(); }
            if (receipt.outcome() == ImDeliveryPort.Outcome.ACCEPTED) {
                if (response.status() < 200 || response.status() >= 300 || !Boolean.TRUE.equals(receipt.recipientApplied())
                        || receipt.receipt() == null || !receipt.receipt().matches("[A-Za-z0-9_-]{1,128}")) { return unknown(); }
                String reference = reflectsKey(receipt.receipt(), key) ? null : receipt.receipt();
                return new ImDeliveryPort.Result(ImDeliveryPort.Outcome.ACCEPTED, reference, null);
            }
            if (receipt.outcome() == ImDeliveryPort.Outcome.RETRYABLE || receipt.outcome() == ImDeliveryPort.Outcome.REJECTED) {
                return new ImDeliveryPort.Result(receipt.outcome(), null, "IM_RECEIVER_" + receipt.outcome());
            }
            return unknown();
        } catch (RuntimeException failure) { return unknown(); }
    }
    private static boolean reflectsKey(String receipt, byte[] key) {
        byte[] text = receipt.getBytes(StandardCharsets.US_ASCII);
        byte[] base64 = Base64.getEncoder().withoutPadding().encode(key);
        byte[] base64Url = Base64.getUrlEncoder().withoutPadding().encode(key);
        try {
            if (contains(text, key) || contains(text, base64) || contains(text, base64Url)) return true;
            for (int start = 0; start + 2 * key.length <= receipt.length(); start++) {
                int index = 0;
                for (; index < key.length; index++) {
                    int high = Character.digit(receipt.charAt(start + 2 * index), 16);
                    int low = Character.digit(receipt.charAt(start + 2 * index + 1), 16);
                    if (high < 0 || low < 0 || 16 * high + low != Byte.toUnsignedInt(key[index])) break;
                }
                if (index == key.length) return true;
            }
            return false;
        } finally {
            Arrays.fill(text, (byte) 0);
            Arrays.fill(base64, (byte) 0);
            Arrays.fill(base64Url, (byte) 0);
        }
    }

    private static boolean contains(byte[] text, byte[] candidate) {
        for (int start = 0; start + candidate.length <= text.length; start++) {
            if (Arrays.equals(text, start, start + candidate.length, candidate, 0, candidate.length)) return true;
        }
        return false;
    }

    private static String header(Map<String, String> headers, String key) {
        return headers.entrySet().stream().filter(entry -> entry.getKey().equalsIgnoreCase(key)).map(Map.Entry::getValue).findFirst().orElse(null);
    }
    private static ImDeliveryPort.Result unknown() { return new ImDeliveryPort.Result(ImDeliveryPort.Outcome.UNKNOWN, null, "IM_HTTP_ACCEPTANCE_UNKNOWN"); }
}

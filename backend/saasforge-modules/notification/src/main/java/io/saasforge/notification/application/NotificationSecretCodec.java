package io.saasforge.notification.application;

import io.saasforge.security.crypto.AesGcmCredentialCipher;
import io.saasforge.security.crypto.EncryptedCredential;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;

/** Short-lived authentication secrets only; ordinary notification content stays plain. */
public final class NotificationSecretCodec {
    private static final JsonMapper JSON = new JsonMapper();
    private final AesGcmCredentialCipher cipher;

    public NotificationSecretCodec(AesGcmCredentialCipher cipher) { this.cipher = cipher; }
    public static NotificationSecretCodec unavailable() { return new NotificationSecretCodec(null); }
    public static final String ERASED = "{\"notificationSecretErased\":true}";
    public static boolean isErased(String value) {
        if (value == null) { return false; }
        try {
            JsonNode erased = JSON.readTree(value).path("notificationSecretErased");
            return erased.isBoolean() && erased.asBoolean();
        } catch (RuntimeException malformed) { return false; }
    }
    public static boolean isSecret(String value) {
        if (value == null) { return false; }
        try {
            JsonNode envelope = JSON.readTree(value).path("notificationSecret");
            return envelope.isObject() && envelope.path("expiresAt").isString()
                    && envelope.path("ciphertext").isString() && envelope.path("nonce").isString()
                    && envelope.path("keyVersion").isString();
        } catch (RuntimeException malformed) { return false; }
    }
    public static Instant deadline(String value) {
        return Instant.parse(JSON.readTree(value).path("notificationSecret").path("expiresAt").asString());
    }
    public String seal(Long tenantId, Long appId, Long id, Instant expiresAt, String plaintext) {
        if (cipher == null) { throw new IllegalStateException("notification secret cipher is unavailable"); }
        byte[] clear = plaintext.getBytes(StandardCharsets.UTF_8);
        try {
            var encrypted = cipher.encrypt(aad(tenantId, appId, id, expiresAt), clear);
            return "{\"notificationSecret\":" + JSON.writeValueAsString(Map.of(
                    "expiresAt", expiresAt.toString(), "ciphertext", encrypted.ciphertext(),
                    "nonce", encrypted.nonce(), "keyVersion", encrypted.keyVersion())) + "}";
        } finally { Arrays.fill(clear, (byte) 0); }
    }
    public String open(Long tenantId, Long appId, Long id, String value, Instant now) {
        if (!isSecret(value)) { return value; }
        Instant expiresAt = deadline(value);
        if (!now.isBefore(expiresAt)) { throw new IllegalArgumentException("notification secret has expired"); }
        if (cipher == null) { throw new IllegalStateException("notification secret cipher is unavailable"); }
        JsonNode envelope = JSON.readTree(value).path("notificationSecret");
        byte[] clear = cipher.decrypt(aad(tenantId, appId, id, expiresAt), new EncryptedCredential(
                envelope.path("ciphertext").asString(), envelope.path("nonce").asString(),
                envelope.path("keyVersion").asString()));
        try { return new String(clear, StandardCharsets.UTF_8); }
        finally { Arrays.fill(clear, (byte) 0); }
    }
    private static byte[] aad(Long tenantId, Long appId, Long id, Instant deadline) {
        return ("notification-secret:v1|" + tenantId + "|" + appId + "|" + id + "|" + deadline)
                .getBytes(StandardCharsets.UTF_8);
    }
}

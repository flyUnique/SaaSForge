package io.saasforge.common.crypto;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.Objects;

public final class HmacSha256Signatures {
    private HmacSha256Signatures() { }

    public static String signBase64Url(byte[] key, String input) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(signBytes(key, input));
    }

    public static byte[] signBytes(byte[] key, String input) {
        Objects.requireNonNull(input, "input");
        if (key == null || key.length == 0) { throw new IllegalArgumentException("Explicit HMAC key required"); }
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(input.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException unavailable) {
            throw new IllegalStateException("HMAC-SHA256 signing unavailable", unavailable);
        }
    }
}

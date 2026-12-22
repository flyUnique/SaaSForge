package io.saasforge.common.crypto;

import javax.crypto.Cipher;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.Objects;

/** Legacy peer protocol primitive; callers choose the signed request contract explicitly. */
public final class RsaPrivateKeyOperations {
    private RsaPrivateKeyOperations() {
    }

    public static PrivateKey decodePkcs8(String encoded) {
        if (encoded == null || encoded.isBlank() || encoded.length() > 16_384) {
            throw new IllegalArgumentException("RSA signing key configuration is invalid");
        }
        byte[] material;
        try {
            material = Base64.getDecoder().decode(encoded);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("RSA signing key encoding is invalid");
        }
        try {
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(material));
        } catch (GeneralSecurityException exception) {
            throw new IllegalArgumentException("RSA signing key configuration is invalid");
        } finally {
            Arrays.fill(material, (byte) 0);
        }
    }

    public static byte[] pkcs1PrivateOperation(PrivateKey key, byte[] input) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(input, "input");
        try {
            var cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
            cipher.init(Cipher.ENCRYPT_MODE, key);
            return cipher.doFinal(input);
        } catch (GeneralSecurityException exception) {
            throw new IllegalArgumentException("RSA request signing failed");
        }
    }
}

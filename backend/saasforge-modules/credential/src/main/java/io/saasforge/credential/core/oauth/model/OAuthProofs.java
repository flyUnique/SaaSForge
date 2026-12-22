package io.saasforge.credential.core.oauth.model;

import io.saasforge.common.crypto.Sha256Digests;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/** Independent 256-bit values for state, browser proofs and S256 verifiers. No raw value is stored in metadata. */
public final class OAuthProofs {
    private static final SecureRandom RANDOM = new SecureRandom();
    private OAuthProofs() { }
    public static String random() {
        byte[] bytes = new byte[32]; RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
    public static String requireOpaque(String value) {
        try {
            if (value == null || !value.matches("[A-Za-z0-9_-]{43}")) throw new IllegalArgumentException();
            byte[] bytes = Base64.getUrlDecoder().decode(value);
            if (bytes.length != 32 || !Base64.getUrlEncoder().withoutPadding().encodeToString(bytes).equals(value)) throw new IllegalArgumentException();
            return value;
        } catch (RuntimeException invalid) { throw new IllegalArgumentException("OAUTH_PROOF_INVALID"); }
    }
    public static String digest(String value) {
        return Sha256Digests.bytes(requireOpaque(value).getBytes(StandardCharsets.US_ASCII));
    }
    public static boolean matches(String expectedHash, String supplied) {
        try {
            return expectedHash != null && expectedHash.matches("[0-9a-f]{64}")
                    && MessageDigest.isEqual(expectedHash.getBytes(StandardCharsets.US_ASCII), digest(supplied).getBytes(StandardCharsets.US_ASCII));
        } catch (IllegalArgumentException invalid) { return false; }
    }
    public static String challenge(String verifier) {
        if (verifier == null || !verifier.matches("[A-Za-z0-9._~-]{43,128}")) throw new IllegalArgumentException("OAUTH_PKCE_INVALID");
        return Base64.getUrlEncoder().withoutPadding().encodeToString(Sha256Digests.rawBytes(verifier.getBytes(StandardCharsets.US_ASCII)));
    }
}

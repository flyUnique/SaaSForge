package io.saasforge.credential.adapter.crypto;

import io.saasforge.credential.core.model.CredentialMaterial;

import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;

public final class CredentialPrivateKeys {
    private static final String PEM_PRIVATE_KEY_BEGIN = "-----BEGIN " + "PRIVATE " + "KEY-----";
    private static final String PEM_PRIVATE_KEY_END = "-----END " + "PRIVATE " + "KEY-----";

    private CredentialPrivateKeys() { }
    public static PrivateKey parse(CredentialMaterial.SigningKey material) {
        byte[] bytes = null;
        try {
            bytes = decode(material.key());
            String algorithm = switch (material.algorithm()) {
                case RSA_PKCS8 -> "RSA";
                case EC_PKCS8 -> "EC";
                default -> throw new IllegalArgumentException();
            };
            var key = KeyFactory.getInstance(algorithm).generatePrivate(new PKCS8EncodedKeySpec(bytes));
            if (key instanceof RSAPrivateKey rsa && rsa.getModulus().bitLength() >= 2048) return key;
            if (key instanceof ECPrivateKey ec && ec.getParams().getOrder().bitLength() == 256) return key;
            throw new IllegalArgumentException();
        } catch (Exception invalid) { throw new IllegalArgumentException("CREDENTIAL_PRIVATE_KEY_INVALID"); }
        finally { if (bytes != null) Arrays.fill(bytes, (byte) 0); }
    }
    public static PrivateKey parseTls(String encoded, String algorithm) {
        byte[] bytes = null;
        try {
            bytes = decode(encoded);
            if (!java.util.Set.of("RSA", "EC", "EdDSA", "Ed25519", "Ed448").contains(algorithm)) throw new IllegalArgumentException();
            var key = KeyFactory.getInstance(algorithm).generatePrivate(new PKCS8EncodedKeySpec(bytes));
            validateTls(key);
            return key;
        } catch (Exception invalid) { throw new IllegalArgumentException("CREDENTIAL_PRIVATE_KEY_INVALID"); }
        finally { if (bytes != null) Arrays.fill(bytes, (byte) 0); }
    }
    public static void validateTls(PrivateKey key) {
        if (key instanceof RSAPrivateKey rsa && rsa.getModulus().bitLength() >= 2048
                || key instanceof ECPrivateKey ec && ec.getParams().getOrder().bitLength() >= 256
                || key instanceof java.security.interfaces.EdECPrivateKey) return;
        throw new IllegalArgumentException("CREDENTIAL_PRIVATE_KEY_INVALID");
    }
    private static byte[] decode(String encoded) {
        String value = encoded.strip();
        if (value.startsWith(PEM_PRIVATE_KEY_BEGIN) && value.endsWith(PEM_PRIVATE_KEY_END)) {
            value = value.substring(PEM_PRIVATE_KEY_BEGIN.length(), value.length() - PEM_PRIVATE_KEY_END.length()).replaceAll("\\s", "");
        }
        byte[] bytes = Base64.getDecoder().decode(value);
        if (bytes.length == 0 || bytes.length > io.saasforge.credential.core.model.CredentialValues.MAX_MATERIAL_BYTES) {
            Arrays.fill(bytes, (byte) 0); throw new IllegalArgumentException("CREDENTIAL_PRIVATE_KEY_INVALID");
        }
        return bytes;
    }

}

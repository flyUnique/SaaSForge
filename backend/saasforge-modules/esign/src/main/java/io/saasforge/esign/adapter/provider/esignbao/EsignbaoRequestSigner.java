package io.saasforge.esign.adapter.provider.esignbao;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Locale;
import java.util.Objects;

public final class EsignbaoRequestSigner {

    public static final String ACCEPT = "*/*";
    public static final String JSON_CONTENT_TYPE = "application/json; charset=UTF-8";
    public static final String AUTH_MODE_SIGNATURE = "Signature";

    public static final String HEADER_APP_ID = "X-Tsign-Open-App-Id";
    public static final String HEADER_AUTH_MODE = "X-Tsign-Open-Auth-Mode";
    public static final String HEADER_SIGNATURE = "X-Tsign-Open-Ca-Signature";
    public static final String HEADER_CA_TIMESTAMP = "X-Tsign-Open-Ca-Timestamp";
    public static final String HEADER_CONTENT_MD5 = "Content-MD5";
    public static final String HEADER_CONTENT_TYPE = "Content-Type";

    private final byte[] secret;

    public EsignbaoRequestSigner(String appSecret) {
        if (appSecret == null || appSecret.isBlank()) {
            throw new IllegalArgumentException("appSecret must not be blank");
        }
        secret = appSecret.getBytes(StandardCharsets.UTF_8);
    }

    public String sign(String method, String pathAndParameters, byte[] body) {
        return hmacBase64(secret, canonicalString(method, pathAndParameters, body).getBytes(StandardCharsets.UTF_8));
    }

    public static String signOnce(byte[] key, String method, String signedPath, byte[] body) {
        return hmacBase64(key, canonicalString(method, signedPath, body).getBytes(StandardCharsets.UTF_8));
    }

    static String canonicalString(String method, String pathAndParameters, byte[] body) {
        requireText(method, "method must not be blank");
        requireText(pathAndParameters, "pathAndParameters must not be blank");
        Objects.requireNonNull(body, "body must not be null");
        return method.toUpperCase(Locale.ROOT) + "\n" + ACCEPT + "\n" + bodyMd5(body) + "\n"
                + JSON_CONTENT_TYPE + "\n\n" + pathAndParameters;
    }

    public String contentMd5(byte[] body) {
        return bodyMd5(body);
    }

    static String bodyMd5(byte[] body) {
        try {
            return Base64.getEncoder().encodeToString(MessageDigest.getInstance("MD5").digest(body));
        } catch (Exception exception) {
            throw new IllegalStateException("MD5 is unavailable", exception);
        }
    }

    private static String hmacBase64(byte[] secret, byte[] content) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return Base64.getEncoder().encodeToString(mac.doFinal(content));
        } catch (Exception exception) {
            throw new IllegalStateException("unable to sign e签宝 request", exception);
        }
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}

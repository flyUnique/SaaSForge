package io.saasforge.app.ocr;

import com.sun.net.httpserver.HttpExchange;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.credential.core.model.CredentialMaterial.CloudVendor;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public final class NativeOcrFixtureSignature {
    private static final Pattern AUTHORIZATION = Pattern.compile(
            "(ACS3-HMAC-SHA256|TC3-HMAC-SHA256) Credential=([^,]+), ?SignedHeaders=([a-z0-9;-]+), ?Signature=([a-f0-9]{64})");

    private NativeOcrFixtureSignature() { }

    public static boolean verifies(CloudVendor vendor, HttpExchange exchange, byte[] body, String keyId, String secret) {
        var headers = exchange.getRequestHeaders();
        var auth = AUTHORIZATION.matcher(Objects.toString(headers.getFirst("Authorization"), ""));
        if (!auth.matches() || !"POST".equals(exchange.getRequestMethod()) || !"/".equals(exchange.getRequestURI().getRawPath())) return false;

        String signedHeaders = auth.group(3);
        var canonicalHeaders = new StringBuilder();
        for (String name : signedHeaders.split(";")) {
            String value = headers.getFirst(name);
            if (value == null) return false;
            canonicalHeaders.append(name).append(':').append(value.trim()).append('\n');
        }

        String query = exchange.getRequestURI().getRawQuery();
        String canonicalQuery = query == null ? "" : Arrays.stream(query.split("&")).sorted().collect(Collectors.joining("&"));
        String bodyHash = Sha256Digests.bytes(body);
        String canonicalRequest = String.join("\n", "POST", "/", canonicalQuery, canonicalHeaders, signedHeaders, bodyHash);
        String requestHash = Sha256Digests.bytes(canonicalRequest.getBytes(StandardCharsets.UTF_8));
        String stringToSign;
        byte[] signingKey;
        if (vendor == CloudVendor.ALIYUN) {
            if (!"ACS3-HMAC-SHA256".equals(auth.group(1)) || !keyId.equals(auth.group(2))
                    || !bodyHash.equals(headers.getFirst("x-acs-content-sha256"))
                    || !Arrays.asList(signedHeaders.split(";")).contains("x-acs-security-token")) return false;
            stringToSign = "ACS3-HMAC-SHA256\n" + requestHash;
            signingKey = secret.getBytes(StandardCharsets.UTF_8);
        } else {
            if (vendor != CloudVendor.TENCENT || !"TC3-HMAC-SHA256".equals(auth.group(1))
                    || !"content-type;host".equals(signedHeaders) || !canonicalQuery.isEmpty()) return false;
            String timestamp = headers.getFirst("x-tc-timestamp");
            if (timestamp == null || !timestamp.matches("[0-9]{1,12}")) return false;
            String date = Instant.ofEpochSecond(Long.parseLong(timestamp)).atOffset(ZoneOffset.UTC).toLocalDate().toString();
            String scope = date + "/ocr/tc3_request";
            if (!auth.group(2).equals(keyId + "/" + scope)) return false;
            stringToSign = String.join("\n", "TC3-HMAC-SHA256", timestamp, scope, requestHash);
            byte[] dateKey = hmac(("TC3" + secret).getBytes(StandardCharsets.UTF_8), date);
            signingKey = hmac(hmac(dateKey, "ocr"), "tc3_request");
        }
        return HexFormat.of().formatHex(hmac(signingKey, stringToSign)).equals(auth.group(4));
    }

    private static byte[] hmac(byte[] key, String input) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(input.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Native OCR signature fixture unavailable");
        }
    }
}

package io.saasforge.ocr.adapter.provider.volcengine;

import io.saasforge.common.crypto.HmacSha256Signatures;
import io.saasforge.common.crypto.Sha256Digests;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** Volcengine OpenAPI V4 signing for the visual service's fixed POST / form requests. */
final class VolcengineOcrRequestSigner {
    static final String CONTENT_TYPE = "application/x-www-form-urlencoded";
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'", Locale.ROOT).withZone(ZoneOffset.UTC);
    private final String region;
    private final String accessKey;
    private final String secretKey;
    private final String sessionToken;
    private final Clock clock;

    VolcengineOcrRequestSigner(String region, String accessKey, String secretKey, String sessionToken, Clock clock) {
        this.region = region;
        this.accessKey = accessKey;
        this.secretKey = secretKey;
        this.sessionToken = sessionToken;
        this.clock = clock;
    }

    Map<String, String> headers(URI endpoint, String query, byte[] body) {
        String date = DATE.format(clock.instant());
        String day = date.substring(0, 8);
        String scope = day + "/" + region + "/cv/request";
        String hash = Sha256Digests.bytes(body);
        var signed = new TreeMap<String, String>();
        signed.put("content-type", CONTENT_TYPE);
        String host = endpoint.getHost().toLowerCase(Locale.ROOT);
        int port = endpoint.getPort();
        if (port != -1 && port != 80 && port != 443) host += ":" + port;
        signed.put("host", host);
        signed.put("x-content-sha256", hash);
        signed.put("x-date", date);
        if (sessionToken != null && !sessionToken.isBlank()) signed.put("x-security-token", sessionToken);
        String names = String.join(";", signed.keySet());
        StringBuilder canonicalHeaders = new StringBuilder();
        signed.forEach((name, value) -> canonicalHeaders.append(name).append(':').append(value.trim()).append('\n'));
        String canonical = "POST\n/\n" + query + "\n" + canonicalHeaders + "\n" + names + "\n" + hash;
        String toSign = "HMAC-SHA256\n" + date + "\n" + scope + "\n" + Sha256Digests.bytes(canonical.getBytes(StandardCharsets.UTF_8));
        byte[] key = HmacSha256Signatures.signBytes(secretKey.getBytes(StandardCharsets.UTF_8), day);
        key = HmacSha256Signatures.signBytes(key, region);
        key = HmacSha256Signatures.signBytes(key, "cv");
        key = HmacSha256Signatures.signBytes(key, "request");
        var result = new LinkedHashMap<>(signed);
        result.remove("host"); // JDK HttpClient generates this restricted header from the endpoint.
        result.put("Authorization", "HMAC-SHA256 Credential=" + accessKey + "/" + scope
                + ", SignedHeaders=" + names + ", Signature=" + HexFormat.of().formatHex(HmacSha256Signatures.signBytes(key, toSign)));
        return Map.copyOf(result);
    }
}

package io.saasforge.ocr.adapter.provider.huawei;

import io.saasforge.common.crypto.HmacSha256Signatures;
import io.saasforge.common.crypto.Sha256Digests;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/** SDK-HMAC-SHA256 for fixed OCR paths (no query). The canonical path ends with '/'. */
final class HuaweiOcrRequestSigner {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
    private final String accessKey;
    private final String secretKey;
    private final String sessionToken;
    private final Clock clock;

    HuaweiOcrRequestSigner(String accessKey, String secretKey, String sessionToken, Clock clock) {
        this.accessKey = accessKey; this.secretKey = secretKey; this.sessionToken = sessionToken; this.clock = clock;
    }

    Map<String, String> headers(URI uri, String projectId, byte[] body) {
        if (uri.getRawQuery() != null || uri.getRawUserInfo() != null || !uri.getRawPath().matches("/v2/[A-Za-z0-9_-]+/ocr/[a-z-]+")) {
            throw new IllegalArgumentException("Invalid Huawei OCR signing path");
        }
        var headers = new TreeMap<String, String>();
        headers.put("content-type", "application/json");
        headers.put("host", uri.getRawAuthority());
        headers.put("x-project-id", projectId);
        String date = DATE.format(clock.instant());
        headers.put("x-sdk-date", date);
        if (sessionToken != null && !sessionToken.isBlank()) headers.put("x-security-token", sessionToken);
        String signed = String.join(";", headers.keySet());
        StringBuilder canonicalHeaders = new StringBuilder();
        headers.forEach((key, value) -> canonicalHeaders.append(key).append(':').append(value.trim()).append('\n'));
        String canonical = "POST\n" + uri.getRawPath() + "/\n\n" + canonicalHeaders + "\n" + signed + "\n" + Sha256Digests.bytes(body);
        String toSign = "SDK-HMAC-SHA256\n" + date + "\n" + Sha256Digests.bytes(canonical.getBytes(StandardCharsets.UTF_8));
        var result = new LinkedHashMap<String, String>(headers);
        result.put("Authorization", "SDK-HMAC-SHA256 Access=" + accessKey + ", SignedHeaders=" + signed
                + ", Signature=" + HexFormat.of().formatHex(HmacSha256Signatures.signBytes(secretKey.getBytes(StandardCharsets.UTF_8), toSign)));
        return Map.copyOf(result);
    }
}

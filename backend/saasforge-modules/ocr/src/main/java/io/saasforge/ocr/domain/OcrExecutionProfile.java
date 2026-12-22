package io.saasforge.ocr.domain;

import io.saasforge.common.crypto.Sha256Digests;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Accepted server-owned configuration; endpoints, credentials and headers are never options. */
public record OcrExecutionProfile(Long sourceAppId, String code, String version, String providerCode,
        Map<String, String> options, String digest) {
    public OcrExecutionProfile {
        if (sourceAppId == null || sourceAppId <= 0 || code == null || !code.matches("[a-z0-9][a-z0-9._-]{0,63}")
                || version == null || !version.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")) {
            throw new IllegalArgumentException("OCR profile identity requires an explicit App, code and version");
        }
        if (providerCode == null || !providerCode.matches("[a-z0-9][a-z0-9._-]{0,39}")) throw invalid();
        options = normalizeOptions(providerCode, options);
        var values = new java.util.ArrayList<String>();
        values.add(sourceAppId.toString()); values.add(code); values.add(version); values.add(providerCode);
        new TreeMap<>(options).forEach((key, value) -> { values.add(key); values.add(value); });
        String actual = Sha256Digests.framed(values.toArray(String[]::new));
        if (digest != null && !actual.equals(digest)) throw new IllegalArgumentException("OCR profile digest does not match its options");
        digest = actual;
    }

    private static Map<String, String> normalizeOptions(String provider, Map<String, String> source) {
        Map<String, String> options = new LinkedHashMap<>(source == null ? Map.of() : source);
        Set<String> allowed = switch (provider) {
            case "huawei" -> Set.of("operation", "singleOrientationMode", "eraseSeal");
            case "local" -> Set.of("protocol");
            default -> Set.of();
        };
        if (!allowed.containsAll(options.keySet())) throw new IllegalArgumentException("OCR profile contains unsupported options");
        if (provider.equals("huawei")) {
            options.putIfAbsent("operation", "GENERAL_TEXT");
            options.putIfAbsent("singleOrientationMode", "false");
            options.putIfAbsent("eraseSeal", "true");
            if (!Set.of("GENERAL_TEXT", "BANK_RECEIPT").contains(options.get("operation"))) throw invalid();
            for (String key : Set.of("singleOrientationMode", "eraseSeal")) {
                if (!Set.of("true", "false").contains(options.get(key))) throw invalid();
            }
        } else if (provider.equals("local")) {
            options.putIfAbsent("protocol", "BASE64_FORM");
            if (!Set.of("BASE64_FORM", "MULTIPART").contains(options.get("protocol"))) throw invalid();
        }
        return Map.copyOf(options);
    }

    private static IllegalArgumentException invalid() { return new IllegalArgumentException("OCR profile option value is unsupported"); }
}

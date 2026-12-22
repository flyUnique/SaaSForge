package io.saasforge.ocr.domain;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.ArrayNode;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Set;

/** Immutable response-only evidence. JSON pointers are relative to this native payload. */
public record OcrNativeEvidence(String adapterCode, String adapterVersion, String operation, String payload, String digest) {
    private static final int MAX_BYTES = 16 * 1024 * 1024;
    private static final int MAX_NODES = 100_000;
    private static final JsonMapper JSON = JsonContractSupport.strictMapper();
    private static final Set<String> TRANSPORT_KEYS = Set.of("authorization", "proxyauthorization", "accesskey", "accesskeyid", "secretkey", "secretaccesskey", "sessiontoken", "accesstoken");

    private static final Set<String> TRANSPORT_CONTAINERS = Set.of("headers", "requestheaders", "request", "credentials");

    public OcrNativeEvidence(String adapterCode, String adapterVersion, String operation, String payload) {
        this(adapterCode, adapterVersion, operation, payload, null);
    }

    public OcrNativeEvidence {
        if (!safe(adapterCode) || !safe(adapterVersion) || !safe(operation)) throw invalid();
        JsonNode root = parse(payload);
        budget(root, 0, new int[]{0, 0});
        sanitize(root, null, 0);
        payload = JsonContractSupport.canonicalJson(root);
        if (payload.length() > MAX_BYTES || payload.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) throw invalid();
        String actual = Sha256Digests.bytes(payload.getBytes(StandardCharsets.UTF_8));
        if (digest != null && !actual.equals(digest)) throw invalid();
        digest = actual;
    }

    public static OcrNativeEvidence capture(String adapterCode, String adapterVersion, String operation, JsonNode response) {
        return capture(adapterCode, adapterVersion, operation, response, null);
    }

    public static OcrNativeEvidence capture(String adapterCode, String adapterVersion, String operation, JsonNode response,
            String sourceUrl) {
        if (response == null) throw invalid();
        JsonNode copy = response.deepCopy();
        budget(copy, 0, new int[]{0, 0});
        sanitize(copy, sourceUrl, 0);
        return new OcrNativeEvidence(adapterCode, adapterVersion, operation, JSON.writeValueAsString(copy));
    }

    public JsonNode resolve(String providerPath) {
        if (providerPath == null || !providerPath.isEmpty() && !providerPath.startsWith("/")) throw invalid();
        try { return parse(payload).at(providerPath); }
        catch (RuntimeException failure) { throw invalid(); }
    }

    private static JsonNode parse(String value) {
        if (value == null || value.length() > MAX_BYTES || value.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) throw invalid();
        try {
            JsonNode root = JSON.readTree(value);
            if (root == null) throw invalid();
            return root;
        } catch (RuntimeException failure) { throw invalid(); }
    }

    private static void budget(JsonNode node, int depth, int[] count) {
        if (depth > 64 || ++count[0] > MAX_NODES) throw invalid();
        if (node.isFloatingPointNumber()) {
            var value = node.decimalValue();
            long scale = value.scale(), precision = value.precision();
            long size = scale <= 0 ? precision - scale : Math.max(precision + 1, scale + 2);
            if (size > 1_048_576 || size + count[1] > MAX_BYTES) throw invalid();
            count[1] += (int) size;
        }
        if (node.isObject() || node.isArray()) for (JsonNode child : node) budget(child, depth + 1, count);
    }

    private static void sanitize(JsonNode node, String sourceUrl, int depth) {
        if (node instanceof ObjectNode object) {
            var remove = new ArrayList<String>();
            for (String key : object.propertyNames()) {
                JsonNode child = object.get(key);
                String normalized = key.replace("_", "").replace("-", "").toLowerCase(Locale.ROOT);
                boolean transportMetadata = depth == 0 && (TRANSPORT_KEYS.contains(normalized)
                        || child.isObject() && TRANSPORT_CONTAINERS.contains(normalized));
                if (transportMetadata || sourceUrl != null && child.isTextual() && sourceUrl.equals(child.asText())) {
                    remove.add(key);
                } else { sanitize(child, sourceUrl, depth + 1); }
            }
            remove.forEach(object::remove);
        } else if (node instanceof ArrayNode array) {
            for (int index = 0; index < array.size(); index++) {
                JsonNode child = array.get(index);
                if (sourceUrl != null && child.isTextual() && sourceUrl.equals(child.asText())) array.set(index, "<redacted-source-url>");
                else sanitize(child, sourceUrl, depth + 1);
            }
        }
    }

    private static boolean safe(String value) { return value != null && value.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,99}"); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("OCR native evidence is invalid or exceeds its budget"); }
    @Override public String toString() { return "OcrNativeEvidence[adapterCode=" + adapterCode + ", operation=" + operation + ", payload=<redacted>]"; }
}

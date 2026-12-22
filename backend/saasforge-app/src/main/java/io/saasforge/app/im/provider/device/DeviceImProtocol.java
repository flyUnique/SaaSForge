package io.saasforge.app.im.provider.device;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import io.saasforge.app.im.provider.ImProviderAdapter.Transport;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class DeviceImProtocol {
    static final String JSON_TYPE = "application/json";
    static final Map<String, String> JSON_HEADERS = Map.of("Content-Type", JSON_TYPE, "Accept", JSON_TYPE);
    static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private DeviceImProtocol() { }

    static Transport.Response post(Transport transport, String url, Map<String, String> headers, Object body)
            throws IOException, InterruptedException {
        return transport.exchange("POST", URI.create(url), headers, JSON.writeValueAsBytes(body));
    }

    static Transport.Response send(Transport transport, String url,
            Map<String, String> headers, Object body) throws IOException, InterruptedException {
        return transport.send("POST", URI.create(url), headers, JSON.writeValueAsBytes(body));
    }

    static JsonNode parse(byte[] raw) {
        try {
            return JSON.readTree(raw);
        } catch (JacksonException invalid) {
            return JSON.missingNode();
        }
    }

    static JsonNode parse(String raw) {
        try {
            return JSON.readTree(raw);
        } catch (JacksonException invalid) {
            return JSON.missingNode();
        }
    }

    static String string(JsonNode node, String key) {
        return node != null && node.path(key).isTextual() ? node.path(key).asString() : "";
    }

    static boolean opaque(String value, int limit) {
        return value != null && !value.isBlank() && value.length() <= limit
                && value.codePoints().noneMatch(Character::isISOControl);
    }

    static boolean message(String value, int bytes) {
        return value != null && !value.isBlank() && value.indexOf('\0') < 0
                && value.length() <= bytes && value.getBytes(StandardCharsets.UTF_8).length <= bytes;
    }

    static boolean officialQrLink(String value, String host, String pathPrefix) {
        try {
            URI uri = URI.create(value);
            return value.length() <= 8192 && "https".equals(uri.getScheme()) && host.equals(uri.getHost())
                    && uri.getPort() == -1 && uri.getUserInfo() == null && uri.getRawFragment() == null && uri.normalize().equals(uri)
                    && uri.getRawPath().startsWith(pathPrefix) && uri.getRawPath().length() > pathPrefix.length();
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    static boolean validResultCode(JsonNode result, String name) {
        JsonNode code = result.path(name);
        return code.isMissingNode() || code.isIntegralNumber() && code.canConvertToInt();
    }

    static boolean nonzeroResultCode(JsonNode result, String name) {
        JsonNode code = result.path(name);
        return code.isIntegralNumber() && code.asInt() != 0;
    }
}

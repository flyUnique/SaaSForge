package io.saasforge.common.http;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** Strict parsing for configured URLs whose query parameters must be unambiguous. */
public final class UriQueryParameters {
    private UriQueryParameters() {
    }

    public static Map<String, String> singleValues(URI uri) {
        return singleEncodedValues(uri.getRawQuery());
    }

    /** Strict application/x-www-form-urlencoded or raw query parsing, without merging sources. */
    public static Map<String, String> singleEncodedValues(String query) {
        if (query == null || query.isEmpty()) {
            return Map.of();
        }
        var parameters = new LinkedHashMap<String, String>();
        try {
            for (String pair : query.split("&", -1)) {
                String[] parts = pair.split("=", 2);
                String name = URLDecoder.decode(parts[0], StandardCharsets.UTF_8);
                String value = parts.length == 2 ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : "";
                if (name.isBlank() || parameters.putIfAbsent(name, value) != null) {
                    throw new IllegalArgumentException();
                }
            }
            return Map.copyOf(parameters);
        } catch (IllegalArgumentException rejected) {
            throw new IllegalArgumentException("Configured URL query parameters are invalid or ambiguous");
        }
    }
}

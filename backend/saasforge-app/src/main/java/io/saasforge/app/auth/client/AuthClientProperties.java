package io.saasforge.app.auth.client;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@ConfigurationProperties(prefix = "saasforge.auth.client")
public class AuthClientProperties {

    private String additionalAllowedOrigins = "";
    private Map<String, Set<String>> additionalAllowedOriginsByClientCode = Map.of();

    public String getAdditionalAllowedOrigins() {
        return additionalAllowedOrigins;
    }

    public void setAdditionalAllowedOrigins(String additionalAllowedOrigins) {
        this.additionalAllowedOrigins = additionalAllowedOrigins == null ? "" : additionalAllowedOrigins.trim();
        this.additionalAllowedOriginsByClientCode = parseAdditionalAllowedOrigins(this.additionalAllowedOrigins);
    }

    public Set<String> additionalAllowedOriginsFor(String clientCode) {
        String normalizedClientCode = normalizeClientCode(clientCode);
        if (normalizedClientCode == null) {
            return Set.of();
        }
        return additionalAllowedOriginsByClientCode.getOrDefault(normalizedClientCode, Set.of());
    }

    private static Map<String, Set<String>> parseAdditionalAllowedOrigins(String value) {
        if (value == null || value.isBlank()) {
            return Map.of();
        }

        Map<String, Set<String>> originsByClientCode = new LinkedHashMap<>();
        for (String rawEntry : value.split(";")) {
            String entry = rawEntry.trim();
            if (entry.isEmpty()) {
                continue;
            }
            int delimiter = entry.indexOf('=');
            if (delimiter <= 0) {
                throw new IllegalArgumentException(
                        "Invalid saasforge.auth.client.additional-allowed-origins entry: " + entry
                );
            }
            String clientCode = normalizeClientCode(entry.substring(0, delimiter));
            if (clientCode == null) {
                throw new IllegalArgumentException(
                        "Invalid saasforge.auth.client.additional-allowed-origins client code: " + entry
                );
            }

            Set<String> origins = originsByClientCode.computeIfAbsent(clientCode, ignored -> new LinkedHashSet<>());
            String originsValue = entry.substring(delimiter + 1);
            for (String rawOrigin : originsValue.split(",")) {
                String origin = rawOrigin.trim();
                if (!origin.isEmpty()) {
                    origins.add(origin);
                }
            }
        }

        Map<String, Set<String>> immutableOrigins = new LinkedHashMap<>();
        originsByClientCode.forEach((clientCode, origins) -> {
            if (!origins.isEmpty()) {
                immutableOrigins.put(clientCode, Collections.unmodifiableSet(new LinkedHashSet<>(origins)));
            }
        });
        return Collections.unmodifiableMap(immutableOrigins);
    }

    private static String normalizeClientCode(String clientCode) {
        if (clientCode == null || clientCode.isBlank()) {
            return null;
        }
        return clientCode.trim().toLowerCase(Locale.ROOT);
    }
}

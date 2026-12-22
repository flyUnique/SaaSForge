package io.saasforge.messaging.core.config;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class MessagingConfigValues {
    public static final String DEFAULT_WORKER_GROUP = "default";

    private MessagingConfigValues() { }
    public static MetadataOwner owner(MetadataOwner value) {
        return Objects.requireNonNull(value, "owner is required").requireSupported(Set.of(MetadataScope.APP, MetadataScope.GLOBAL));
    }
    public static Long id(Long value) {
        if (value == null || value <= 0) throw new IllegalArgumentException("positive id is required");
        return value;
    }
    public static String text(String value, int maximum, String field) {
        if (value == null || value.isBlank() || value.length() > maximum || value.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("invalid " + field);
        }
        return value.trim();
    }
    public static String code(String value) {
        String code = text(value, 128, "code");
        if (!code.matches("[a-z0-9][a-z0-9._-]{1,127}")) throw new IllegalArgumentException("invalid configuration code");
        return code;
    }
    public static String workerGroup(String value) {
        return value == null || value.isBlank() ? DEFAULT_WORKER_GROUP : code(value);
    }
    public static Duration timeout(Duration value) {
        if (value == null || value.toMillis() < 1 || value.compareTo(Duration.ofMinutes(5)) > 0) {
            throw new IllegalArgumentException("timeout must be between 1ms and 5m");
        }
        return value;
    }
    public static List<String> endpoints(List<String> values) {
        if (values == null || values.isEmpty() || values.size() > 32) throw new IllegalArgumentException("1 to 32 endpoints required");
        var result = new LinkedHashSet<String>();
        for (String raw : values) {
            String value = text(raw, 512, "endpoint");
            URI uri;
            try { uri = URI.create("tcp://" + value); }
            catch (IllegalArgumentException invalid) { throw new IllegalArgumentException("invalid broker endpoint"); }
            if (uri.getHost() == null || uri.getPort() < 1 || uri.getPort() > 65535
                    || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                    || (uri.getRawPath() != null && !uri.getRawPath().isEmpty())) {
                throw new IllegalArgumentException("broker endpoint must contain only host:port");
            }
            result.add(value);
        }
        return List.copyOf(result);
    }
}

package io.saasforge.dataexchange.application.port;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public final class SecretPlaintext implements AutoCloseable {

    private final String username;
    private final char[] password;
    private final Map<String, String> sensitiveProperties;
    private boolean destroyed;

    public SecretPlaintext(
            String username,
            char[] password,
            Map<String, String> sensitiveProperties
    ) {
        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException("username must not be blank");
        }
        Objects.requireNonNull(password, "password must not be null");
        Objects.requireNonNull(sensitiveProperties, "sensitiveProperties must not be null");
        this.username = username;
        this.password = Arrays.copyOf(password, password.length);
        Map<String, String> properties = new LinkedHashMap<>();
        sensitiveProperties.forEach((key, value) -> properties.put(
                Objects.requireNonNull(key, "sensitive property key must not be null"),
                Objects.requireNonNull(value, "sensitive property value must not be null")
        ));
        this.sensitiveProperties = Collections.unmodifiableMap(properties);
    }

    public synchronized String username() {
        ensureAvailable();
        return username;
    }

    public synchronized char[] passwordCopy() {
        ensureAvailable();
        return Arrays.copyOf(password, password.length);
    }

    public synchronized Map<String, String> sensitiveProperties() {
        ensureAvailable();
        return sensitiveProperties;
    }

    public synchronized void destroy() {
        if (!destroyed) {
            Arrays.fill(password, '\0');
            destroyed = true;
        }
    }

    @Override
    public void close() {
        destroy();
    }

    @Override
    public String toString() {
        return "SecretPlaintext[REDACTED]";
    }

    private void ensureAvailable() {
        if (destroyed) {
            throw new IllegalStateException("secret plaintext has been destroyed");
        }
    }
}

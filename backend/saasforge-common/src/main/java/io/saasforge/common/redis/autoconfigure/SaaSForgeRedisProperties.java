package io.saasforge.common.redis.autoconfigure;

import java.util.Objects;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "saasforge.redis")
public class SaaSForgeRedisProperties {

    private boolean enabled;
    private String address = "redis://127.0.0.1:6379";
    private String password;
    private int database;
    private int connectionPoolSize = 64;
    private int connectionMinimumIdleSize = 8;
    private int timeout = 3000;
    private boolean lazyInitialization = true;

    public boolean enabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String address() {
        if (address == null || address.isBlank()) {
            throw new IllegalArgumentException("address must not be blank");
        }
        return address;
    }

    public void setAddress(String address) {
        this.address = address;
    }

    public String password() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public int database() {
        return database;
    }

    public void setDatabase(int database) {
        if (database < 0) {
            throw new IllegalArgumentException("database must not be negative");
        }
        this.database = database;
    }

    public int connectionPoolSize() {
        return connectionPoolSize;
    }

    public void setConnectionPoolSize(int connectionPoolSize) {
        if (connectionPoolSize <= 0) {
            throw new IllegalArgumentException("connectionPoolSize must be positive");
        }
        this.connectionPoolSize = connectionPoolSize;
    }

    public int connectionMinimumIdleSize() {
        return connectionMinimumIdleSize;
    }

    public void setConnectionMinimumIdleSize(int connectionMinimumIdleSize) {
        if (connectionMinimumIdleSize < 0) {
            throw new IllegalArgumentException("connectionMinimumIdleSize must not be negative");
        }
        this.connectionMinimumIdleSize = connectionMinimumIdleSize;
    }

    public int timeout() {
        return timeout;
    }

    public void setTimeout(int timeout) {
        if (timeout <= 0) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        this.timeout = timeout;
    }

    public boolean lazyInitialization() {
        return lazyInitialization;
    }

    public void setLazyInitialization(boolean lazyInitialization) {
        this.lazyInitialization = lazyInitialization;
    }

    boolean hasPassword() {
        return password != null && !password.isBlank();
    }

    String normalizedPassword() {
        return hasPassword() ? Objects.requireNonNull(password) : null;
    }
}

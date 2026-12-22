package io.saasforge.asynctask.autoconfigure;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "saasforge.async-task")
public class AsyncTaskProperties {

    private Duration retryDelay = Duration.ofMinutes(1);
    private TriggerExecutor triggerExecutor = new TriggerExecutor();
    private WritebackToken writebackToken = new WritebackToken();

    public Duration retryDelay() {
        return retryDelay;
    }

    public void setRetryDelay(Duration retryDelay) {
        if (retryDelay == null || retryDelay.isNegative()) {
            throw new IllegalArgumentException("retryDelay must not be negative");
        }
        this.retryDelay = retryDelay;
    }

    public TriggerExecutor triggerExecutor() {
        return triggerExecutor;
    }

    public void setTriggerExecutor(TriggerExecutor triggerExecutor) {
        if (triggerExecutor == null) {
            throw new IllegalArgumentException("triggerExecutor must not be null");
        }
        this.triggerExecutor = triggerExecutor;
    }

    public WritebackToken writebackToken() {
        return writebackToken;
    }

    public void setWritebackToken(WritebackToken writebackToken) {
        if (writebackToken == null) {
            throw new IllegalArgumentException("writebackToken must not be null");
        }
        this.writebackToken = writebackToken;
    }

    public static class TriggerExecutor {

        private int coreSize = 4;
        private int maxSize = 16;
        private int queueCapacity = 1000;
        private String threadNamePrefix = "saasforge-async-task-";

        public int coreSize() {
            return coreSize;
        }

        public void setCoreSize(int coreSize) {
            if (coreSize <= 0) {
                throw new IllegalArgumentException("coreSize must be positive");
            }
            this.coreSize = coreSize;
        }

        public int maxSize() {
            return maxSize;
        }

        public void setMaxSize(int maxSize) {
            if (maxSize <= 0) {
                throw new IllegalArgumentException("maxSize must be positive");
            }
            this.maxSize = maxSize;
        }

        public int queueCapacity() {
            return queueCapacity;
        }

        public void setQueueCapacity(int queueCapacity) {
            if (queueCapacity < 0) {
                throw new IllegalArgumentException("queueCapacity must not be negative");
            }
            this.queueCapacity = queueCapacity;
        }

        public String threadNamePrefix() {
            return threadNamePrefix;
        }

        public void setThreadNamePrefix(String threadNamePrefix) {
            if (threadNamePrefix == null || threadNamePrefix.isBlank()) {
                throw new IllegalArgumentException("threadNamePrefix must not be blank");
            }
            this.threadNamePrefix = threadNamePrefix;
        }
    }

    public static class WritebackToken {

        private String activeKeyId = "";
        private Map<String, String> keys = new LinkedHashMap<>();
        private Duration ttl = Duration.ofHours(2);
        private Duration clockSkew = Duration.ofSeconds(30);

        public String activeKeyId() {
            return activeKeyId;
        }

        public void setActiveKeyId(String activeKeyId) {
            this.activeKeyId = activeKeyId == null ? "" : activeKeyId;
        }

        public Map<String, String> keys() {
            return Map.copyOf(keys);
        }

        public void setKeys(Map<String, String> keys) {
            if (keys == null) {
                throw new IllegalArgumentException("keys must not be null");
            }
            this.keys = new LinkedHashMap<>(keys);
        }

        public Duration ttl() {
            return ttl;
        }

        public void setTtl(Duration ttl) {
            if (ttl == null || ttl.isZero() || ttl.isNegative() || ttl.getNano() != 0) {
                throw new IllegalArgumentException("ttl must be at least one whole second");
            }
            this.ttl = ttl;
        }

        public Duration clockSkew() {
            return clockSkew;
        }

        public void setClockSkew(Duration clockSkew) {
            if (clockSkew == null || clockSkew.isNegative() || clockSkew.getNano() != 0) {
                throw new IllegalArgumentException("clockSkew must be a non-negative whole-second duration");
            }
            this.clockSkew = clockSkew;
        }
    }
}

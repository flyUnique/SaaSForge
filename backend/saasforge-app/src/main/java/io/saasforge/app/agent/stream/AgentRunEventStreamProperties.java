package io.saasforge.app.agent.stream;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.Objects;

@ConfigurationProperties(prefix = "saasforge.agent.event-stream")
public class AgentRunEventStreamProperties {

    private static final int MAX_BATCH_SIZE = 500;

    private Duration connectionTimeout = Duration.ofSeconds(30);
    private Duration pollInterval = Duration.ofSeconds(1);
    private int batchSize = 100;

    public void validate() {
        requirePositive(connectionTimeout, "connectionTimeout");
        requirePositive(pollInterval, "pollInterval");
        if (batchSize < 1 || batchSize > MAX_BATCH_SIZE) {
            throw new IllegalArgumentException("agent event stream batchSize must be between 1 and 500");
        }
    }

    public Duration getConnectionTimeout() {
        return connectionTimeout;
    }

    public void setConnectionTimeout(Duration connectionTimeout) {
        this.connectionTimeout = connectionTimeout == null ? Duration.ofSeconds(30) : connectionTimeout;
    }

    public Duration getPollInterval() {
        return pollInterval;
    }

    public void setPollInterval(Duration pollInterval) {
        this.pollInterval = pollInterval == null ? Duration.ofSeconds(1) : pollInterval;
    }

    public int getBatchSize() {
        return batchSize;
    }

    public void setBatchSize(int batchSize) {
        this.batchSize = batchSize;
    }

    private static void requirePositive(Duration duration, String field) {
        Objects.requireNonNull(duration, "agent event stream " + field + " must not be null");
        if (duration.isZero() || duration.isNegative()) {
            throw new IllegalArgumentException("agent event stream " + field + " must be positive");
        }
    }
}

package io.saasforge.messaging.autoconfigure;

import io.saasforge.messaging.core.config.MessagingConfigValues;
import org.springframework.boot.context.properties.ConfigurationProperties;
import java.time.Duration;

/** Deployment roles and resource budgets only. Cluster configuration is owned by the database. */
@ConfigurationProperties("saasforge.messaging")
public class MessagingProperties {
    private boolean enabled;
    private Consumer consumer=new Consumer();
    private Outbox outbox=new Outbox();
    public boolean enabled() { return enabled; }
    public void setEnabled(boolean value) { enabled=value; }
    public Consumer consumer() { return consumer; }
    public void setConsumer(Consumer value) { consumer=value; }
    public Outbox outbox() { return outbox; }
    public void setOutbox(Outbox value) { outbox=value; }

    public static class Consumer {

        private boolean enabled;
        private String workerGroup;
        public String workerGroup() { return MessagingConfigValues.workerGroup(workerGroup); }
        public void setWorkerGroup(String value) { workerGroup=value; }
        private Duration processingLease = Duration.ofMinutes(5);

        public boolean enabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public Duration processingLease() {
            return processingLease;
        }

        public void setProcessingLease(Duration processingLease) {
            this.processingLease = processingLease;
        }
    }

    public static class Outbox {

        private boolean enabled;
        private Duration scanInterval = Duration.ofSeconds(5);
        private int batchSize = 100;
        private int maxAttempts = 10;
        private Duration retryDelay = Duration.ofSeconds(30);
        private Duration sendingLease = Duration.ofMinutes(5);

        public boolean enabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public Duration scanInterval() {
            return scanInterval;
        }

        public void setScanInterval(Duration scanInterval) {
            this.scanInterval = scanInterval;
        }

        public int batchSize() {
            return batchSize;
        }

        public void setBatchSize(int batchSize) {
            this.batchSize = batchSize;
        }

        public int maxAttempts() {
            return maxAttempts;
        }

        public void setMaxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
        }

        public Duration retryDelay() {
            return retryDelay;
        }

        public void setRetryDelay(Duration retryDelay) {
            this.retryDelay = retryDelay;
        }

        public Duration sendingLease() {
            return sendingLease;
        }

        public void setSendingLease(Duration sendingLease) {
            this.sendingLease = sendingLease;
        }
    }

}

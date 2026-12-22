package io.saasforge.scheduledtask.autoconfigure;

import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties("saasforge.scheduled-task")
public class ScheduledTaskRuntimeProperties {

    private ScheduledTaskSchedulerType defaultSchedulerType = ScheduledTaskSchedulerType.SPRING;
    private boolean bootstrapEnabled = true;

    private AsyncJobScanner asyncJobScanner = new AsyncJobScanner();

    public ScheduledTaskSchedulerType getDefaultSchedulerType() {
        return defaultSchedulerType;
    }

    public void setDefaultSchedulerType(ScheduledTaskSchedulerType defaultSchedulerType) {
        this.defaultSchedulerType = defaultSchedulerType;
    }

    public boolean isBootstrapEnabled() {
        return bootstrapEnabled;
    }

    public void setBootstrapEnabled(boolean bootstrapEnabled) {
        this.bootstrapEnabled = bootstrapEnabled;
    }

    public AsyncJobScanner getAsyncJobScanner() {
        return asyncJobScanner;
    }

    public void setAsyncJobScanner(AsyncJobScanner asyncJobScanner) {
        if (asyncJobScanner == null) {
            throw new IllegalArgumentException("asyncJobScanner must not be null");
        }
        this.asyncJobScanner = asyncJobScanner;
    }

    public static class AsyncJobScanner {

        private Duration fixedDelay = Duration.ofSeconds(30);
        private int maxJobsPerRun = 100;
        private String timezone = "UTC";
        private Duration timeout = Duration.ofMinutes(5);

        public Duration getFixedDelay() {
            return fixedDelay;
        }

        public void setFixedDelay(Duration fixedDelay) {
            if (fixedDelay == null || fixedDelay.isZero() || fixedDelay.isNegative()) {
                throw new IllegalArgumentException("fixedDelay must be positive");
            }
            this.fixedDelay = fixedDelay;
        }

        public int getMaxJobsPerRun() {
            return maxJobsPerRun;
        }

        public void setMaxJobsPerRun(int maxJobsPerRun) {
            if (maxJobsPerRun <= 0) {
                throw new IllegalArgumentException("maxJobsPerRun must be positive");
            }
            this.maxJobsPerRun = maxJobsPerRun;
        }

        public String getTimezone() {
            return timezone;
        }

        public void setTimezone(String timezone) {
            if (timezone == null || timezone.isBlank()) {
                throw new IllegalArgumentException("timezone must not be blank");
            }
            this.timezone = timezone;
        }

        public Duration getTimeout() {
            return timeout;
        }

        public void setTimeout(Duration timeout) {
            if (timeout == null || timeout.isZero() || timeout.isNegative()) {
                throw new IllegalArgumentException("timeout must be positive");
            }
            this.timeout = timeout;
        }
    }
}

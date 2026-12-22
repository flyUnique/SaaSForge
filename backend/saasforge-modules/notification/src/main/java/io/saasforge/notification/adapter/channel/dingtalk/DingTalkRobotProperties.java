package io.saasforge.notification.adapter.channel.dingtalk;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "saasforge.notification.dingtalk.robot")
public class DingTalkRobotProperties {

    private boolean enabled;
    private Duration requestTimeout = Duration.ofSeconds(10);

    public void validate() {
        if (!enabled) {
            return;
        }
        if (requestTimeout == null || requestTimeout.isNegative() || requestTimeout.isZero()) {
            throw new IllegalArgumentException("DingTalk robot requestTimeout must be positive when enabled");
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Duration getRequestTimeout() {
        return requestTimeout == null ? Duration.ofSeconds(10) : requestTimeout;
    }

    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }
}

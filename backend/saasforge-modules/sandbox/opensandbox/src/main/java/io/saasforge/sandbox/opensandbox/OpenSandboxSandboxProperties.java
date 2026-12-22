package io.saasforge.sandbox.opensandbox;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "saasforge.sandbox.opensandbox", ignoreUnknownFields = false)
public class OpenSandboxSandboxProperties {

    private boolean enabled;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

}

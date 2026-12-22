package io.saasforge.app.auth.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "saasforge.dingtalk.login", ignoreUnknownFields = false)
public class DingtalkSsoProperties {
    // Preserve percent encoding in nested URL parameters; Spring URI binding re-encodes it.
    private String url;

    public String getUrl() { return url; }
    public void setUrl(String value) { url = value; }

    public boolean configured() {
        return url != null && !url.isBlank();
    }

    @Override
    public String toString() { return "DingtalkSsoProperties[configured=" + configured() + "]"; }
}

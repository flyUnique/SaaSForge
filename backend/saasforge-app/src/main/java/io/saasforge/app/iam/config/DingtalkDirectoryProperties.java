package io.saasforge.app.iam.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "saasforge.dingtalk.sync", ignoreUnknownFields = false)
public class DingtalkDirectoryProperties {
    // Preserve percent encoding in nested URL parameters; Spring URI binding re-encodes it.
    private String url;
    private String key;
    private String enterpriseNamespace = "dingtalk-directory";

    public String getUrl() { return url; }
    public void setUrl(String value) { url = value; }
    public String getKey() { return key; }
    public void setKey(String value) { key = value; }
    public String getEnterpriseNamespace() { return enterpriseNamespace; }
    public void setEnterpriseNamespace(String value) { enterpriseNamespace = value; }

    public boolean configured() {
        boolean hasUrl = url != null && !url.isBlank();
        boolean hasKey = key != null && !key.isBlank();
        if (hasUrl != hasKey) {
            throw new IllegalArgumentException("Directory sync URL and RSA key must be configured together");
        }
        if (hasUrl && (enterpriseNamespace == null || enterpriseNamespace.isBlank())) {
            throw new IllegalArgumentException("Directory sync enterprise namespace must be configured");
        }
        return hasUrl;
    }

    @Override
    public String toString() { return "DingtalkDirectoryProperties[credentials=redacted]"; }
}

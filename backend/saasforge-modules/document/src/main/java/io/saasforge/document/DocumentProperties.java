package io.saasforge.document;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "saasforge.document")
public class DocumentProperties {

    private boolean allowLocalTemplateSource = false;
    private String localTemplateRoot;

    public boolean isAllowLocalTemplateSource() {
        return allowLocalTemplateSource;
    }

    public void setAllowLocalTemplateSource(boolean allowLocalTemplateSource) {
        this.allowLocalTemplateSource = allowLocalTemplateSource;
    }

    public String getLocalTemplateRoot() {
        return localTemplateRoot;
    }

    public void setLocalTemplateRoot(String localTemplateRoot) {
        this.localTemplateRoot = localTemplateRoot;
    }
}

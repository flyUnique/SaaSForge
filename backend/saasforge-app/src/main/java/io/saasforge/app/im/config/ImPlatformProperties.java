package io.saasforge.app.im.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import java.util.Set;

@ConfigurationProperties("saasforge.im")
public record ImPlatformProperties(Set<String> approvedOrigins, Set<String> attachmentContentTypes) {
    public ImPlatformProperties {
        approvedOrigins=approvedOrigins==null?Set.of():Set.copyOf(approvedOrigins);
        attachmentContentTypes=attachmentContentTypes==null?Set.of("application/pdf", "image/png", "image/jpeg", "image/gif", "image/webp", "text/plain", "application/octet-stream"):Set.copyOf(attachmentContentTypes);
    }
}

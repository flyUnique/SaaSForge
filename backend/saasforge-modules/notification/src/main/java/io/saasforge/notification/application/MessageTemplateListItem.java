package io.saasforge.notification.application;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.saasforge.notification.domain.MessageTemplate;

import java.util.Objects;

/**
 * Admin list row: head (or live published) template plus version summary fields.
 */
public record MessageTemplateListItem(
        @JsonUnwrapped MessageTemplate template,
        Integer livePublishedVersion,
        int latestVersion,
        int versionCount
) {

    public MessageTemplateListItem {
        Objects.requireNonNull(template, "template must not be null");
        if (latestVersion < 1) {
            throw new IllegalArgumentException("latestVersion must be positive");
        }
        if (versionCount < 1) {
            throw new IllegalArgumentException("versionCount must be positive");
        }
        if (latestVersion < template.version()) {
            throw new IllegalArgumentException("latestVersion must be >= template.version");
        }
    }

    public static MessageTemplateListItem of(
            MessageTemplate template,
            Integer livePublishedVersion,
            int latestVersion,
            int versionCount
    ) {
        return new MessageTemplateListItem(template, livePublishedVersion, latestVersion, versionCount);
    }
}

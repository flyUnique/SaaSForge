package io.saasforge.notification.application;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.saasforge.notification.domain.InboxMessage;

public record InboxMessageView(
        @JsonUnwrapped InboxMessage message,
        String renderedContent
) {
}

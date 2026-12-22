package io.saasforge.notification.application;

import io.saasforge.error.ErrorType;
import io.saasforge.notification.domain.InboxMessage;

import java.util.Objects;

public final class InboxMessageViewFactory {

    private final MarkdownMessageBodyRenderer markdownRenderer;

    public InboxMessageViewFactory(MarkdownMessageBodyRenderer markdownRenderer) {
        this.markdownRenderer = Objects.requireNonNull(markdownRenderer, "markdownRenderer must not be null");
    }

    public InboxMessageView create(InboxMessage message) {
        Objects.requireNonNull(message, "message must not be null");
        String renderedContent = switch (message.contentFormat()) {
            case PLAIN_TEXT -> null;
            case MARKDOWN -> markdownRenderer.toSafeHtml(message.content());
            case HTML -> throw new NotificationException(
                    ErrorType.BAD_REQUEST,
                    "NOTIFICATION_CONTENT_FORMAT_UNSUPPORTED",
                    "inbox does not support HTML content"
            );
        };
        return new InboxMessageView(message, renderedContent);
    }
}

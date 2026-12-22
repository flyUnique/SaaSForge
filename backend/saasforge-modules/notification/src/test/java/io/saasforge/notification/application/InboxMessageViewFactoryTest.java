package io.saasforge.notification.application;

import io.saasforge.notification.application.email.EmailHtmlSanitizer;
import io.saasforge.notification.application.markdown.CommonmarkMarkdownMessageBodyRenderer;
import io.saasforge.notification.domain.InboxMessage;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.RecipientType;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InboxMessageViewFactoryTest {

    private final InboxMessageViewFactory factory = new InboxMessageViewFactory(
            new CommonmarkMarkdownMessageBodyRenderer(new EmailHtmlSanitizer())
    );

    @Test
    void markdownInboxIncludesSafeRenderedContent() {
        InboxMessageView view = factory.create(inbox(MessageContentFormat.MARKDOWN, "**完成**"));

        assertThat(view.message().content()).isEqualTo("**完成**");
        assertThat(view.message().contentFormat()).isEqualTo(MessageContentFormat.MARKDOWN);
        assertThat(view.renderedContent()).isEqualTo("<p><strong>完成</strong></p>\n");
    }

    @Test
    void plainInboxDoesNotInventRenderedHtml() {
        assertThat(factory.create(inbox(MessageContentFormat.PLAIN_TEXT, "完成")).renderedContent()).isNull();
    }

    @Test
    void htmlInboxIsRejectedAsUnsupported() {
        assertThatThrownBy(() -> factory.create(inbox(MessageContentFormat.HTML, "<p>完成</p>")))
                .isInstanceOfSatisfying(NotificationException.class, exception ->
                        assertThat(exception.errorCode()).isEqualTo("NOTIFICATION_CONTENT_FORMAT_UNSUPPORTED"));
    }

    private static InboxMessage inbox(MessageContentFormat contentFormat, String content) {
        return InboxMessage.unread(
                1001L,
                1L,
                2001L,
                RecipientType.CUSTOMER,
                "3001",
                "通知",
                content,
                contentFormat,
                "order",
                "SO-1",
                "{}",
                Instant.parse("2026-08-08T00:00:00Z")
        );
    }
}

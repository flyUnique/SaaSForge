package io.saasforge.notification.application.markdown;

import io.saasforge.error.ErrorType;
import io.saasforge.notification.application.MarkdownMessageBodyRenderer;
import io.saasforge.notification.application.NotificationException;
import io.saasforge.notification.application.email.EmailHtmlSanitizer;
import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Image;
import org.commonmark.node.Link;
import org.commonmark.node.LinkReferenceDefinition;
import org.commonmark.node.Node;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.html.HtmlRenderer;
import org.commonmark.renderer.html.UrlSanitizer;
import org.commonmark.renderer.markdown.MarkdownRenderer;

import java.net.URI;
import java.util.Objects;

public final class CommonmarkMarkdownMessageBodyRenderer implements MarkdownMessageBodyRenderer {

    private static final UrlSanitizer HTTP_URLS_ONLY = new UrlSanitizer() {
        @Override
        public String sanitizeLinkUrl(String url) {
            return isHttpUrl(url) ? url : "";
        }

        @Override
        public String sanitizeImageUrl(String url) {
            return "";
        }
    };

    private final Parser parser;
    private final HtmlRenderer htmlRenderer;
    private final MarkdownRenderer markdownRenderer;
    private final EmailHtmlSanitizer htmlSanitizer;

    public CommonmarkMarkdownMessageBodyRenderer(EmailHtmlSanitizer htmlSanitizer) {
        this.parser = Parser.builder().build();
        this.htmlRenderer = HtmlRenderer.builder()
                .escapeHtml(true)
                .sanitizeUrls(true)
                .urlSanitizer(HTTP_URLS_ONLY)
                .build();
        this.markdownRenderer = MarkdownRenderer.builder().build();
        this.htmlSanitizer = Objects.requireNonNull(htmlSanitizer, "htmlSanitizer must not be null");
    }

    @Override
    public String toSafeHtml(String markdown) {
        try {
            return htmlSanitizer.sanitize(htmlRenderer.render(safeDocument(markdown)));
        } catch (RuntimeException exception) {
            throw renderFailure();
        }
    }

    @Override
    public String toSafeMarkdown(String markdown) {
        try {
            return markdownRenderer.render(safeDocument(markdown));
        } catch (RuntimeException exception) {
            throw renderFailure();
        }
    }

    private Node safeDocument(String markdown) {
        Node document = parser.parse(markdown == null ? "" : markdown);
        document.accept(new UnsafeNodeRemovingVisitor());
        return document;
    }

    private static NotificationException renderFailure() {
        return new NotificationException(
                ErrorType.BAD_REQUEST,
                "NOTIFICATION_MARKDOWN_RENDER_FAILED",
                "markdown body cannot be rendered"
        );
    }

    private static boolean isHttpUrl(String value) {
        try {
            String scheme = URI.create(value).getScheme();
            return "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private static final class UnsafeNodeRemovingVisitor extends AbstractVisitor {

        @Override
        public void visit(Image image) {
            image.unlink();
        }

        @Override
        public void visit(Link link) {
            visitChildren(link);
            if (isHttpUrl(link.getDestination())) {
                return;
            }
            unwrap(link);
        }

        @Override
        public void visit(LinkReferenceDefinition definition) {
            if (!isHttpUrl(definition.getDestination())) {
                definition.unlink();
            }
        }

        @Override
        public void visit(HtmlInline htmlInline) {
            htmlInline.unlink();
        }

        @Override
        public void visit(HtmlBlock htmlBlock) {
            htmlBlock.unlink();
        }

        private static void unwrap(Node node) {
            Node child = node.getFirstChild();
            while (child != null) {
                Node next = child.getNext();
                child.unlink();
                node.insertBefore(child);
                child = next;
            }
            node.unlink();
        }
    }
}

package io.saasforge.notification.application.markdown;

import io.saasforge.notification.application.MarkdownMessageBodyRenderer;
import io.saasforge.notification.application.email.EmailHtmlSanitizer;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CommonmarkMarkdownMessageBodyRendererTest {

    private final MarkdownMessageBodyRenderer renderer = new CommonmarkMarkdownMessageBodyRenderer(
            new EmailHtmlSanitizer()
    );

    @Test
    void rendersFormattingButDropsRawHtmlImagesAndDangerousLinks() {
        String html = renderer.toSafeHtml("""
                # 标题
                **加粗** [安全](https://example.com) [危险](javascript:alert(1))
                [危险引用][unsafe]
                ![tracking](https://tracker.example/pixel.png)
                <script>alert(1)</script>

                [unsafe]: javascript:alert(2)
                """);

        assertThat(html)
                .contains("<h1>标题</h1>", "<strong>加粗</strong>", "href=\"https://example.com\"")
                .doesNotContain("javascript:", "tracker.example", "<img", "<script", "alert(1)");
    }

    @Test
    void rejectsRelativeMailAndDataLinksWhileKeepingHttpLinks() {
        String html = renderer.toSafeHtml("""
                [relative](/internal) [mail](mailto:test@example.com)
                [data](data:text/html,unsafe) [http](http://example.com)
                """);

        assertThat(html)
                .contains("href=\"http://example.com\"")
                .doesNotContain("href=\"/internal\"", "mailto:", "data:text");
    }

    @Test
    void normalizesMarkdownForProvidersWithoutRawHtmlImagesOrDangerousLinks() {
        String markdown = renderer.toSafeMarkdown("""
                # 标题
                **加粗** [安全](https://example.com) [危险](javascript:alert(1))
                ![tracking](https://tracker.example/pixel.png)
                <script>alert(1)</script>
                """);

        assertThat(markdown)
                .contains("# 标题", "**加粗**", "[安全](https://example.com)", "危险")
                .doesNotContain("javascript:", "tracker.example", "![", "<script", "alert(1)", "alert(2)");
    }

    @Test
    void sanitizesUnsafeNodesNestedInsideADangerousLink() {
        String markdown = renderer.toSafeMarkdown(
                "[![tracking](https://tracker.example/p.png) <script>alert(1)</script>]"
                        + "(javascript:alert(2))"
        );

        assertThat(markdown)
                .doesNotContain("javascript:", "tracker.example", "![", "<script", "</script>", "alert(2)");
    }
}

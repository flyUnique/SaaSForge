package io.saasforge.notification.application.email;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class EmailHtmlSanitizerTest {

    private final EmailHtmlSanitizer sanitizer = new EmailHtmlSanitizer();

    @Test
    void removesUnsafeHtmlFromEmailSignature() {
        assertThat(sanitizer.sanitize("<p onclick=\"x()\">Hi<script>x()</script></p>"))
                .isEqualTo("<p>Hi</p>");
    }

    @Test
    void keepsSafeEmailFormattingAndLinks() {
        assertThat(sanitizer.sanitize("""
                <table><tr><td><b>Platform Console</b></td></tr></table><a href="https://example.com">site</a><a href="mailto:support@example.com">mail</a>
                """))
                .contains(
                        "<table>",
                        "<b>Platform Console</b>",
                        "href=\"https://example.com\"",
                        "href=\"mailto:support&#64;example.com\""
                );
    }

    @Test
    void keepsSafeMarkdownStructureAndHttpLinks() {
        assertThat(sanitizer.sanitize("""
                <h1>Title</h1><blockquote>Quote</blockquote><pre><code>value</code></pre>
                <hr><a href="http://example.com">site</a>
                """))
                .contains(
                        "<h1>Title</h1>",
                        "<blockquote>Quote</blockquote>",
                        "<pre><code>value</code></pre>",
                        "<hr />",
                        "href=\"http://example.com\""
                );
    }

    @Test
    void removesFormsIframesAndRemoteImages() {
        assertThat(sanitizer.sanitize("""
                <form><input name="x"></form><iframe src="https://example.com"></iframe><img src="https://example.com/a.png"><p>Safe</p>
                """).trim())
                .isEqualTo("<p>Safe</p>");
    }

    @Test
    void keepsSafeEmailStylesAndTableImageAttributes() {
        String sanitized = sanitizer.sanitize("""
                <div style="margin:0;background:#f4f1ea;padding:32px;color:#1f2933;position:absolute">
                  <table role="presentation" cellpadding="0" cellspacing="0" style="border-collapse:collapse;width:100%">
                    <tr><td style="width:44px;vertical-align:middle">
                      <img src="cid:platform-logo" width="42" height="42" alt="SaaSForge利柏思 logo" style="display:block;border:0">
                    </td></tr>
                  </table>
                </div>
                """);

        assertThat(sanitized)
                .contains("style=\"margin:0;background:#f4f1ea;padding:32px;color:#1f2933\"")
                .contains("role=\"presentation\"")
                .contains("cellpadding=\"0\"")
                .contains("cellspacing=\"0\"")
                .contains("style=\"border-collapse:collapse;width:100%\"")
                .contains("<img src=\"cid:platform-logo\" width=\"42\" height=\"42\" alt=\"SaaSForge利柏思 logo\" style=\"display:block;border:0\" />")
                .doesNotContain("position");
    }

    @Test
    void keepsCidSignatureImagesAndRejectsNonCidImages() {
        String sanitized = sanitizer.sanitize("""
                <img src="cid:signature-logo" alt="Platform Console">
                <img src="https://example.com/logo.png" alt="remote">
                <img src="data:image/png;base64,abc" alt="data">
                """);

        assertThat(sanitized)
                .contains("<img src=\"cid:signature-logo\" alt=\"Platform Console\" />")
                .doesNotContain("https://example.com", "data:image");
    }
}

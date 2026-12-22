package io.saasforge.notification.application.email;

import org.owasp.html.CssSchema;
import org.owasp.html.HtmlPolicyBuilder;
import org.owasp.html.PolicyFactory;

import java.util.List;
import java.util.regex.Pattern;

public final class EmailHtmlSanitizer {

    private static final Pattern CID_IMAGE_SOURCE = Pattern.compile("cid:[A-Za-z0-9._-]{1,80}");
    private static final Pattern SAFE_ALT_TEXT = Pattern.compile("[^<>]{0,120}");
    private static final Pattern SAFE_DIMENSION = Pattern.compile("\\d{1,4}");
    private static final Pattern TABLE_ROLE = Pattern.compile("presentation");
    private static final CssSchema EMAIL_CSS = CssSchema.withProperties(List.of(
            "background",
            "background-color",
            "border",
            "border-bottom",
            "border-collapse",
            "border-left",
            "border-radius",
            "border-right",
            "border-top",
            "color",
            "display",
            "font-family",
            "font-size",
            "font-weight",
            "height",
            "line-height",
            "margin",
            "margin-bottom",
            "margin-left",
            "margin-right",
            "margin-top",
            "max-width",
            "padding",
            "padding-bottom",
            "padding-left",
            "padding-right",
            "padding-top",
            "text-align",
            "text-decoration",
            "vertical-align",
            "width"
    ));

    private static final PolicyFactory POLICY = new HtmlPolicyBuilder()
            .allowStyling(EMAIL_CSS)
            .allowElements(
                    "p", "br", "span", "div",
                    "b", "strong", "i", "em", "u",
                    "ul", "ol", "li",
                    "h1", "h2", "h3", "h4", "h5", "h6",
                    "blockquote", "pre", "code", "hr",
                    "table", "thead", "tbody", "tr", "td", "th"
            )
            .allowElements("a")
            .allowElements("img")
            .allowUrlProtocols("http", "https", "mailto", "cid")
            .allowAttributes("href").onElements("a")
            .allowAttributes("src").matching(CID_IMAGE_SOURCE).onElements("img")
            .allowAttributes("alt").matching(SAFE_ALT_TEXT).onElements("img")
            .allowAttributes("width", "height").matching(SAFE_DIMENSION).onElements("img", "table", "td", "th")
            .allowAttributes("role").matching(TABLE_ROLE).onElements("table")
            .allowAttributes("cellpadding", "cellspacing", "border").matching(SAFE_DIMENSION).onElements("table")
            .allowAttributes("colspan", "rowspan").onElements("td", "th")
            .disallowWithoutAttributes("img")
            .toFactory();

    public String sanitize(String html) {
        if (html == null || html.isBlank()) {
            return "";
        }
        return POLICY.sanitize(html);
    }
}

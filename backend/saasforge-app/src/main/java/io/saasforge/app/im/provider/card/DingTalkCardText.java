package io.saasforge.app.im.provider.card;

import io.saasforge.app.im.provider.device.DingTalkCardProtocol;
import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Image;
import org.commonmark.node.Link;
import org.commonmark.node.LinkReferenceDefinition;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.markdown.MarkdownRenderer;
import org.springframework.web.util.HtmlUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Locale;
import java.util.regex.Pattern;

public final class DingTalkCardText {
    private static final String TRUNCATED = "\n\n（内容已截断）";
    private static final Pattern PRIVATE_TAG = Pattern.compile("(?i)<\\s*(/?)\\s*(thinking|think|analysis|reasoning)\\b");
    private static final Pattern REFERENCES = Pattern.compile(
            "(?i)(?:[a-z][a-z0-9+.-]*://|/?api/v1/|/mnt/workspace/|/workspace/|/var/lib/harness-workspaces/"
                    + "|(?:dev|test|staging|prod)/(?:[0-9a-f-]{36}/|workflow/)?[0-9]{4}/[0-9]{2}/[0-9]{2}/"
                    + "|(?:x-amz-[a-z-]+|q-signature|q-ak)=)[^\\s\\p{Z}<>]+");
    private static final Pattern LINK_DELIMITERS = Pattern.compile("[`\"'\\)\\]\\}]+$");
    private static final Parser PARSER = Parser.builder().build();
    private static final MarkdownRenderer RENDERER = MarkdownRenderer.builder().build();
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private DingTalkCardText() { }

    /** External cards contain display markdown only. References remain in the authorized IM view. */
    public static String render(String text) {
        String display = withoutReferences(withoutPrivateBlocks(answerText(text).replace("\0", "")));
        var document = PARSER.parse(display);
        document.accept(new AbstractVisitor() {
            @Override public void visit(Image image) { image.unlink(); }
            @Override public void visit(LinkReferenceDefinition definition) { definition.unlink(); }
            @Override public void visit(HtmlBlock block) { block.unlink(); }
            @Override public void visit(HtmlInline inline) { inline.unlink(); }
            @Override public void visit(Link link) {
                visitChildren(link);
                while (link.getFirstChild() != null) {
                    var child = link.getFirstChild();
                    child.unlink();
                    link.insertBefore(child);
                }
                link.unlink();
            }
        });
        return bounded(withoutReferences(RENDERER.render(document)).strip());
    }

    private static String answerText(String text) {
        if (!text.stripLeading().startsWith("{")) { return text; }
        try {
            var body = JSON.readTree(text);
            // Match the IM workbench's display rule for a complete, single-string answer envelope.
            if (body.isObject() && body.size() == 1) {
                if (body.path("answer").isTextual()) { return body.path("answer").asString(); }
                if (body.path("text").isTextual()) { return body.path("text").asString(); }
            }
        } catch (JacksonException ordinaryText) {
            // A prose answer can begin with a brace.
        }
        return text;
    }

    private static String withoutReferences(String text) {
        return REFERENCES.matcher(text).replaceAll(match -> {
            var delimiters = LINK_DELIMITERS.matcher(match.group());
            return "［链接已省略］" + (delimiters.find() ? delimiters.group() : "");
        });
    }

    private static String withoutPrivateBlocks(String text) {
        String decoded = HtmlUtils.htmlUnescape(text);
        var tags = PRIVATE_TAG.matcher(decoded);
        if (!tags.find()) { return text; }
        var open = new ArrayDeque<String>();
        var visible = new StringBuilder();
        int position = 0;
        do {
            if (open.isEmpty()) { visible.append(decoded, position, tags.start()); }
            int end = decoded.indexOf('>', tags.end());
            if (end < 0) { return visible.toString(); }
            String tag = tags.group(2).toLowerCase(Locale.ROOT);
            if (tags.group(1).isEmpty()) {
                open.push(tag);
            } else if (tag.equals(open.peek())) {
                open.pop();
            }
            position = end + 1;
        } while (tags.find(position));
        if (open.isEmpty()) { visible.append(decoded, position, decoded.length()); }
        return visible.toString();
    }

    private static String bounded(String text) {
        int limit = DingTalkCardProtocol.TEXT_BYTES;
        if (text.getBytes(StandardCharsets.UTF_8).length <= limit) { return text; }
        limit -= TRUNCATED.getBytes(StandardCharsets.UTF_8).length;
        int offset = 0;
        while (offset < text.length()) {
            int code = text.codePointAt(offset);
            int size = code < 0x80 ? 1 : code < 0x800 ? 2 : code < 0x10000 ? 3 : 4;
            if (size > limit) { break; }
            limit -= size;
            offset += Character.charCount(code);
        }
        return text.substring(0, offset).stripTrailing() + TRUNCATED;
    }
}

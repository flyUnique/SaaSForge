package io.saasforge.reporting.domain.definition;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public record ReportCellStyle(
        String numberFormat,
        String dateFormat,
        boolean bold,
        boolean italic,
        HorizontalAlignment horizontalAlignment,
        VerticalAlignment verticalAlignment,
        Border border,
        Fill fill,
        boolean visible,
        @JsonInclude(JsonInclude.Include.NON_NULL) Integer fontSize,
        @JsonInclude(JsonInclude.Include.NON_NULL) String fontColor,
        @JsonInclude(JsonInclude.Include.NON_NULL) Border borderTop,
        @JsonInclude(JsonInclude.Include.NON_NULL) Border borderRight,
        @JsonInclude(JsonInclude.Include.NON_NULL) Border borderBottom,
        @JsonInclude(JsonInclude.Include.NON_NULL) Border borderLeft
) {

    private static final Pattern URI_SCHEME = Pattern.compile(
            "(?i)(?<![a-z0-9+.-])([a-z][a-z0-9+.-]*):"
    );
    private static final Set<String> DATE_TIME_TOKENS = Set.of(
            "H", "HH", "h", "hh", "K", "KK", "k", "kk", "m", "mm", "s", "ss"
    );

    public ReportCellStyle {
        if (fontSize != null && (fontSize < 8 || fontSize > 48)) throw new IllegalArgumentException("fontSize must be between 8 and 48");
        if (fontColor != null && !fontColor.matches("#[0-9a-fA-F]{6}")) throw new IllegalArgumentException("fontColor must be a six-digit hex color");
        validateFormat(numberFormat, "numberFormat");
        validateFormat(dateFormat, "dateFormat");
    }

    public ReportCellStyle(String numberFormat, String dateFormat, boolean bold, boolean italic,
                           HorizontalAlignment horizontalAlignment, VerticalAlignment verticalAlignment,
                           Border border, Fill fill, boolean visible) {
        this(numberFormat, dateFormat, bold, italic, horizontalAlignment, verticalAlignment,
                border, fill, visible, null, null, null, null, null, null);
    }

    private static void validateFormat(String value, String name) {
        if (value != null && (value.length() > 128
                || value.contains("<")
                || value.contains(">")
                || containsUriScheme(value)
                || value.matches("(?is).*\\b(url|expression|var)\\s*\\(.*"))) {
            throw new IllegalArgumentException(name + " contains unsupported format content");
        }
    }

    private static boolean containsUriScheme(String value) {
        Matcher matcher = URI_SCHEME.matcher(value);
        while (matcher.find()) {
            if (!isTimePatternSeparator(value, matcher)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isTimePatternSeparator(String value, Matcher matcher) {
        if (!DATE_TIME_TOKENS.contains(matcher.group(1))) {
            return false;
        }
        int tokenStart = matcher.end();
        int tokenEnd = tokenStart;
        while (tokenEnd < value.length() && Character.isLetter(value.charAt(tokenEnd))) {
            tokenEnd++;
        }
        return DATE_TIME_TOKENS.contains(value.substring(tokenStart, tokenEnd));
    }

    public enum HorizontalAlignment {
        LEFT,
        CENTER,
        RIGHT
    }

    public enum VerticalAlignment {
        TOP,
        MIDDLE,
        BOTTOM
    }

    public enum Border {
        NONE,
        THIN,
        MEDIUM,
        THICK
    }

    public enum Fill {
        NONE,
        GRAY,
        BLUE,
        GREEN,
        YELLOW,
        RED
    }
}

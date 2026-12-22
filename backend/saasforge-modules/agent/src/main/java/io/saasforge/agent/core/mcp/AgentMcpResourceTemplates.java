package io.saasforge.agent.core.mcp;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * RFC 6570 string-scalar expansion: all eight operators, Unicode prefixes and scalar explode.
 * Composite list/map values are outside the published Skill contract. Every variable must be supplied.
 * Expanded absolute URIs remain parameters to the authorized MCP connection, never network targets.
 */
public final class AgentMcpResourceTemplates {
    private static final int MAX_URI_LENGTH = 2048;
    private static final String OPERATORS = "+#./;?&";
    private static final String RESERVED = ":/?#[]@!$&'()*+,;=";
    private static final String HEX = "0123456789ABCDEF";
    private static final String VARCHAR = "(?:[A-Za-z0-9_]|%[0-9A-Fa-f]{2})";
    private static final Pattern VARIABLE = Pattern.compile("(" + VARCHAR + "(?:\\.?" + VARCHAR + ")*)(?::([1-9][0-9]{0,3})|\\*)?");

    private AgentMcpResourceTemplates() {
    }

    public static void validate(String uriTemplate) {
        parse(uriTemplate);
    }

    /** Portable scalar-argument expansion shape; environment URI literals are selected on the target. */
    public record ExpressionContract(String operator, List<ParameterContract> parameters) {
        public ExpressionContract { parameters = List.copyOf(parameters); }
    }
    public record ParameterContract(String name, int prefixLength) { }
    public static List<ExpressionContract> schemaExpressions(String uriTemplate) {
        return parse(uriTemplate).stream().filter(segment -> segment.literal == null)
                .map(segment -> new ExpressionContract(segment.operator == 0 ? "" : Character.toString(segment.operator),
                        segment.variables.stream().map(variable -> new ParameterContract(variable.name, variable.prefixLength)).toList())).toList();
    }

    public static String expand(String uriTemplate, Map<String, String> arguments) {
        List<Segment> segments = parse(uriTemplate);
        Set<String> names = new HashSet<>();
        segments.forEach(segment -> segment.variables.forEach(variable -> names.add(variable.name)));
        if (arguments == null || !names.equals(arguments.keySet())) throw invalid();
        arguments.forEach((name, value) -> {
            if (value == null || value.length() > 16_384) throw invalid();
            requireUnicode(value);
        });
        StringBuilder result = new StringBuilder();
        for (Segment segment : segments) {
            if (segment.literal != null) {
                result.append(segment.literal);
            } else {
                char operator = segment.operator;
                boolean named = operator == ';' || operator == '?' || operator == '&';
                boolean reserved = operator == '+' || operator == '#';
                String prefix = operator == 0 || operator == '+' ? "" : String.valueOf(operator);
                String separator = switch (operator) {
                    case '.', '/' -> String.valueOf(operator);
                    case ';' -> ";";
                    case '?', '&' -> "&";
                    default -> ",";
                };
                result.append(prefix);
                boolean first = true;
                for (Variable variable : segment.variables) {
                    if (!first) result.append(separator);
                    first = false;
                    String value = arguments.get(variable.name);
                    if (variable.prefixLength > 0) value = prefix(value, variable.prefixLength);
                    if (named) {
                        result.append(variable.name);
                        if (operator != ';' || !value.isEmpty()) result.append('=');
                    }
                    appendEncoded(result, value, reserved);
                }
            }
            requireBounded(result);
        }
        try {
            URI uri = URI.create(result.toString());
            if (!uri.isAbsolute() || uri.getRawSchemeSpecificPart() == null || uri.getRawSchemeSpecificPart().isEmpty()) {
                throw invalid();
            }
            return result.toString();
        } catch (IllegalArgumentException exception) {
            throw invalid();
        }
    }

    private static List<Segment> parse(String value) {
        if (value == null || value.isBlank() || value.length() > MAX_URI_LENGTH) throw invalid();
        requireUnicode(value);
        List<Segment> segments = new ArrayList<>();
        int offset = 0;
        while (offset < value.length()) {
            int start = value.indexOf('{', offset);
            if (start < 0) start = value.length();
            if (start > offset) segments.add(new Segment(literal(value.substring(offset, start)), (char) 0, List.of()));
            if (start == value.length()) break;
            int end = value.indexOf('}', start + 1);
            if (end < 0) throw invalid();
            String expression = value.substring(start + 1, end);
            if (expression.isEmpty()) throw invalid();
            char operator = OPERATORS.indexOf(expression.charAt(0)) >= 0 ? expression.charAt(0) : 0;
            if (operator != 0) expression = expression.substring(1);
            List<Variable> variables = new ArrayList<>();
            for (String specification : expression.split(",", -1)) {
                var match = VARIABLE.matcher(specification);
                if (!match.matches()) throw invalid();
                variables.add(new Variable(match.group(1), match.group(2) == null ? 0 : Integer.parseInt(match.group(2))));
            }
            segments.add(new Segment(null, operator, List.copyOf(variables)));
            offset = end + 1;
        }
        return List.copyOf(segments);
    }

    private static String literal(String value) {
        for (int i = 0; i < value.length();) {
            int cp = value.codePointAt(i);
            if (cp == '%') {
                if (percentByte(value, i) < 0) throw invalid();
                i += 3;
                continue;
            }
            // RFC 6570 section 2.1 with verified erratum 6937 / RFC 3987 ucschar and iprivate.
            if (cp < 128) {
                if (cp <= 32 || cp == 127 || "\"<>\\^`{|}".indexOf(cp) >= 0) throw invalid();
            } else if (cp < 0xA0 || (cp >= 0xFDD0 && cp <= 0xFDEF)
                    || (cp >= 0xFFF0 && cp <= 0xFFFF) || (cp & 0xFFFF) >= 0xFFFE) {
                throw invalid();
            }
            i += Character.charCount(cp);
        }
        StringBuilder encoded = new StringBuilder();
        appendEncoded(encoded, value, true);
        return encoded.toString();
    }

    private static void appendEncoded(StringBuilder target, String value, boolean reserved) {
        for (int i = 0; i < value.length();) {
            int cp = value.codePointAt(i);
            if (reserved && cp == '%' && percentByte(value, i) >= 0) {
                target.append(value, i, i + 3);
                i += 3;
            } else {
                if (unreserved(cp) || (reserved && cp < 128 && RESERVED.indexOf(cp) >= 0)) {
                    target.appendCodePoint(cp);
                } else {
                    for (byte octet : new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8)) {
                        int unsigned = octet & 0xFF;
                        target.append('%').append(HEX.charAt(unsigned >>> 4)).append(HEX.charAt(unsigned & 15));
                    }
                }
                i += Character.charCount(cp);
            }
            requireBounded(target);
        }
    }

    private static boolean unreserved(int cp) {
        return cp >= 'A' && cp <= 'Z' || cp >= 'a' && cp <= 'z' || cp >= '0' && cp <= '9'
                || cp == '-' || cp == '.' || cp == '_' || cp == '~';
    }

    private static String prefix(String value, int length) {
        int end = 0;
        for (int count = 0; count < length && end < value.length(); count++) {
            int octet = percentByte(value, end);
            end += octet < 0 ? Character.charCount(value.codePointAt(end)) : percentCharacterLength(value, end, octet);
        }
        return value.substring(0, end);
    }

    /** Count a valid UTF-8 pct-encoded sequence as one character without decoding or splitting its triplets. */
    private static int percentCharacterLength(String value, int offset, int first) {
        int width = first >= 0xC2 && first <= 0xDF ? 2 : first >= 0xE0 && first <= 0xEF ? 3
                : first >= 0xF0 && first <= 0xF4 ? 4 : 1;
        for (int i = 1; i < width; i++) {
            int next = percentByte(value, offset + i * 3);
            if (next < 0x80 || next > 0xBF) return 3;
            if (i == 1 && (first == 0xE0 && next < 0xA0 || first == 0xED && next >= 0xA0
                    || first == 0xF0 && next < 0x90 || first == 0xF4 && next >= 0x90)) return 3;
        }
        return width * 3;
    }

    private static int percentByte(String value, int offset) {
        if (offset + 2 >= value.length() || value.charAt(offset) != '%') return -1;
        int high = asciiHex(value.charAt(offset + 1));
        int low = asciiHex(value.charAt(offset + 2));
        return high < 0 || low < 0 ? -1 : high * 16 + low;
    }

    private static int asciiHex(char ch) {
        return ch >= '0' && ch <= '9' ? ch - '0' : ch >= 'A' && ch <= 'F' ? ch - 'A' + 10
                : ch >= 'a' && ch <= 'f' ? ch - 'a' + 10 : -1;
    }

    private static void requireUnicode(String value) {
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (Character.isHighSurrogate(ch)) {
                if (++i >= value.length() || !Character.isLowSurrogate(value.charAt(i))) throw invalid();
            } else if (Character.isLowSurrogate(ch)) throw invalid();
        }
    }

    private static void requireBounded(StringBuilder value) {
        if (value.length() > MAX_URI_LENGTH) throw invalid();
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("invalid MCP resource template or arguments");
    }

    private record Segment(String literal, char operator, List<Variable> variables) { }
    private record Variable(String name, int prefixLength) { }
}

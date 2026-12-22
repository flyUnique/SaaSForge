package io.saasforge.dataexchange.adapter.sql.jdbc;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Collections;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

final class NamedParameterSql {

    private static final Set<String> NON_EXPRESSION_KEYWORDS = Set.of(
            "all",
            "and",
            "as",
            "between",
            "by",
            "case",
            "distinct",
            "else",
            "except",
            "exists",
            "fetch",
            "from",
            "having",
            "in",
            "intersect",
            "into",
            "is",
            "join",
            "like",
            "limit",
            "not",
            "offset",
            "on",
            "or",
            "returning",
            "select",
            "set",
            "then",
            "union",
            "values",
            "when",
            "where"
    );

    private final String jdbcSql;
    private final List<String> parameterNames;
    private Map<String, Object> expandedParameters = Map.of();

    private NamedParameterSql(String jdbcSql, List<String> parameterNames) {
        this.jdbcSql = jdbcSql;
        this.parameterNames = List.copyOf(parameterNames);
    }

    static NamedParameterSql compile(
            String sql,
            Set<String> userParameterNames,
            Set<String> trustedParameterNames
    ) {
        return compile(sql, userParameterNames, trustedParameterNames, false, null, false);
    }

    static NamedParameterSql compileForMetadata(
            String sql,
            Set<String> trustedParameterNames
    ) {
        return compile(sql, Set.of(), trustedParameterNames, true, null, false);
    }

    static NamedParameterSql compile(String sql, Set<String> userNames, Set<String> trustedNames,
                                     Map<String, Object> parameters, boolean expandLists) {
        return compile(sql, userNames, trustedNames, false, new LinkedHashMap<>(parameters), expandLists);
    }

    Map<String, Object> boundParameters(Map<String, Object> original) {
        return expandedParameters.isEmpty() ? original : expandedParameters;
    }

    private static NamedParameterSql compile(
            String sql,
            Set<String> userParameterNames,
            Set<String> trustedParameterNames,
            boolean allowAnyUserParameter, Map<String, Object> parameters, boolean expandLists
    ) {
        Objects.requireNonNull(sql, "sql");
        Objects.requireNonNull(userParameterNames, "userParameterNames");
        Objects.requireNonNull(trustedParameterNames, "trustedParameterNames");

        StringBuilder jdbcSql = new StringBuilder(sql.length());
        List<String> parameterNames = new ArrayList<>();
        int index = 0;
        while (index < sql.length()) {
            char current = sql.charAt(index);
            if (current == '\'') {
                index = copySingleQuoted(sql, index, jdbcSql);
            } else if (current == '"') {
                index = copyDoubleQuoted(sql, index, jdbcSql);
            } else if (startsWith(sql, index, "--")) {
                index = copyLineComment(sql, index, jdbcSql);
            } else if (startsWith(sql, index, "/*")) {
                index = copyBlockComment(sql, index, jdbcSql);
            } else if (current == '$') {
                index = copyDollarBodyOrCharacter(sql, index, jdbcSql);
            } else if (current == ':') {
                index = compileParameter(
                        sql,
                        index,
                        jdbcSql,
                        parameterNames,
                        userParameterNames,
                        trustedParameterNames,
                        allowAnyUserParameter, parameters, expandLists
                );
            } else if (current == '?') {
                if (!isJsonQuestionOperator(sql, index)) {
                    throw new IllegalArgumentException("Positional parameters are not allowed");
                }
                jdbcSql.append(isSingleJsonExistenceOperator(sql, index) ? "??" : "?");
                index++;
            } else {
                jdbcSql.append(current);
                index++;
            }
        }
        NamedParameterSql result = new NamedParameterSql(jdbcSql.toString(), parameterNames);
        if (parameters != null) result.expandedParameters = Collections.unmodifiableMap(parameters);
        return result;
    }

    String jdbcSql() {
        return jdbcSql;
    }

    List<String> parameterNames() {
        return parameterNames;
    }

    private static int compileParameter(
            String sql,
            int index,
            StringBuilder output,
            List<String> orderedNames,
            Set<String> userNames,
            Set<String> trustedNames,
            boolean allowAnyUserParameter, Map<String, Object> parameters, boolean expandLists
    ) {
        if (startsWith(sql, index, ":::")) {
            throw new IllegalArgumentException("Malformed parameter");
        }
        if (startsWith(sql, index, "::")) {
            output.append("::");
            return index + 2;
        }
        int nameStart = index + 1;
        if (nameStart >= sql.length() || !isIdentifierStart(sql.charAt(nameStart))) {
            throw new IllegalArgumentException("Malformed parameter");
        }
        int nameEnd = nameStart + 1;
        while (nameEnd < sql.length() && isIdentifierPart(sql.charAt(nameEnd))) {
            nameEnd++;
        }
        if (nameEnd < sql.length() && sql.charAt(nameEnd) == '-') {
            throw new IllegalArgumentException("Malformed parameter");
        }
        String name = sql.substring(nameStart, nameEnd);
        boolean reserved = name.startsWith("__");
        boolean allowed = reserved ? trustedNames.contains(name) : allowAnyUserParameter || userNames.contains(name);
        if (!allowed) {
            throw new IllegalArgumentException("Unknown parameter");
        }
        if (expandLists && Set.of("__orgIds", "__positionIds").contains(name)) {
            if (!(parameters.get(name) instanceof List<?> values) || values.size() > 10_000) {
                throw new IllegalArgumentException("Invalid trusted collection parameter");
            }
            if (values.isEmpty()) {
                output.append("NULL");
            } else {
                for (int i = 0; i < values.size(); i++) {
                    if (i > 0) output.append(", ");
                    output.append('?');
                    String expandedName = name + "$" + i;
                    if (!(values.get(i) instanceof Long)) throw new IllegalArgumentException("Invalid scope ID");
                    parameters.put(expandedName, values.get(i));
                    orderedNames.add(expandedName);
                }
            }
        } else {
            output.append('?');
            orderedNames.add(name);
        }
        return nameEnd;
    }

    private static int copySingleQuoted(String sql, int start, StringBuilder output) {
        int index = start;
        output.append(sql.charAt(index++));
        while (index < sql.length()) {
            char current = sql.charAt(index);
            output.append(current);
            index++;
            if (current == '\'') {
                if (index < sql.length() && sql.charAt(index) == '\'') {
                    output.append('\'');
                    index++;
                } else {
                    return index;
                }
            }
        }
        return index;
    }

    private static int copyDoubleQuoted(String sql, int start, StringBuilder output) {
        int index = start;
        output.append(sql.charAt(index++));
        while (index < sql.length()) {
            char current = sql.charAt(index);
            output.append(current);
            index++;
            if (current == '"') {
                if (index < sql.length() && sql.charAt(index) == '"') {
                    output.append('"');
                    index++;
                } else {
                    return index;
                }
            }
        }
        return index;
    }

    private static int copyLineComment(String sql, int start, StringBuilder output) {
        int index = start;
        while (index < sql.length()) {
            char current = sql.charAt(index++);
            output.append(current);
            if (current == '\n') {
                break;
            }
        }
        return index;
    }

    private static int copyBlockComment(String sql, int start, StringBuilder output) {
        int index = start;
        while (index < sql.length()) {
            if (startsWith(sql, index, "*/")) {
                output.append("*/");
                return index + 2;
            }
            output.append(sql.charAt(index++));
        }
        return index;
    }

    private static int copyDollarBodyOrCharacter(String sql, int start, StringBuilder output) {
        int tagEnd = start + 1;
        while (tagEnd < sql.length() && isIdentifierPart(sql.charAt(tagEnd))) {
            tagEnd++;
        }
        if (tagEnd >= sql.length() || sql.charAt(tagEnd) != '$') {
            output.append('$');
            return start + 1;
        }
        String delimiter = sql.substring(start, tagEnd + 1);
        int closing = sql.indexOf(delimiter, tagEnd + 1);
        if (closing < 0) {
            output.append(sql, start, sql.length());
            return sql.length();
        }
        int end = closing + delimiter.length();
        output.append(sql, start, end);
        return end;
    }

    private static boolean isJsonQuestionOperator(String sql, int index) {
        return (index + 1 < sql.length() && (sql.charAt(index + 1) == '|' || sql.charAt(index + 1) == '&'))
                || (index > 0 && sql.charAt(index - 1) == '@')
                || isSingleJsonExistenceOperator(sql, index);
    }

    private static boolean isSingleJsonExistenceOperator(String sql, int index) {
        if ((index + 1 < sql.length()
                && (sql.charAt(index + 1) == '|' || sql.charAt(index + 1) == '&'))
                || (index > 0 && sql.charAt(index - 1) == '@')) {
            return false;
        }
        int previous = previousNonWhitespace(sql, index - 1);
        int next = nextNonWhitespace(sql, index + 1);
        if (previous < 0 || next >= sql.length()
                || !canEndExpression(sql.charAt(previous))
                || !canStartExpression(sql.charAt(next))) {
            return false;
        }
        String previousWord = wordEndingAt(sql, previous);
        if (previousWord != null && NON_EXPRESSION_KEYWORDS.contains(previousWord)) {
            return false;
        }
        String nextWord = wordStartingAt(sql, next);
        return nextWord == null || !NON_EXPRESSION_KEYWORDS.contains(nextWord);
    }

    private static int previousNonWhitespace(String sql, int index) {
        int current = index;
        while (current >= 0 && Character.isWhitespace(sql.charAt(current))) {
            current--;
        }
        return current;
    }

    private static int nextNonWhitespace(String sql, int index) {
        int current = index;
        while (current < sql.length() && Character.isWhitespace(sql.charAt(current))) {
            current++;
        }
        return current;
    }

    private static boolean canEndExpression(char value) {
        return isIdentifierPart(value)
                || value == '\''
                || value == '"'
                || value == ')'
                || value == ']';
    }

    private static boolean canStartExpression(char value) {
        return isIdentifierStart(value)
                || Character.isDigit(value)
                || value == '\''
                || value == '"'
                || value == ':'
                || value == '$'
                || value == '(';
    }

    private static String wordEndingAt(String sql, int end) {
        if (!isIdentifierPart(sql.charAt(end))) {
            return null;
        }
        int start = end;
        while (start > 0 && isIdentifierPart(sql.charAt(start - 1))) {
            start--;
        }
        return sql.substring(start, end + 1).toLowerCase(Locale.ROOT);
    }

    private static String wordStartingAt(String sql, int start) {
        if (!isIdentifierStart(sql.charAt(start))) {
            return null;
        }
        int end = start + 1;
        while (end < sql.length() && isIdentifierPart(sql.charAt(end))) {
            end++;
        }
        return sql.substring(start, end).toLowerCase(Locale.ROOT);
    }

    private static boolean startsWith(String value, int index, String expected) {
        return value.regionMatches(index, expected, 0, expected.length());
    }

    private static boolean isIdentifierStart(char value) {
        return value == '_' || Character.isLetter(value);
    }

    private static boolean isIdentifierPart(char value) {
        return value == '_' || Character.isLetterOrDigit(value);
    }
}

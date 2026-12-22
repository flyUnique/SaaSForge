package io.saasforge.expression.aviator.safev1;

import io.saasforge.expression.error.ExpressionDiagnostic;
import io.saasforge.expression.error.ExpressionErrorCode;
import io.saasforge.expression.error.ExpressionException;
import io.saasforge.expression.policy.ExpressionHardLimits;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

final class SafeV1Lexer {
    private final String source;
    private final ExpressionHardLimits limits;
    private final List<SafeV1Token> tokens = new ArrayList<>();
    private int index;
    private int line = 1;
    private int column = 1;

    SafeV1Lexer(String source, ExpressionHardLimits limits) {
        this.source = Objects.requireNonNull(source, "source");
        this.limits = Objects.requireNonNull(limits, "limits");
    }

    List<SafeV1Token> tokenize() {
        validateUtf16();
        if (source.getBytes(StandardCharsets.UTF_8).length > limits.sourceBytes()) {
            throw complexity(1, 1);
        }
        while (!atEnd()) {
            char value = advance();
            switch (value) {
                case ' ', '\t', '\r', '\n' -> {
                }
                case '(' -> add(SafeV1TokenType.LEFT_PAREN, "(");
                case ')' -> add(SafeV1TokenType.RIGHT_PAREN, ")");
                case ',' -> add(SafeV1TokenType.COMMA, ",");
                case '.' -> add(SafeV1TokenType.DOT, ".");
                case '!' -> {
                    boolean equal = match('=');
                    add(equal ? SafeV1TokenType.NOT_EQUAL : SafeV1TokenType.NOT, equal ? "!=" : "!");
                }
                case '&' -> {
                    if (!match('&')) {
                        throw syntax(line, column - 1);
                    }
                    add(SafeV1TokenType.AND, "&&");
                }
                case '|' -> {
                    if (!match('|')) {
                        throw syntax(line, column - 1);
                    }
                    add(SafeV1TokenType.OR, "||");
                }
                case '=' -> {
                    if (!match('=')) {
                        throw syntax(line, column - 1);
                    }
                    add(SafeV1TokenType.EQUAL, "==");
                }
                case '>' -> {
                    boolean equal = match('=');
                    add(equal ? SafeV1TokenType.GREATER_OR_EQUAL : SafeV1TokenType.GREATER,
                            equal ? ">=" : ">");
                }
                case '<' -> {
                    boolean equal = match('=');
                    add(equal ? SafeV1TokenType.LESS_OR_EQUAL : SafeV1TokenType.LESS,
                            equal ? "<=" : "<");
                }
                case '\'' -> string();
                case '-' -> {
                    if (atEnd() || !isAsciiDigit(peek())) {
                        throw syntax(line, column - 1);
                    }
                    number(value);
                }
                default -> {
                    if (isAsciiIdentifierStart(value)) {
                        identifier(value);
                    } else if (isAsciiDigit(value)) {
                        number(value);
                    } else {
                        throw syntax(line, column - 1);
                    }
                }
            }
        }
        tokens.add(new SafeV1Token(SafeV1TokenType.EOF, "", line, column));
        return List.copyOf(tokens);
    }

    private void identifier(char first) {
        int startColumn = column - 1;
        StringBuilder value = new StringBuilder().append(first);
        while (!atEnd() && isAsciiIdentifierPart(peek())) {
            value.append(advance());
        }
        String lexeme = value.toString();
        if ("true".equals(lexeme) || "false".equals(lexeme)) {
            add(SafeV1TokenType.BOOLEAN, lexeme, startColumn);
        } else if ("null".equals(lexeme) || "nil".equals(lexeme)) {
            add(SafeV1TokenType.NULL, lexeme, startColumn);
        } else {
            add(SafeV1TokenType.IDENTIFIER, lexeme, startColumn);
        }
    }

    private void number(char first) {
        int startColumn = column - 1;
        StringBuilder value = new StringBuilder().append(first);
        while (!atEnd() && isAsciiDigit(peek())) {
            value.append(advance());
        }
        if (!atEnd() && peek() == '.') {
            value.append(advance());
            if (atEnd() || !isAsciiDigit(peek())) {
                throw syntax(line, column - 1);
            }
            while (!atEnd() && isAsciiDigit(peek())) {
                value.append(advance());
            }
        }
        add(SafeV1TokenType.NUMBER, value.toString(), startColumn);
    }

    private void string() {
        int startLine = line;
        int startColumn = column - 1;
        StringBuilder value = new StringBuilder();
        while (!atEnd()) {
            int currentLine = line;
            int currentColumn = column;
            char current = advance();
            if (current == '\'') {
                if (value.toString().getBytes(StandardCharsets.UTF_8).length > limits.stringBytes()) {
                    throw complexity(startLine, startColumn);
                }
                add(SafeV1TokenType.STRING, value.toString(), startColumn, startLine);
                return;
            }
            if (current == '\\') {
                if (atEnd()) {
                    throw syntax(startLine, startColumn);
                }
                char escaped = advance();
                switch (escaped) {
                    case '\\', '\'', 'n', 'r', 't' -> value.append(unescape(escaped));
                    default -> throw syntax(line, column - 1);
                }
            } else {
                if (Character.isISOControl(current)) {
                    throw syntax(currentLine, currentColumn);
                }
                if (current == '$' && !atEnd() && peek() == '{') {
                    throw syntax(line, column - 1);
                }
                value.append(current);
            }
            if (value.toString().getBytes(StandardCharsets.UTF_8).length > limits.stringBytes()) {
                throw complexity(startLine, startColumn);
            }
        }
        throw syntax(startLine, startColumn);
    }

    private char unescape(char escaped) {
        return switch (escaped) {
            case 'n' -> '\n';
            case 'r' -> '\r';
            case 't' -> '\t';
            default -> escaped;
        };
    }

    private void validateUtf16() {
        int sourceLine = 1;
        int sourceColumn = 1;
        for (int cursor = 0; cursor < source.length(); cursor++) {
            char current = source.charAt(cursor);
            if (Character.isHighSurrogate(current)) {
                if (cursor + 1 >= source.length()
                        || !Character.isLowSurrogate(source.charAt(cursor + 1))) {
                    throw syntax(sourceLine, sourceColumn);
                }
                cursor++;
                sourceColumn += 2;
            } else if (Character.isLowSurrogate(current)) {
                throw syntax(sourceLine, sourceColumn);
            } else if (current == '\n') {
                sourceLine++;
                sourceColumn = 1;
            } else {
                sourceColumn++;
            }
        }
    }

    private boolean atEnd() {
        return index >= source.length();
    }

    private char peek() {
        return source.charAt(index);
    }

    private char advance() {
        char current = source.charAt(index++);
        if (current == '\n') {
            line++;
            column = 1;
        } else {
            column++;
        }
        return current;
    }

    private boolean match(char expected) {
        if (atEnd() || source.charAt(index) != expected) {
            return false;
        }
        advance();
        return true;
    }

    private void add(SafeV1TokenType type, String lexeme) {
        add(type, lexeme, column - lexeme.length());
    }

    private void add(SafeV1TokenType type, String lexeme, int startColumn) {
        add(type, lexeme, startColumn, line);
    }

    private void add(SafeV1TokenType type, String lexeme, int startColumn, int startLine) {
        if (tokens.size() >= limits.tokenCount()) {
            throw complexity(startLine, startColumn);
        }
        tokens.add(new SafeV1Token(type, lexeme, startLine, startColumn));
    }

    private static boolean isAsciiIdentifierStart(char value) {
        return value == '_' || value >= 'A' && value <= 'Z' || value >= 'a' && value <= 'z';
    }

    private static boolean isAsciiIdentifierPart(char value) {
        return isAsciiIdentifierStart(value) || Character.isDigit(value);
    }

    private static boolean isAsciiDigit(char value) {
        return value >= '0' && value <= '9';
    }

    private static ExpressionException syntax(int line, int column) {
        return failure(ExpressionErrorCode.EXPRESSION_SYNTAX_INVALID, "SAFE_V1 syntax is invalid", line, column);
    }

    private static ExpressionException complexity(int line, int column) {
        return failure(ExpressionErrorCode.EXPRESSION_COMPLEXITY_EXCEEDED,
                "SAFE_V1 complexity limit is exceeded", line, column);
    }

    static ExpressionException failure(ExpressionErrorCode code, String message, int line, int column) {
        return ExpressionException.safe(code, message,
                List.of(new ExpressionDiagnostic("SAFE_V1", "/source", line, column, code)));
    }
}

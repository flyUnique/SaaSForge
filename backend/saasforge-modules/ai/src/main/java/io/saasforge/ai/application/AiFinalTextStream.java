package io.saasforge.ai.application;

import tools.jackson.databind.JsonNode;
import io.saasforge.ai.port.AiToolChoiceMode;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;

/** Incremental envelope lexer. Only a pinned top-level string assistant is publishable. */
final class AiFinalTextStream {
    private enum State { START, KEY, COLON, VALUE, AFTER, END }
    private final boolean enabled;
    private final Consumer<String> output;
    private final Set<String> keys = new HashSet<>();
    private final StringBuilder value = new StringBuilder();
    private final StringBuilder assistant = new StringBuilder();
    private State state = State.START;
    private String key;
    private String outcome;
    private boolean string;
    private boolean keyString;
    private boolean escape;
    private int unicodeDigits;
    private int unicodeValue;
    private char highSurrogate;
    private int depth;
    private boolean skipString;
    private boolean skipEscape;
    private int total;
    private int emitted;
    AiFinalTextStream(JsonNode schema, AiToolChoiceMode choice, Consumer<String> output) {
        enabled = "string".equals(schema.path("type").asText()) && choice != AiToolChoiceMode.REQUIRED;
        this.output = output;
    }
    void accept(String fragment) {
        if (!enabled) { return; }
        if ((total += fragment.length()) > 64 * 1024) { throw invalid(); }
        for (int i = 0; i < fragment.length(); i++) {
            char c = fragment.charAt(i);
            if (depth > 0) { skip(c); continue; }
            if (string) { string(c); continue; }
            if (Character.isWhitespace(c) && c <= ' ') { continue; }
            switch (state) {
                case START -> { require(c == '{'); state = State.KEY; }
                case KEY -> { require(c == '"'); beginString(true); }
                case COLON -> { require(c == ':'); state = State.VALUE; }
                case VALUE -> {
                    if (c == '"') { beginString(false); }
                    else if ("tool".equals(key) && c == '{') { depth = 1; }
                    else { throw invalid(); }
                }
                case AFTER -> { if (c == ',') { state = State.KEY; } else if (c == '}') { state = State.END; } else { throw invalid(); } }
                case END -> throw invalid();
            }
        }
        publish();
    }
    private void beginString(boolean isKey) { string = true; keyString = isKey; value.setLength(0); }
    private void string(char c) {
        if (unicodeDigits > 0) {
            int digit = Character.digit(c, 16); require(digit >= 0);
            unicodeValue = unicodeValue * 16 + digit;
            if (--unicodeDigits == 0) { character((char)unicodeValue); }
        } else if (escape) {
            escape = false;
            switch (c) {
                case 'u' -> { unicodeDigits = 4; unicodeValue = 0; }
                case '"', '\\', '/' -> character(c);
                case 'n' -> character('\n');
                case 'r' -> character('\r');
                case 't' -> character('\t');
                case 'b' -> character('\b');
                case 'f' -> character('\f');
                default -> throw invalid();
            }
        } else if (c == '\\') { escape = true; }
        else if (c == '"') {
            require(highSurrogate == 0); string = false;
            if (keyString) {
                key = value.toString();
                require(Set.of("outcome", "assistant", "tool").contains(key) && keys.add(key));
                require(!("FINAL".equals(outcome) && "tool".equals(key))
                        && !("TOOL_INTENT".equals(outcome) && "assistant".equals(key)));
                state = State.COLON;
            } else {
                if ("outcome".equals(key)) {
                    outcome = value.toString();
                    require("FINAL".equals(outcome) || "TOOL_INTENT".equals(outcome));
                    require(!("FINAL".equals(outcome) && keys.contains("tool"))
                            && !("TOOL_INTENT".equals(outcome) && keys.contains("assistant")));
                } else { require("assistant".equals(key)); }
                state = State.AFTER;
            }
        } else { require(c >= 32); character(c); }
    }
    private void character(char c) {
        if (highSurrogate != 0) {
            require(Character.isLowSurrogate(c)); append(highSurrogate); append(c); highSurrogate = 0;
        } else if (Character.isHighSurrogate(c)) { highSurrogate = c; }
        else { require(!Character.isLowSurrogate(c)); append(c); }
    }
    private void append(char c) {
        value.append(c);
        if (!keyString && "assistant".equals(key)) { assistant.append(c); }
    }
    private void skip(char c) {
        if (skipString) {
            if (skipEscape) { skipEscape = false; }
            else if (c == '\\') { skipEscape = true; }
            else if (c == '"') { skipString = false; }
        } else if (c == '"') { skipString = true; }
        else if (c == '{' || c == '[') { require(++depth <= 64); }
        else if (c == '}' || c == ']') { if (--depth == 0) { state = State.AFTER; } }
    }
    private void publish() {
        if ("FINAL".equals(outcome) && assistant.length() > emitted) {
            output.accept(assistant.substring(emitted)); emitted = assistant.length();
        }
    }
    private static void require(boolean valid) { if (!valid) { throw invalid(); } }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("AI_PLANNER_STREAM_INVALID"); }
}

package io.saasforge.ai.adapter.provider.openaicompatible;

import tools.jackson.core.JsonParser;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.adapter.provider.AiStreamFailure;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.ai.port.AiUsageEvidence;

import java.io.IOException;
import java.io.Reader;

/** Single choice Chat Completions protocol. All limits apply before appending untrusted input. */
final class OpenAiStreamReader {
    private static final int MAX_FRAME_CHARS = 256 * 1024;
    private static final int MAX_WIRE_CHARS = 2 * 1024 * 1024;
    private static final int MAX_CONTENT_BYTES = 64 * 1024;
    private final ObjectMapper json;
    private final io.saasforge.ai.port.AiModelStreamListener listener;
    private final java.util.function.Consumer<String> echoGuard;
    private final StringBuilder content = new StringBuilder();
    private AiUsageEvidence usage = AiUsageEvidence.unknown();
    private String identity;
    private String failure;
    private boolean finished;
    private boolean done;
    private int contentBytes;
    private boolean pendingHighSurrogate;
    OpenAiStreamReader(ObjectMapper json, io.saasforge.ai.port.AiModelStreamListener listener,
            java.util.function.Consumer<String> echoGuard) {
        this.json = json.rebuild().enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
        this.listener = listener;
        this.echoGuard = echoGuard;
    }
    AiUsageEvidence usage() { return usage; }
    boolean hasTerminalReceipt() { return done && finished && usage.known() && !pendingHighSurrogate; }
    AiModelResponse read(Reader reader) throws IOException {
        StringBuilder line = new StringBuilder();
        StringBuilder frame = new StringBuilder();
        int total = 0;
        boolean cr = false;
        for (int c; !done && (c = reader.read()) != -1;) {
            if (++total > MAX_WIRE_CHARS) { throw invalid("AI_STREAM_TOO_LARGE"); }
            if (c == '\n' && cr) { cr = false; continue; }
            cr = c == '\r';
            if (c == '\n' || c == '\r') {
                if (line.isEmpty()) { if (!frame.isEmpty()) { accept(frame.toString()); frame.setLength(0); } }
                else if (line.toString().startsWith("data:")) {
                    String value = line.substring(5); if (value.startsWith(" ")) { value = value.substring(1); }
                    if (frame.length() + value.length() + 1 > MAX_FRAME_CHARS) { throw invalid("AI_STREAM_FRAME_TOO_LARGE"); }
                    if (!frame.isEmpty()) { frame.append('\n'); } frame.append(value);
                }
                line.setLength(0);
            } else {
                if (line.length() >= MAX_FRAME_CHARS) { throw invalid("AI_STREAM_FRAME_TOO_LARGE"); }
                line.append((char)c);
            }
        }
        if (pendingHighSurrogate) { throw invalid("AI_PROVIDER_PROTOCOL_ERROR"); }
        if (!done || !finished || !usage.known()) { throw invalid("AI_STREAM_INCOMPLETE"); }
        if (failure != null) { throw invalid(failure); }
        try (JsonParser parser = json.createParser(content.toString())) {
            JsonNode output = json.readTree(parser);
            if (output == null || parser.nextToken() != null) { throw invalid("AI_PROVIDER_PROTOCOL_ERROR"); }
            return new AiModelResponse(identity, output, usage.promptTokens(), usage.completionTokens());
        } catch (tools.jackson.core.JacksonException ex) { throw invalid("AI_PROVIDER_PROTOCOL_ERROR"); }
    }
    private void accept(String frame) throws IOException {
        if ("[DONE]".equals(frame)) { done = true; return; }
        JsonNode node;
        try (JsonParser parser = json.createParser(frame)) {
            node = json.readTree(parser);
            if (node == null || !node.isObject() || parser.nextToken() != null) { throw invalid("AI_PROVIDER_PROTOCOL_ERROR"); }
        } catch (tools.jackson.core.JacksonException ex) { throw invalid("AI_PROVIDER_PROTOCOL_ERROR"); }
        echoGuard.accept(frame);
        String id = node.path("id").isTextual() ? node.path("id").asText() : null;
        if (id == null || id.isBlank() || id.length() > 256 || identity != null && !identity.equals(id)) { throw invalid("AI_STREAM_IDENTITY_INVALID"); }
        echoGuard.accept(id);
        identity = id;
        JsonNode choices = node.path("choices");
        if (!choices.isArray() || choices.size() > 1) { throw invalid("AI_STREAM_CHOICE_INVALID"); }
        JsonNode aggregate = node.get("usage");
        if (aggregate != null && !aggregate.isNull()) {
            if (usage.known() || !choices.isEmpty() || !finished
                    || !nonnegativeInt(aggregate.path("prompt_tokens")) || !nonnegativeInt(aggregate.path("completion_tokens"))) {
                throw invalid("AI_STREAM_USAGE_INVALID");
            }
            usage = new AiUsageEvidence(aggregate.path("prompt_tokens").intValue(), aggregate.path("completion_tokens").intValue());
            listener.usage(usage);
        }
        if (choices.isEmpty()) { return; }
        if (finished || usage.known()) { throw invalid("AI_STREAM_CHOICE_INVALID"); }
        JsonNode choice = choices.get(0);
        if (!choice.path("index").isIntegralNumber() || choice.path("index").asInt(-1) != 0) { throw invalid("AI_STREAM_CHOICE_INVALID"); }
        JsonNode update = choice.path("delta");
        if (!update.isObject()) { throw invalid("AI_PROVIDER_PROTOCOL_ERROR"); }
        // Native tools remain unsupported. Consume bounded frames to preserve a subsequent authoritative aggregate.
        if (update.hasNonNull("tool_calls") || update.hasNonNull("function_call") || update.hasNonNull("refusal")) {
            failure = "AI_PROVIDER_CAPABILITY_UNSUPPORTED";
        }
        JsonNode text = update.get("content");
        if (text != null && !text.isNull()) {
            if (!text.isTextual()) { throw invalid("AI_PROVIDER_PROTOCOL_ERROR"); }
            String value = text.asText();
            echoGuard.accept(value);
            countContentBytes(value);
            content.append(value);
            if (failure == null && !value.isEmpty()) { listener.content(value); }
        }
        JsonNode reason = choice.get("finish_reason");
        if (reason != null && !reason.isNull()) {
            finished = true;
            if (!reason.isTextual() || !"stop".equals(reason.asText())) { failure = "AI_STREAM_STOP_REJECTED"; }
        }
    }
    private void countContentBytes(String value) {
        // JSON escapes may split a surrogate pair across choices. Count the reconstructed UTF-8 once.
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (pendingHighSurrogate) {
                if (!Character.isLowSurrogate(character)) { throw invalid("AI_PROVIDER_PROTOCOL_ERROR"); }
                contentBytes += 4;
                pendingHighSurrogate = false;
            } else if (Character.isHighSurrogate(character)) {
                pendingHighSurrogate = true;
            } else if (Character.isLowSurrogate(character)) {
                throw invalid("AI_PROVIDER_PROTOCOL_ERROR");
            } else {
                contentBytes += character <= 0x7f ? 1 : character <= 0x7ff ? 2 : 3;
            }
            if (contentBytes > MAX_CONTENT_BYTES) { throw invalid("AI_STREAM_CONTENT_TOO_LARGE"); }
        }
    }
    private static boolean nonnegativeInt(JsonNode value) { return value.isIntegralNumber() && value.canConvertToInt() && value.intValue() >= 0; }
    private AiStreamFailure invalid(String code) { return new AiStreamFailure(code, usage); }
}

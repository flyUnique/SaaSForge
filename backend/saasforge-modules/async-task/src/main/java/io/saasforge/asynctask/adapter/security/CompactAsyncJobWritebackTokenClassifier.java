package io.saasforge.asynctask.adapter.security;

import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenClassification;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenClassifier;

import java.util.Base64;
import java.util.Objects;

public final class CompactAsyncJobWritebackTokenClassifier implements AsyncJobWritebackTokenClassifier {

    public static final int MAX_TOKEN_CHARACTERS = 4_096;
    public static final int MAX_HEADER_SEGMENT_CHARACTERS = 512;
    public static final String TOKEN_TYPE = "async-job-writeback";

    private final ObjectMapper objectMapper;

    public CompactAsyncJobWritebackTokenClassifier(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null").rebuild()
                .enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    }

    @Override
    public AsyncJobWritebackTokenClassification classify(String token) {
        if (token == null || token.isBlank()) {
            return AsyncJobWritebackTokenClassification.INVALID;
        }
        if (!token.contains(".")) {
            return AsyncJobWritebackTokenClassification.ORDINARY;
        }
        if (token.length() > MAX_TOKEN_CHARACTERS) {
            return AsyncJobWritebackTokenClassification.INVALID;
        }
        String[] segments = token.split("\\.", -1);
        if (segments.length != 3
                || segments[0].isEmpty()
                || segments[1].isEmpty()
                || segments[2].isEmpty()
                || segments[0].length() > MAX_HEADER_SEGMENT_CHARACTERS) {
            return AsyncJobWritebackTokenClassification.INVALID;
        }
        try {
            Base64.Decoder decoder = Base64.getUrlDecoder();
            JsonNode header = objectMapper.readTree(decoder.decode(segments[0]));
            decoder.decode(segments[1]);
            decoder.decode(segments[2]);
            if (header == null || !header.isObject()) {
                return AsyncJobWritebackTokenClassification.INVALID;
            }
            JsonNode type = header.get("typ");
            return type != null && TOKEN_TYPE.equals(type.textValue())
                    ? AsyncJobWritebackTokenClassification.DEDICATED
                    : AsyncJobWritebackTokenClassification.ORDINARY;
        } catch (Exception exception) {
            return AsyncJobWritebackTokenClassification.INVALID;
        }
    }
}

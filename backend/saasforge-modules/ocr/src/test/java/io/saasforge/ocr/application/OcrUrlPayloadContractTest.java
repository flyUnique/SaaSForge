package io.saasforge.ocr.application;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OcrUrlPayloadContractTest {
    @Test
    void acceptsUrlIdentityWithoutRequiringAFileBindingOrExposingTheUrl() {
        var source = Map.<String, Object>of("recognitionId", "8001", "recognitionType", "GENERAL_TEXT",
                "sourceType", "URL", "sourceDigest", "a".repeat(64), "providerCode", "volcengine");
        var parsed = OcrRecognitionJobPayload.from(source);
        assertThat(parsed.fileCode()).isNull();
        assertThat(parsed.sourceBinding()).isNull();
        assertThat(parsed.toMap()).isEqualTo(source);
    }

    @Test
    void rejectsUnknownSourceTypeInsteadOfTreatingItAsAnAuthorizedFile() {
        var source = new LinkedHashMap<String, Object>(Map.of("recognitionId", "8001", "fileCode", "FILE-1",
                "recognitionType", "GENERAL_TEXT", "sourceBindingId", "9001", "sourceBizType", "SOURCE",
                "sourceBizId", "business-one", "sourceBizRole", "INPUT"));
        source.put("sourceType", "OTHER");
        assertThatThrownBy(() -> OcrRecognitionJobPayload.from(source)).isInstanceOf(IllegalArgumentException.class);
    }
}

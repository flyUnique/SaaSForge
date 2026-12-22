package io.saasforge.asynctask.adapter.security;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenClassification;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

class CompactAsyncJobWritebackTokenClassifierTest {

    private final CompactAsyncJobWritebackTokenClassifier classifier =
            new CompactAsyncJobWritebackTokenClassifier(new tools.jackson.databind.json.JsonMapper());

    @Test
    void classifiesDedicatedOrdinaryOpaqueAndInvalidTokens() {
        assertThat(classifier.classify(compact("{\"typ\":\"async-job-writeback\"}")))
                .isEqualTo(AsyncJobWritebackTokenClassification.DEDICATED);
        assertThat(classifier.classify(compact("{\"typ\":\"JWT\"}")))
                .isEqualTo(AsyncJobWritebackTokenClassification.ORDINARY);
        assertThat(classifier.classify("custom-opaque-token"))
                .isEqualTo(AsyncJobWritebackTokenClassification.ORDINARY);
        assertThat(classifier.classify("a.b"))
                .isEqualTo(AsyncJobWritebackTokenClassification.INVALID);
        assertThat(classifier.classify("a..b"))
                .isEqualTo(AsyncJobWritebackTokenClassification.INVALID);
        assertThat(classifier.classify("a.b.c.d"))
                .isEqualTo(AsyncJobWritebackTokenClassification.INVALID);
        assertThat(classifier.classify("%%%25.payload.signature"))
                .isEqualTo(AsyncJobWritebackTokenClassification.INVALID);
        assertThat(classifier.classify(encoded("{\"typ\":\"JWT\"}") + ".%%%.signature"))
                .isEqualTo(AsyncJobWritebackTokenClassification.INVALID);
        assertThat(classifier.classify(encoded("{\"typ\":\"JWT\"}") + ".payload.%%%"))
                .isEqualTo(AsyncJobWritebackTokenClassification.INVALID);
    }

    @Test
    void classifiesCompactTokensWithoutAnOptionalTypeAsOrdinary() {
        assertThat(classifier.classify(compact("{\"alg\":\"HS256\"}")))
                .isEqualTo(AsyncJobWritebackTokenClassification.ORDINARY);
        assertThat(classifier.classify(compact("{}")))
                .isEqualTo(AsyncJobWritebackTokenClassification.ORDINARY);
        assertThat(classifier.classify(compact("{\"typ\":null}")))
                .isEqualTo(AsyncJobWritebackTokenClassification.ORDINARY);
    }

    @Test
    void rejectsPresentTypesThatAreNotStrings() {
        for (String type : new String[] {"42", "[]", "{}", "true"}) {
            assertThat(classifier.classify(compact("{\"typ\":" + type + "}")))
                    .isEqualTo(AsyncJobWritebackTokenClassification.INVALID);
        }
    }

    @Test
    void rejectsAmbiguousOrUnboundedCompactHeaders() {
        assertThat(classifier.classify(compact(
                "{\"typ\":\"async-job-writeback\",\"\\u0074yp\":\"JWT\"}"
        ))).isEqualTo(AsyncJobWritebackTokenClassification.INVALID);
        assertThat(classifier.classify(encoded("{\"typ\":\"async-job-writeback\"} {}") + ".p.s"))
                .isEqualTo(AsyncJobWritebackTokenClassification.INVALID);
        assertThat(classifier.classify(encoded("[]") + ".p.s"))
                .isEqualTo(AsyncJobWritebackTokenClassification.INVALID);
        assertThat(classifier.classify("a".repeat(513) + ".p.s"))
                .isEqualTo(AsyncJobWritebackTokenClassification.INVALID);
        assertThat(classifier.classify(compact("{\"typ\":\"async-job-writeback\"}") + "a".repeat(4_096)))
                .isEqualTo(AsyncJobWritebackTokenClassification.INVALID);
    }

    private static String compact(String header) {
        return encoded(header) + "." + encoded("payload") + "." + encoded("signature");
    }

    private static String encoded(String value) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }
}

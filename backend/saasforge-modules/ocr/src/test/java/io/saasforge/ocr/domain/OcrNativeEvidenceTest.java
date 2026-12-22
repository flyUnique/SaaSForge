package io.saasforge.ocr.domain;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OcrNativeEvidenceTest {
    @Test
    void replaysOriginalJsonPointersFromAnImmutableSanitizedSnapshot() {
        var source = new JsonMapper().readTree("{\"result\":{\"words\":[{\"text\":\"synthetic\"}]},\"url\":\"https://host.test/?token=secret\",\"headers\":{\"Authorization\":\"secret\"}}");
        var evidence = OcrNativeEvidence.capture("huawei", "1", "general-text", source, "https://host.test/?token=secret");
        ((ObjectNode) source).put("result", "changed");
        assertThat(evidence.resolve("/result/words/0/text").asText()).isEqualTo("synthetic");
        assertThat(evidence.payload()).doesNotContain("secret", "Authorization", "host.test");
        assertThat(evidence.resolve("/missing").isMissingNode()).isTrue();
        var result = new OcrProviderResult("request", "GENERAL_TEXT", List.of(), List.of(), List.of(), List.of(), null, evidence);
        var json = new JsonMapper();
        assertThat(json.readValue(json.writeValueAsString(result), OcrProviderResult.class)).isEqualTo(result);
        assertThat(result.toString()).doesNotContain("synthetic");
    }

    @Test
    void preservesBusinessUrlsAndHeaderValuesWhileScrubbingExactSourceEchoes() {
        var source = new JsonMapper().readTree("{\"url\":\"https://business.test\",\"headers\":[\"column\"],\"echo\":[\"https://source.test/?token=secret\"]}");
        var evidence = OcrNativeEvidence.capture("local", "1", "BASE64_FORM", source, "https://source.test/?token=secret");
        assertThat(evidence.resolve("/url").asText()).isEqualTo("https://business.test");
        assertThat(evidence.resolve("/headers/0").asText()).isEqualTo("column");
        assertThat(evidence.payload()).doesNotContain("secret");
        assertThatThrownBy(() -> new OcrNativeEvidence(evidence.adapterCode(), evidence.adapterVersion(), evidence.operation(),
                evidence.payload(), "a".repeat(64))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void preservesNestedRecognizedFieldsNamedLikeTransportContainers() {
        var evidence = new OcrNativeEvidence("aliyun", "1", "RecognizeAllText",
                "{\"headers\":{\"Authorization\":\"secret\"},\"Data\":{\"KvDetails\":{\"headers\":{\"Value\":\"Synthetic heading\"},\"request\":{\"Value\":\"Synthetic request\"}}}}");
        assertThat(evidence.resolve("/headers").isMissingNode()).isTrue();
        assertThat(evidence.resolve("/Data/KvDetails/headers/Value").asText()).isEqualTo("Synthetic heading");
        assertThat(evidence.resolve("/Data/KvDetails/request/Value").asText()).isEqualTo("Synthetic request");
    }

    @Test
    void scrubsOnlyRootCredentialKeysWhilePreservingRecognizedBusinessKeysAndNestedSourceScrubbing() {
        var source = new JsonMapper().readTree("""
                {"authorization":"root-secret","access_token":"root-secret","headers":{"Authorization":"root-secret"},
                 "Data":{"SubImages":[{"KvInfo":{"KvDetails":{
                   "access_token":{"Value":"Synthetic value"},"authorization":{"Value":"Synthetic authorization"}}},
                   "Echo":{"url":"https://source.test/?token=source-secret"}}]}}
                """);
        var evidence = OcrNativeEvidence.capture("aliyun", "1", "RecognizeAllText", source, "https://source.test/?token=source-secret");
        assertThat(evidence.resolve("/Data/SubImages/0/KvInfo/KvDetails/access_token/Value").asText()).isEqualTo("Synthetic value");
        assertThat(evidence.resolve("/Data/SubImages/0/KvInfo/KvDetails/authorization/Value").asText()).isEqualTo("Synthetic authorization");
        assertThat(evidence.resolve("/authorization").isMissingNode()).isTrue();
        assertThat(evidence.resolve("/access_token").isMissingNode()).isTrue();
        assertThat(evidence.resolve("/headers").isMissingNode()).isTrue();
        assertThat(evidence.payload()).doesNotContain("root-secret", "source-secret");
    }

    @Test
    void canonicalizesObjectOrderAndRejectsDuplicateOrTrailingNativeJson() {
        var first = new OcrNativeEvidence("local", "1", "BASE64_FORM", "{\"b\":2,\"a\":1}");
        var second = new OcrNativeEvidence("local", "1", "BASE64_FORM", "{\"a\":1,\"b\":2}");
        assertThat(first.digest()).isEqualTo(second.digest());
        assertThat(first.payload()).isEqualTo(second.payload());
        for (String invalid : List.of("{\"a\":1,\"a\":2}", "{} {}")) {
            assertThatThrownBy(() -> new OcrNativeEvidence("local", "1", "BASE64_FORM", invalid))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void rejectsMalformedOrOverBudgetEvidenceWithoutLoggingNativeContent() {
        assertThatThrownBy(() -> new OcrNativeEvidence("local", "1", "BASE64_FORM", "not-json"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining("not-json");
        assertThatThrownBy(() -> new OcrNativeEvidence("local", "1", "BASE64_FORM", "[".repeat(70) + "0" + "]".repeat(70)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OcrNativeEvidence("local", "1", "BASE64_FORM", "\"" + "x".repeat(16 * 1024 * 1024) + "\""))
                .isInstanceOf(IllegalArgumentException.class);
    }
}

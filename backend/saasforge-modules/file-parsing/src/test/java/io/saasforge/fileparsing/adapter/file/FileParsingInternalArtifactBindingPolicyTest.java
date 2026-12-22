package io.saasforge.fileparsing.adapter.file;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class FileParsingInternalArtifactBindingPolicyTest {

    @Test
    void ownsFileParsingDerivedArtifactRoles() {
        FileParsingInternalArtifactBindingPolicy policy = new FileParsingInternalArtifactBindingPolicy();

        assertThat(policy.bizType()).isEqualTo("FILE_PARSE_REQUEST");
        assertThat(policy.creatableRoles()).containsExactlyInAnyOrder(
                "ARCHIVE_MEMBER", "PREPROCESS_PAGE", "NATIVE_TEXT", "OCR_RAW", "AI_RAW", "EXTRACTED_JSON", "EVIDENCE"
        );
        assertThat(policy.deletableRoles()).containsExactlyInAnyOrder(
                "ARCHIVE_MEMBER", "PREPROCESS_PAGE", "NATIVE_TEXT", "OCR_RAW", "AI_RAW", "EXTRACTED_JSON", "EVIDENCE"
        );
        assertThat(policy.creatableRoles()).doesNotContain("INPUT", "STDOUT");
    }
}

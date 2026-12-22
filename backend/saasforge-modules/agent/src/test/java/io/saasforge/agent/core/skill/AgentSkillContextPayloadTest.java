package io.saasforge.agent.core.skill;

import io.saasforge.agent.core.skill.AgentSkillContextPayload.Attachment;
import io.saasforge.agent.core.skill.AgentSkillContextPayload.Kind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentSkillContextPayloadTest {
    private static final String ID = "8e0a2e0c4aa4fd5eced1a2ed32556873717f87887c210e0720f01d39751b09be";
    private static final String MIME = "application/octet-stream";

    @Test
    void restoresVerifiedAttachmentWithoutExposingItsEncodedBytesInDiagnostics() {
        var attachment = new Attachment(ID, MIME, "YQ==", Kind.BINARY, 1);

        assertThat(attachment.id()).isEqualTo(ID);
        assertThat(attachment.toString()).contains(MIME).doesNotContain("YQ==");
    }

    @Test
    void rejectsDigestThatDoesNotBindMimeAndDecodedBytes() {
        invalid(() -> new Attachment("0".repeat(64), MIME, "YQ==", Kind.BINARY, 1));
        invalid(() -> new Attachment(ID, "application/pdf", "YQ==", Kind.BINARY, 1));
        invalid(() -> new Attachment(ID, MIME, "Yg==", Kind.BINARY, 1));
    }

    @Test
    void rejectsRestoredSizeOrClassificationThatDiffersFromActualContent() {
        invalid(() -> new Attachment(ID, MIME, "YQ==", Kind.BINARY, 0));
        invalid(() -> new Attachment(ID, MIME, "YQ==", Kind.IMAGE, 1));
    }

    @Test
    void rejectsNoncanonicalOrMalformedRestoredFields() {
        invalid(() -> new Attachment(ID, "Application/Octet-Stream", "YQ==", Kind.BINARY, 1));
        invalid(() -> new Attachment(ID, MIME, "YQ", Kind.BINARY, 1));
        invalid(() -> new Attachment(ID, MIME, "YR==", Kind.BINARY, 1));
        invalid(() -> new Attachment(ID, MIME, "YQ==", null, 1));
        invalid(() -> new Attachment(ID, "image/png", "YQ==", Kind.IMAGE, 1));
    }

    @Test
    void factoryNormalizesMimeTokensAndKeepsOpaqueParameterValuesIntact() {
        var attachment = Attachment.create("Application/Octet-Stream; Z=token; Boundary=\"Case;Sensitive\"; CHARSET=UTF-8", "YQ==");

        assertThat(attachment.mediaType()).isEqualTo("application/octet-stream;boundary=\"Case;Sensitive\";charset=utf-8;z=token");
        assertThat(attachment.kind()).isEqualTo(Kind.BINARY);
        assertThat(Attachment.create("APPLICATION/OCTET-STREAM", "YQ==").id()).isEqualTo(ID);
    }

    @ParameterizedTest
    @ValueSource(strings = {"image/png; missing", "image/png;a=", "image/png;a=\"unterminated", "image/png;a=x;A=y",
            "image/png;;a=x", "image/png;a=\"x\"hidden", "image/png;a=x\u007f", "image/png;a=中文"})
    void rejectsMalformedMimeParameters(String mime) {
        invalid(() -> Attachment.create(mime, "YQ=="));
    }

    @Test
    void restoredAttachmentsStillEnforceDecodeLimits() {
        String oversized = Base64.getEncoder().encodeToString(new byte[262_145]);
        assertThatThrownBy(() -> new Attachment(ID, MIME, oversized, Kind.BINARY, 262_145))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("AGENT_SKILL_CONTEXT_TOO_LARGE").hasNoCause();
    }

    @ParameterizedTest
    @ValueSource(strings = {"SUQz", "SUQz/wAAAAAAAQAA", "SUQzBAAAAIAAAQAA", "//+QZA==", "//sAZA==", "//v8ZA=="})
    void rejectsMalformedMp3HeaderMetadata(String data) {
        invalid(() -> Attachment.create("audio/mpeg", data));
    }

    private static void invalid(Runnable restore) {
        assertThatThrownBy(restore::run).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("AGENT_SKILL_CONTEXT_INVALID").hasNoCause();
    }
}

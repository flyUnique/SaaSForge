package io.saasforge.app.im.provider.card;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class DingTalkCardTextTest {
    @Test
    void displaysTheAnswerFieldOfACompleteSingleFieldEnvelope() {
        assertThat(DingTalkCardText.render("{\"text\":\"**answer**\"}")).isEqualTo("**answer**");
        assertThat(DingTalkCardText.render("{\"answer\":\"answer\",\"confidence\":9}"))
                .contains("answer", "confidence");
    }

    @Test
    void hidesReasoningBlocksAndPrivateReturnTargets() {
        String text = "first [result](/api/v1/files/71) &lt;thinking&gt;private thought&lt;/thinking&gt;"
                + " and `/mnt/workspace/report.docx` https://fixture.example/download?q-signature=fixture";
        assertThat(DingTalkCardText.render(text)).contains("first", "result", "and")
                .doesNotContain("private thought", "/api/v1/", "/mnt/workspace/", "fixture.example", "q-signature");
    }

    @Test
    void limitsSupplierBodyBytesWithoutSplittingAUnicodeCodePoint() {
        String rendered = DingTalkCardText.render("你好😀".repeat(600));
        assertThat(rendered.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(4096);
        assertThat(StandardCharsets.UTF_8.newEncoder().canEncode(rendered)).isTrue();
        assertThat(rendered).endsWith("（内容已截断）");
    }
}

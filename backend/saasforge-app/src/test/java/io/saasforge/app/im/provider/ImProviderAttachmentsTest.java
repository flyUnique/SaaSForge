package io.saasforge.app.im.provider;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ImProviderAttachmentsTest {
    @Test
    void providerFilenamesAreBasenamesAndImageContentIsVerified() {
        assertThat(ImProviderAttachments.filename("../private\\résumé.pdf", "file"))
                .isEqualTo("résumé.pdf");
        byte[] notAnImage = "<svg>data</svg>".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> ImProviderAttachments.contentType(notAnImage, "image/png", "image/png", true,
                Set.of("image/png", "text/plain"))).isInstanceOf(ImProviderAdapter.InvalidAttachment.class);
    }

    @Test
    void declaredLimitsApplyBeforeAnyDownload() {
        var id = new JsonMapper().createObjectNode().put("id", "external");
        var file = new ImProviderAdapter.Attachment(id, "file", "application/pdf", 8L * 1024 * 1024, false);
        assertThatThrownBy(() -> ImProviderAttachments.validate(List.of(file, file, file)))
                .isInstanceOf(ImProviderAdapter.InvalidAttachment.class);
    }
}

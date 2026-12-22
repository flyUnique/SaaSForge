package io.saasforge.metadatarelease.core;

import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.PortableAttachment;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PortableAttachmentProtocolTest {
    private final PortableArtifactJson json = new PortableArtifactJson();
    private final ArtifactKey key = new ArtifactKey("DOCUMENT_TEMPLATE", "APP", "saasforge", null, "document");
    private final PortableAttachment attachment = new PortableAttachment("source", "DOCUMENT_SOURCE", "template.docx",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document", 5, "a".repeat(64));

    @Test
    void completeAttachmentDescriptorsArePartOfArtifactDigestAndNeverCarrySourceDownloadInformation() {
        String digest = digest(attachment);
        assertThat(digest(new PortableAttachment("source", "DOCUMENT_SOURCE", "template.docx", attachment.contentType(), 6, "a".repeat(64))))
                .isNotEqualTo(digest);
        assertThat(digest(new PortableAttachment("source", "DOCUMENT_SOURCE", "template.docx", attachment.contentType(), 5, "b".repeat(64))))
                .isNotEqualTo(digest);
        assertThat(digest(new PortableAttachment("source", "DOCUMENT_SOURCE", "renamed.docx", attachment.contentType(), 5, "a".repeat(64))))
                .isNotEqualTo(digest);
        assertThat(json.canonicalJson(attachment)).contains("\"sizeBytes\":\"5\"").doesNotContain("storageKey", "fileId", "downloadUrl", "token");
    }

    @Test
    void rejectsUnsafeNamesMalformedMimeChecksumsAndDuplicateLogicalKeys() {
        assertThatThrownBy(() -> new PortableAttachment("source", "DOCUMENT_SOURCE", "../source.docx", attachment.contentType(), 5, "a".repeat(64)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PortableAttachment("source", "DOCUMENT_SOURCE", "template.docx", "text/plain; token=secret", 5, "a".repeat(64)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PortableAttachment("source", "DOCUMENT_SOURCE", "template.docx", attachment.contentType(), -1, "a".repeat(64)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PortableAttachment("source", "DOCUMENT_SOURCE", "template.docx", attachment.contentType(), 5, "invalid"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new io.saasforge.metadatarelease.core.model.PortableArtifact(
                new io.saasforge.metadatarelease.core.model.ArtifactRef(key, "source", "1", "a".repeat(64)), 1, "{}",
                List.of(), List.of(), List.of(), List.of(attachment, attachment))).hasMessage("RELEASE_ATTACHMENT_LOGICAL_KEY_DUPLICATE");
    }

    private String digest(PortableAttachment attachment) {
        return json.artifactDigest(key, "source", "1", 1, "{}", List.of(), List.of(), List.of(), List.of(attachment));
    }
}

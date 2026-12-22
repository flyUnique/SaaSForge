package io.saasforge.metadatarelease.core;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PortableAttachment;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReleaseAttachmentServiceTest {
    @Test
    void verifiesExactBytesAndRejectsTamperingTruncationAndTrailingBytes() {
        byte[] bytes = new byte[]{1, 2, 3};
        var expected = attachment("source", bytes.length, Sha256Digests.bytes(bytes));
        assertThat(ReleaseAttachmentStreams.readExact(new ByteArrayInputStream(bytes), expected, 16)).containsExactly(bytes);
        assertThatThrownBy(() -> ReleaseAttachmentStreams.readExact(new ByteArrayInputStream(new byte[]{1, 2}), expected, 16))
                .hasMessage("RELEASE_ATTACHMENT_SIZE_MISMATCH");
        assertThatThrownBy(() -> ReleaseAttachmentStreams.readExact(new ByteArrayInputStream(new byte[]{1, 2, 4}), expected, 16))
                .hasMessage("RELEASE_ATTACHMENT_CHECKSUM_MISMATCH");
        assertThatThrownBy(() -> ReleaseAttachmentStreams.readExact(new ByteArrayInputStream(new byte[]{1, 2, 3, 4}), expected, 16))
                .hasMessage("RELEASE_ATTACHMENT_SIZE_MISMATCH");
    }

    @Test
    void hostileInfiniteStreamsAreStoppedAfterDeclaredSizePlusOne() {
        var reads = new AtomicInteger();
        InputStream infinite = new InputStream() { @Override public int read() { reads.incrementAndGet(); return 1; } };
        assertThatThrownBy(() -> ReleaseAttachmentStreams.readExact(infinite, attachment("source", 3, "a".repeat(64)), 4))
                .hasMessage("RELEASE_ATTACHMENT_SIZE_MISMATCH");
        assertThat(reads).hasValue(4);
    }

    @Test
    void acceptsExactPackageLimitsAndRejectsCountTotalAndDocumentLimits() {
        var limits = ReleaseAttachmentLimits.defaults();
        var exact = IntStream.range(0,64).mapToObj(i -> attachment("file-" + i, 2L * 1024 * 1024, "a".repeat(64))).toList();
        limits.validateArtifacts(List.of(artifact("MESSAGE_TEMPLATE", "{}", exact)));
        assertThatThrownBy(() -> limits.validateArtifacts(List.of(artifact("MESSAGE_TEMPLATE", "{}", IntStream.range(0,65)
                .mapToObj(i -> attachment("file-" + i, 1, "a".repeat(64))).toList())))).hasMessage("RELEASE_ATTACHMENT_COUNT_EXCEEDED");
        var overTotal = new java.util.ArrayList<>(exact);
        overTotal.set(0, attachment("file-0", 2L * 1024 * 1024 + 1, "a".repeat(64)));
        assertThatThrownBy(() -> limits.validateArtifacts(List.of(artifact("MESSAGE_TEMPLATE", "{}", overTotal))))
                .hasMessage("RELEASE_ATTACHMENT_TOTAL_EXCEEDED");
        limits.validateArtifacts(List.of(artifact("DOCUMENT_TEMPLATE", "{}", List.of(attachment("source", 16L * 1024 * 1024, "a".repeat(64))))));
        assertThatThrownBy(() -> limits.validateArtifacts(List.of(artifact("DOCUMENT_TEMPLATE", "{}", List.of(
                attachment("source", 16L * 1024 * 1024 + 1, "a".repeat(64))))))).hasMessage("RELEASE_ATTACHMENT_FILE_LIMIT_EXCEEDED");
    }

    @Test
    void documentMetadataLimitIsIndependentFromFileAndManifestLimits() {
        var limits = ReleaseAttachmentLimits.defaults();
        limits.validateArtifacts(List.of(artifact("DOCUMENT_TEMPLATE", "{\"text\":\"" + "x".repeat(256*1024-11) + "\"}", List.of())));
        assertThatThrownBy(() -> limits.validateArtifacts(List.of(artifact("DOCUMENT_TEMPLATE", "{\"text\":\"" + "x".repeat(256*1024-10) + "\"}", List.of()))))
                .hasMessage("RELEASE_DOCUMENT_METADATA_LIMIT_EXCEEDED");
    }

    @Test
    void deploymentsCanOnlyTightenAllBuiltInLimits() {
        assertThatThrownBy(() -> new ReleaseAttachmentLimits(65, 128L*1024*1024, 128*1024*1024, 16*1024*1024, 256*1024))
                .hasMessage("RELEASE_ATTACHMENT_LIMITS_INVALID");
        assertThatThrownBy(() -> new ReleaseAttachmentLimits(64, 128L*1024*1024+1, 128*1024*1024, 16*1024*1024, 256*1024))
                .hasMessage("RELEASE_ATTACHMENT_LIMITS_INVALID");
        var limits = new ReleaseAttachmentLimits(1, 4, 4, 4, 32);
        assertThatThrownBy(() -> limits.validateArtifacts(List.of(artifact("MESSAGE_TEMPLATE", "{}", List.of(attachment("source", 5, "a".repeat(64)))))))
                .hasMessage("RELEASE_ATTACHMENT_FILE_LIMIT_EXCEEDED");
    }

    private static PortableAttachment attachment(String key, long size, String checksum) {
        return new PortableAttachment(key, "SOURCE", "source.bin", "application/octet-stream", size, checksum);
    }
    private static PortableArtifact artifact(String type, String payload, List<PortableAttachment> attachments) {
        var key = new ArtifactKey(type, "APP", "saasforge", null, "resource");
        var json = new PortableArtifactJson();
        String digest = json.artifactDigest(key, "source", "1", 1, payload, List.of(), List.of(), List.of(), attachments);
        return new PortableArtifact(new ArtifactRef(key, "source", "1", digest), 1, payload, List.of(), List.of(), List.of(), attachments);
    }
}

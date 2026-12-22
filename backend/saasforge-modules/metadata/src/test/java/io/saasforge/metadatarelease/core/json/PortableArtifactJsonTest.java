package io.saasforge.metadatarelease.core.json;

import org.junit.jupiter.api.Test;
import io.saasforge.metadatarelease.core.ArtifactBindingKeys;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.CapabilityRequirement;
import io.saasforge.metadatarelease.core.model.PortableAttachment;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PortableArtifactJsonTest {

    @Test
    void preservesPublishedCanonicalBytesAndDigestGoldenVector() {
        var json = new PortableArtifactJson();
        String input = "{\"text\":\"中文\",\"a\":[-0.0,1.2500,1e20]}";
        assertThat(json.canonicalize(input)).isEqualTo("{\"a\":[0,1.25,100000000000000000000],\"text\":\"中文\"}");
        assertThat(json.digest(input)).isEqualTo("9bbbe4c406e412007095041e1e7a7d90519f647b0d38c674a5dd8330707f2d38");
        assertThat(json.canonicalJson(new io.saasforge.metadata.installation.NativeMetadataRevision.Counter(9007199254740993L)))
                .isEqualTo("{\"kind\":\"COUNTER\",\"value\":\"9007199254740993\"}");
    }

    @Test
    void hashesQualifiedModelAndTenantRequirementsInTheSameOrderAsTheFrozenArtifact() {
        var json = new PortableArtifactJson();
        var key = new ArtifactKey("AGENT_RELEASE", "TENANT", "source-app", "operations", "support-agent");
        var model = new EnvironmentRequirement("agent.release.model", "MODEL_PROFILE", "{}", json.digest("{}"));
        var tenant = io.saasforge.metadatarelease.core.InstallationOwnerResolver.tenantRequirement(key);
        var requirements = ArtifactBindingKeys.qualifyRequirements(key, "source", "1", List.of(model, tenant));
        var digest = json.artifactDigest(key, "source", "1", 1, "{}", List.of(), requirements, List.of(), List.of());
        var artifact = new PortableArtifact(new ArtifactRef(key, "source", "1", digest), 1, "{}",
                List.of(), requirements, List.of(), List.of());

        assertThat(json.artifactDigest(key, "source", "1", 1, artifact.payloadJson(), artifact.dependencies(),
                artifact.environmentRequirements(), artifact.capabilities(), artifact.attachments())).isEqualTo(digest);
        assertThat(json.artifactDigest(key, "source", "1", 1, "{}", List.of(),
                List.of(requirements.getLast(), requirements.getFirst(), requirements.getFirst()), List.of(), List.of()))
                .isEqualTo(digest);
        assertThat(json.artifactDigest(key, "source", "1", 1, "{\"enabled\":false}", List.of(), requirements, List.of(), List.of()))
                .isNotEqualTo(digest);
    }

    @Test
    void normalizesManifestCollectionsWithoutErasingAttachmentOrDependencyIdentity() {
        var json = new PortableArtifactJson();
        var key = new ArtifactKey("REPORT_VERSION", "APP", "source-app", null, "report");
        var first = new ArtifactRef(new ArtifactKey("BI_DATASET_VERSION", "APP", "source-app", null, "first"), "source", "1", "a".repeat(64));
        var second = new ArtifactRef(new ArtifactKey("BI_DATASET_VERSION", "APP", "source-app", null, "second"), "source", "1", "b".repeat(64));
        var capabilityA = new CapabilityRequirement("FRONTEND", "a", "1", "c".repeat(64));
        var capabilityB = new CapabilityRequirement("FRONTEND", "b", "1", "d".repeat(64));
        var attachmentA = new PortableAttachment("a", "SOURCE_DOCUMENT", "a.pdf", "application/pdf", 1, "e".repeat(64));
        var attachmentB = new PortableAttachment("b", "SOURCE_DOCUMENT", "b.pdf", "application/pdf", 1, "f".repeat(64));
        var digest = json.artifactDigest(key, "source", "1", 1, "{}", List.of(second, first, first), List.of(),
                List.of(capabilityB, capabilityA, capabilityA), List.of(attachmentB, attachmentA));
        assertThat(json.artifactDigest(key, "source", "1", 1, "{}", List.of(first, second), List.of(),
                List.of(capabilityA, capabilityB), List.of(attachmentA, attachmentB))).isEqualTo(digest);
        assertThat(json.artifactDigest(key, "source", "1", 1, "{}", List.of(first), List.of(),
                List.of(capabilityA, capabilityB), List.of(attachmentA, attachmentB))).isNotEqualTo(digest);
        assertThatThrownBy(() -> json.artifactDigest(key, "source", "1", 1, "{}", List.of(first, second), List.of(),
                List.of(capabilityA, capabilityB), List.of(attachmentA, attachmentA)))
                .hasMessage("RELEASE_ATTACHMENT_LOGICAL_KEY_DUPLICATE");
    }

    @Test
    void onlyNormalizesObjectOrderAndRetainsArrayOrder() {
        PortableArtifactJson json = new PortableArtifactJson();

        assertThat(json.digest("{\"b\":2,\"a\":1}"))
                .isEqualTo(json.digest("{\"a\":1,\"b\":2}"));
        assertThat(json.digest("{\"order\":[1,2]}"))
                .isNotEqualTo(json.digest("{\"order\":[2,1]}"));
    }

    @Test
    void normalizesEquivalentJsonNumbersWithoutChangingSemanticContent() {
        PortableArtifactJson json = new PortableArtifactJson();

        assertThat(json.digest("{\"amount\":1.00}"))
                .isEqualTo(json.digest("{\"amount\":1}"));
        assertThat(json.digest("{\"formula\":\"a+b\",\"unit\":\"HKD\"}"))
                .isNotEqualTo(json.digest("{\"formula\":\"a-b\",\"unit\":\"HKD\"}"));
        assertThat(json.digest("{\"sql\":\"select 1\"}"))
                .isNotEqualTo(json.digest("{\"sql\":\"select 2\"}"));
    }

    @Test
    void retainsFiniteNumbersOutsideDoubleRange() {
        PortableArtifactJson json = new PortableArtifactJson();

        assertThat(json.digest("{\"amount\":1e10000}"))
                .isEqualTo(json.digest("{\"amount\":10e9999}"));
    }

    @Test
    void rejectsDuplicateKeysAndNonFiniteNumbers() {
        PortableArtifactJson json = new PortableArtifactJson();

        assertThatThrownBy(() -> json.digest("{\"a\":1,\"a\":2}"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("RELEASE_JSON_INVALID");
        assertThatThrownBy(() -> json.digest("{\"a\":NaN}"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("RELEASE_JSON_INVALID");
    }

    @Test
    void createsStableUtf8Sha256AndCanonicalArrays() {
        PortableArtifactJson json = new PortableArtifactJson();

        assertThat(json.sha256("abc".getBytes(StandardCharsets.UTF_8)))
                .hasSize(32)
                .containsExactly(
                        (byte) 0xba, (byte) 0x78, (byte) 0x16, (byte) 0xbf,
                        (byte) 0x8f, (byte) 0x01, (byte) 0xcf, (byte) 0xea,
                        (byte) 0x41, (byte) 0x41, (byte) 0x40, (byte) 0xde,
                        (byte) 0x5d, (byte) 0xae, (byte) 0x22, (byte) 0x23,
                        (byte) 0xb0, (byte) 0x03, (byte) 0x61, (byte) 0xa3,
                        (byte) 0x96, (byte) 0x17, (byte) 0x7a, (byte) 0x9c,
                        (byte) 0xb4, (byte) 0x10, (byte) 0xff, (byte) 0x61,
                        (byte) 0xf2, (byte) 0x00, (byte) 0x15, (byte) 0xad
                );
        assertThat(new String(json.canonicalJsonArray(
                "{\"b\":2,\"a\":1}",
                "[2,1]"
        ), StandardCharsets.UTF_8)).isEqualTo("[{\"a\":1,\"b\":2},[2,1]]");
    }
}

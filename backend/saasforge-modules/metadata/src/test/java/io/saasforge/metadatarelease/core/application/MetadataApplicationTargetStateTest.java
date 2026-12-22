package io.saasforge.metadatarelease.core.application;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.databind.json.JsonMapper;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.metadata.json.NativeMetadataRevisionJsonModule;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AbsentHead;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.TargetHead;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MetadataApplicationTargetStateTest {
    private final PortableArtifactJson json = new PortableArtifactJson();
    private final ResourceKey key = new ResourceKey("MESSAGE_TEMPLATE", new NativeMetadataOwner(MetadataScope.TENANT, 1L, 7L), "notice");

    @Test void logicalKeysIncludeFullOwnerAndAbsentResourcesDoNotInventIds() throws Exception {
        assertThat(key).isNotEqualTo(new ResourceKey(key.resourceType(), new NativeMetadataOwner(MetadataScope.TENANT, 1L, 8L), key.resourceCode()));
        assertThat(key).isNotEqualTo(new ResourceKey(key.resourceType(), new NativeMetadataOwner(MetadataScope.TENANT, 2L, 7L), key.resourceCode()));
        var mapper = JsonMapper.builder().addModule(new NativeMetadataRevisionJsonModule()).build();
        String encoded = mapper.writeValueAsString(new AbsentHead(key));
        assertThat(encoded).contains("\"kind\":\"ABSENT\"").doesNotContain("resourceId", "versionId", "rowRevision");
        assertThat(mapper.readValue(encoded, TargetHead.class)).isEqualTo(new AbsentHead(key));
    }

    @Test void completeChannelAndEnablementStateCannotCollapseToOnePublishedPointer() throws Exception {
        String state = json.canonicalJson(java.util.Map.of("enabled", true, "channels", java.util.Map.of("INBOX", "31", "EMAIL", "42")));
        var head = new ExistingHead(key, 9_007_199_254_740_999L, new NativeMetadataRevision.Counter(9_007_199_254_740_998L), state, json.digest(state));
        var mapper = JsonMapper.builder().addModule(new NativeMetadataRevisionJsonModule()).build();
        String encoded = mapper.writeValueAsString(head);
        assertThat(encoded).contains("\"resourceId\":\"9007199254740999\"", "\"value\":\"9007199254740998\"");
        assertThat(mapper.readValue(encoded, TargetHead.class)).isEqualTo(head);
        assertThat(head.stateJson()).contains("EMAIL", "42", "INBOX", "31");
    }

    @Test void headRejectsUnboundedInvalidOrMismatchedStateEvidence() {
        assertThatThrownBy(() -> new ExistingHead(key, 31L, new NativeMetadataRevision.Counter(1), "{}", "a".repeat(64)))
                .hasMessage("METADATA_APPLICATION_HEAD_STATE_MISMATCH");
        assertThatThrownBy(() -> new ExistingHead(key, 31L, new NativeMetadataRevision.Counter(1), "{\"enabled\":true,\"enabled\":false}", "a".repeat(64)))
                .hasMessage("METADATA_APPLICATION_HEAD_STATE_INVALID");
        String oversized = "{\"state\":\"" + "x".repeat(65_536) + "\"}";
        assertThatThrownBy(() -> new ExistingHead(key, 31L, new NativeMetadataRevision.StateDigest(json.digest(oversized)), oversized, json.digest(oversized)))
                .hasMessage("METADATA_APPLICATION_HEAD_STATE_TOO_LARGE");
    }
}

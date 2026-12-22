package io.saasforge.metadatarelease.core.application;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ScopedAbsentHead;
import io.saasforge.metadata.json.NativeMetadataRevisionJsonModule;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NamespaceHead;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.TargetHead;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MetadataApplicationPreciseHeadTest {
    private final PortableArtifactJson json=new PortableArtifactJson();
    private final ResourceKey key=new ResourceKey("AI_PROMPT",new NativeMetadataOwner(MetadataScope.APP,1L,null),"GENERIC");
    @Test void stateCanonicalizationPreservesArbitraryDecimalPrecisionAndLargeIntegers() {
        var state="{\"temperature\":0.123456789012345678,\"nativeId\":900719925474099312345,\"amount\":1e400}";
        var canonical=json.canonicalize(state);var digest=json.digest(state);
        assertThat(new ExistingHead(key,1L,new NativeMetadataRevision.Counter(0),state,digest).stateJson()).isEqualTo(canonical);
        assertThat(new ScopedAbsentHead(key,new NativeMetadataRevision.StateDigest("a".repeat(64)),state,digest).stateJson()).isEqualTo(canonical);
    }
    @Test void invalidDuplicateOrNonObjectStateIsRejected() {
        assertThatThrownBy(()->new ExistingHead(key,1L,new NativeMetadataRevision.Counter(0),"{\"a\":1,\"a\":2}","a".repeat(64))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->new ExistingHead(key,1L,new NativeMetadataRevision.Counter(0),"[]",json.digest("[]"))).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void namespaceHeadRoundTripsItsScopeRevisionWithoutInventingAStableRootId() throws Exception {
        var policyKey = new ResourceKey("AGENT_POLICY", new NativeMetadataOwner(MetadataScope.APP, 9007199254740993L, null), "runtime");
        var state = "{\"projectionDigest\":\"" + "b".repeat(64) + "\"}";
        var head = new NamespaceHead(policyKey, new NativeMetadataRevision.StateDigest("a".repeat(64)), state, json.digest(state));
        var mapper = tools.jackson.databind.json.JsonMapper.builder()
                .addModule(new NativeMetadataRevisionJsonModule()).build();
        var encoded = mapper.writerFor(TargetHead.class).writeValueAsString(head);
        assertThat(encoded).contains("\"kind\":\"NAMESPACE\"").doesNotContain("resourceId");
        assertThat(mapper.readValue(encoded, TargetHead.class)).isEqualTo(head);
        var absent = new ScopedAbsentHead(policyKey, head.revision(), state, json.digest(state));
        assertThat(mapper.readValue(mapper.writerFor(TargetHead.class).writeValueAsString(absent), TargetHead.class)).isEqualTo(absent);
        var counter = new NativeMetadataRevision.Counter(9007199254740993L);
        assertThat(mapper.writeValueAsString(counter))
                .isEqualTo("{\"kind\":\"COUNTER\",\"value\":\"9007199254740993\"}");
        assertThat(mapper.readValue(mapper.writeValueAsString(counter), NativeMetadataRevision.Counter.class)).isEqualTo(counter);
        assertThatThrownBy(() -> mapper.readValue("{\"kind\":\"COUNTER\",\"value\":9007199254740993}", NativeMetadataRevision.class))
                .hasMessageContaining("Invalid native revision shape");
        assertThatThrownBy(() -> mapper.readValue("{\"kind\":\"COUNTER\",\"value\":\"1\",\"extra\":true}", NativeMetadataRevision.class))
                .hasMessageContaining("Invalid native revision shape");
        assertThatThrownBy(() -> mapper.readValue("{\"kind\":\"COUNTER\",\"kind\":\"COUNTER\",\"value\":\"1\"}", NativeMetadataRevision.class))
                .hasMessageContaining("Invalid native revision shape");
        assertThatThrownBy(() -> mapper.readValue(mapper.writeValueAsString(counter), NativeMetadataRevision.StateDigest.class))
                .hasMessageContaining("Expected native state digest");
        assertThatThrownBy(() -> new NamespaceHead(policyKey, head.revision(), state, "c".repeat(64)))
                .hasMessage("METADATA_APPLICATION_HEAD_STATE_MISMATCH");
    }

}

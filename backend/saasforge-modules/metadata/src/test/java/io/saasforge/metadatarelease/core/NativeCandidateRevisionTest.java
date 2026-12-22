package io.saasforge.metadatarelease.core;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.adapter.json.InstallationMaterialJson;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.NativeCandidateRef;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NativeCandidateRevisionTest {
    @Test void exactNativeCountersAndOpaqueNativeStateDigestsAreDifferentContracts() {
        var counter = candidate(new NativeMetadataRevision.Counter(9007199254740993L));
        var digest = candidate(new NativeMetadataRevision.StateDigest("f".repeat(64)));
        var codec = new InstallationMaterialJson();
        assertThat(codec.readCandidate(codec.writeCandidate(counter))).isEqualTo(counter);
        assertThat(codec.readCandidate(codec.writeCandidate(digest))).isEqualTo(digest);
        assertThat(codec.writeCandidate(counter)).contains("\"kind\":\"COUNTER\"","\"value\":\"9007199254740993\"");
        assertThat(codec.writeCandidate(digest)).contains("\"kind\":\"STATE_DIGEST\"");
        assertThatThrownBy(() -> codec.readCandidate(codec.writeCandidate(counter).replace("\"9007199254740993\"","9007199254740993")))
                .hasMessage("RELEASE_MATERIAL_JSON_INVALID");
        assertThatThrownBy(() -> new NativeMetadataRevision.Counter(-1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NativeMetadataRevision.StateDigest("1")).isInstanceOf(IllegalArgumentException.class);
    }

    private static NativeCandidateRef candidate(NativeMetadataRevision revision) {
        return new NativeCandidateRef(101L,81L,1,new ArtifactRef(new ArtifactKey("EXCHANGE_QUERY_VERSION","APP","app-a",null,"query"),
                "source","1","a".repeat(64)),new NativeMetadataOwner(MetadataScope.APP,11L,null),"b".repeat(64),501L,601L,revision,"c".repeat(64));
    }
}

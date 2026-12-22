package io.saasforge.ai.core;

import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.security.PrincipalType;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class AiNativeModelCallTest {
    @Test void theFrozenTargetUsesCanonicalSetOrderAcrossProcessRestarts() {
        var profile=new AiModelProfile("profile","provider","model",10000,1000,Set.of(AiInputModality.TEXT,AiInputModality.IMAGE,AiInputModality.AUDIO),4096,8192);
        var call=new AiNativeModelCall(7L,10L,"native:ai:source","a".repeat(64),"b".repeat(64),Instant.parse("2026-10-31T00:00:00Z"),
                new AiNativeModelCall.Origin(901L,1,"async-job:901/attempt:1",new AsyncJobRequester(PrincipalType.SYSTEM,null)),
                new AiNativeModelCall.Target("registered-1",profile,"c".repeat(64)),List.of());
        assertThat(call.canonicalSnapshot()).contains("\"inputModalities\":[\"AUDIO\",\"IMAGE\",\"TEXT\"]");
        assertThat(call.digest()).isEqualTo(io.saasforge.common.crypto.Sha256Digests.bytes(call.canonicalSnapshot().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }
}

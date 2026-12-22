package io.saasforge.metadatarelease.core;

import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** SHA-256, first unsigned 64 bits, modulo 10000. Inputs and ordering are part of each caller's contract. */
public final class StableBucket {
    private StableBucket() { }
    public static int of(PortableArtifactJson json, List<String> input) {
        byte[] hash = json.sha256(json.canonicalJson(input).getBytes(StandardCharsets.UTF_8));
        return (int) Long.remainderUnsigned(ByteBuffer.wrap(hash).getLong(), 10_000L);
    }
}

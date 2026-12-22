package io.saasforge.sandbox.port;

import io.saasforge.sandbox.application.SandboxOperationCommand;
import io.saasforge.sandbox.provider.SandboxContentDigests;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileWriteRequest;

import java.util.Arrays;
import java.util.Objects;

/** Exact immutable readback and its original authenticated Sandbox admission. */
public final class SandboxInlineInputWrite {
    public static final int CHUNK_BYTES = 512 * 1024;
    private static final String CREATE_SUFFIX = ":sandbox-create";

    private final SandboxInlineInputWitness witness;
    private final SandboxArtifactReference artifact;
    private final SandboxInlineInputWitness.Input input;
    private final byte[] bytes;
    private final String writeKey;

    private SandboxInlineInputWrite(SandboxInlineInputWitness witness, SandboxArtifactReference artifact, byte[] bytes) {
        this.witness = Objects.requireNonNull(witness);
        this.artifact = Objects.requireNonNull(artifact);
        this.bytes = bytes.clone();
        this.input = witness.inputs().stream().filter(entry -> entry.path().equals(artifact.workspacePath())).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Sandbox inline input path was not committed"));
        String createKey = witness.creation().idempotencyKey();
        if (!"INPUT".equals(artifact.role()) || !createKey.endsWith(CREATE_SUFFIX) || createKey.length() == CREATE_SUFFIX.length()
                || input.size() != artifact.sizeBytes() || input.size() != this.bytes.length
                || !input.digest().equals(artifact.digest()) || !input.digest().equals(SandboxContentDigests.sha256(this.bytes))) {
            throw new IllegalArgumentException("Sandbox inline input does not match its committed artifact");
        }
        String pathSuffix = ":file-write:" + input.path().value();
        this.writeKey = createKey.substring(0, createKey.length() - CREATE_SUFFIX.length()) + pathSuffix;
    }

    public static SandboxInlineInputWrite verified(SandboxInlineInputWitness witness, SandboxArtifactReference artifact, byte[] bytes) {
        return new SandboxInlineInputWrite(witness, artifact, bytes);
    }

    public SandboxInlineInputWitness witness() {
        return witness;
    }

    public SandboxArtifactReference artifact() {
        return artifact;
    }

    public SandboxInlineInputWitness.Input input() {
        return input;
    }

    public byte[] bytes() {
        return bytes.clone();
    }

    public String writeKey() {
        return writeKey;
    }

    public boolean matches(SandboxOperationCommand command, SandboxFileWriteRequest write) {
        long offset = write.offset();
        if (!witness.creation().scope().equals(command.scope()) || !witness.creation().actor().equals(command.actor())
                || !artifact.sandboxId().equals(command.sandboxId()) || !input.path().equals(write.path())
                || offset >= bytes.length || offset % CHUNK_BYTES != 0
                || !command.idempotencyKey().equals(writeKey + ":file-write:" + input.path().value() + ":" + offset / CHUNK_BYTES)) {
            return false;
        }
        int from = Math.toIntExact(offset);
        int to = Math.min(bytes.length, from + CHUNK_BYTES);
        byte[] chunk = write.bytes();
        boolean last = to == bytes.length;
        return Arrays.equals(bytes, from, to, chunk, 0, chunk.length)
                && write.chunkDigest().equals(SandboxContentDigests.sha256(chunk)) && write.finalChunk() == last
                && Objects.equals(write.wholeFileDigest(), last ? input.digest() : null);
    }
}

package io.saasforge.sandbox.opensandbox;

import io.saasforge.sandbox.core.runtime.SandboxProtocolException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OpenSandboxSnapshotReferenceCodecTest {

    private final OpenSandboxSnapshotReferenceCodec codec = new OpenSandboxSnapshotReferenceCodec();

    @Test
    void roundTripsRuntimeAndPhysicalSnapshotReferences() {
        String encoded = codec.encode("snapshot/runtime:9001", "physical/uuid:one");

        assertThat(codec.decode(encoded)).isEqualTo(
                new OpenSandboxSnapshotReferenceCodec.SnapshotReference(
                        "snapshot/runtime:9001",
                        "physical/uuid:one"));
    }

    @Test
    void rejectsRawOrMalformedSnapshotReferences() {
        assertThatThrownBy(() -> codec.decode("physical-only"))
                .isInstanceOf(SandboxProtocolException.class);
        assertThatThrownBy(() -> codec.decode("opensandbox-snapshot-v1..."))
                .isInstanceOf(SandboxProtocolException.class);
    }
}

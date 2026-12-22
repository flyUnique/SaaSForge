package io.saasforge.common.crypto;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class Sha256DigestsTest {
    @Test void hashesBytesAndFramesDistinctUtf8ValuesWithoutConcatenationCollisions() {
        assertThat(Sha256Digests.bytes("abc".getBytes(StandardCharsets.UTF_8)))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        assertThat(Sha256Digests.framed("ab", "c")).isNotEqualTo(Sha256Digests.framed("a", "bc"));
        assertThat(Sha256Digests.framed("租户", "a")).isEqualTo(Sha256Digests.framed("租户", "a"));
        assertThatThrownBy(() -> Sha256Digests.framed("a", null)).isInstanceOf(NullPointerException.class);
    }
}

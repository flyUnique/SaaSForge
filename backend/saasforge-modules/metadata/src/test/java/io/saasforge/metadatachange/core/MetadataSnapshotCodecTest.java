package io.saasforge.metadatachange.core;

import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MetadataSnapshotCodecTest {
    private final MetadataSnapshotCodec codec = new MetadataSnapshotCodec();
    @Test void nestedJsonValuesUseTheSameCanonicalFormWithoutLosingFieldsOrArrayOrder() {
        assertThat(codec.jsonValue("{\"z\":[{\"b\":2,\"a\":1},3],\"a\":9007199254740993}").toString())
                .isEqualTo("{\"a\":9007199254740993,\"z\":[{\"a\":1,\"b\":2},3]}");
    }
    @Test void canonicalObjectsKeepPreciseNumbersAndArrayOrder() {
        var one = codec.encode(1, "{\"z\":[1,2],\"a\":9007199254740993}", Set.of("a", "z"));
        var two = codec.encode(1, "{\"a\":9007199254740993,\"z\":[1,2]}", Set.of("a", "z"));
        assertThat(one.canonicalJson()).isEqualTo("{\"a\":9007199254740993,\"z\":[1,2]}");
        assertThat(one.digest()).isEqualTo(two.digest());
        assertThat(MetadataSnapshotCodec.digest(1, one.canonicalJson())).isEqualTo(one.digest());
        assertThat(codec.encode(1, "{\"z\":[2,1],\"a\":9007199254740993}", Set.of("a", "z")).digest())
                .isNotEqualTo(one.digest());
        assertThat(codec.encode(2, one.canonicalJson(), Set.of("a", "z")).digest()).isNotEqualTo(one.digest());
    }
    @Test void nativeBudgetIsExplicitBoundedAndDoesNotRelaxDefaultStoredHistory() {
        String large = "{\"mode\":\"" + "x".repeat(300 * 1024) + "\"}";
        var nativeCodec = new MetadataSnapshotCodec(2 * 1024 * 1024);
        assertThat(nativeCodec.encode(1, large, Set.of("mode")).canonicalJson()).isEqualTo(large);
        assertThat(nativeCodec.differences(large, large)).isEmpty();
        assertThatThrownBy(() -> codec.encode(1, large, Set.of("mode"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> codec.differences(large, large)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MetadataSnapshotCodec(2 * 1024 * 1024 + 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MetadataSnapshotCodec(0)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void rejectsUnknownFieldsDuplicateKeysAndOversizedSnapshots() {
        assertThatThrownBy(() -> codec.encode(1, "{\"secret\":1}", Set.of("mode"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> codec.encode(1, "{\"mode\":1,\"mode\":2}", Set.of("mode"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> codec.encode(1, "{\"mode\":\"" + "x".repeat(262144) + "\"}", Set.of("mode")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}

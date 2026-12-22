package io.saasforge.metadatachange.core;

import io.saasforge.metadata.MetadataScope;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MetadataContractTest {
    @Test void scopeCannotBeImplicitOrCrossApp() {
        assertThatThrownBy(() -> new MetadataIdentity(MetadataScope.GLOBAL, 2L, "CONFIG", "one"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MetadataIdentity(MetadataScope.APP, null, "CONFIG", "one"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MetadataIdentity(MetadataScope.APP, 0L, "CONFIG", "one"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new MetadataIdentity(MetadataScope.APP, 2L, "CONFIG", "one"))
                .isNotEqualTo(new MetadataIdentity(MetadataScope.APP, 3L, "CONFIG", "one"));
    }
}

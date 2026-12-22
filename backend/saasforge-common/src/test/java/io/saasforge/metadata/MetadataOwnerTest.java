package io.saasforge.metadata;

import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MetadataOwnerTest {
    @Test
    void exactOwnersNeverAliasAnotherAppOrTenant() {
        assertThat(MetadataOwner.app(101L)).isEqualTo(new MetadataOwner(MetadataScope.APP, 101L, null));
        assertThat(MetadataOwner.global()).isEqualTo(new MetadataOwner(MetadataScope.GLOBAL, null, null));
        assertThat(MetadataOwner.tenant(101L, 9L)).isNotEqualTo(MetadataOwner.tenant(102L, 9L))
                .isNotEqualTo(MetadataOwner.tenant(101L, 10L)).isNotEqualTo(MetadataOwner.app(101L));
    }

    @Test
    void rejectsMissingSentinelAndContradictoryCoordinates() {
        assertThatThrownBy(() -> new MetadataOwner(null, null, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MetadataOwner.app(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MetadataOwner.app(0L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MetadataOwner.app(-1L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MetadataOwner.tenant(101L, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MetadataOwner.tenant(101L, 0L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MetadataOwner.tenant(101L, -1L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MetadataOwner.tenant(null, 9L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MetadataOwner(MetadataScope.APP, 101L, 9L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MetadataOwner(MetadataScope.GLOBAL, 101L, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MetadataOwner(MetadataScope.GLOBAL, null, 9L)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void modulesCannotAcquireUnsupportedGlobalOwnership() {
        var owner = MetadataOwner.app(101L);
        assertThat(owner.requireSupported(Set.of(MetadataScope.APP, MetadataScope.TENANT))).isSameAs(owner);
        assertThatThrownBy(() -> MetadataOwner.global().requireSupported(Set.of(MetadataScope.APP, MetadataScope.TENANT)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> owner.requireSupported(Set.of())).isInstanceOf(IllegalArgumentException.class);
    }
}

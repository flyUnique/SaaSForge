package io.saasforge.metadatarelease.core;

import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReleaseActorContractTest {
    @Test void publicationActorsAreExplicitlyManagementOrSystemExecutors() {
        for (var type : new PrincipalType[]{PrincipalType.CUSTOMER, PrincipalType.GRANT, PrincipalType.ANONYMOUS}) {
            assertThatThrownBy(() -> new ReleaseActor(type, 31L, null)).isInstanceOf(IllegalArgumentException.class);
        }
    }
    @Test void executionReferencesAreBoundedExplicitFactsWithoutBlankNormalization() {
        for (String invalid : new String[]{" ","x".repeat(257),"job\nsecret"," job:1"}) {
            assertThatThrownBy(() -> new ReleaseActor(PrincipalType.SYS_USER,31L,invalid)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new ReleaseActor(PrincipalType.SYSTEM,null,invalid)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(new ReleaseActor(PrincipalType.SYS_USER,31L,"trace:abc").executionReference()).isEqualTo("trace:abc");
        assertThat(new ReleaseActor(PrincipalType.SYSTEM,null,"async-job:31").id()).isNull();
    }
}

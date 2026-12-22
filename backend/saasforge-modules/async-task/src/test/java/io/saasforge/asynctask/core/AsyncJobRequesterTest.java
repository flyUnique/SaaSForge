package io.saasforge.asynctask.core;

import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AsyncJobRequesterTest {
    @Test
    void unregisteredSystemHasNoInventedActorId() {
        var requester = new AsyncJobRequester(PrincipalType.SYSTEM, null);
        assertThat(requester.actorType()).isEqualTo(PrincipalType.SYSTEM);
        assertThat(requester.actorId()).isNull();
    }

    @Test
    void systemFactoryDoesNotInventAnActorId() {
        assertThat(AsyncJobRequester.system()).isEqualTo(new AsyncJobRequester(PrincipalType.SYSTEM, null));
    }

    @Test
    void authenticatedRequesterStillRequiresItsRegisteredId() {
        assertThatThrownBy(() -> new AsyncJobRequester(PrincipalType.SYS_USER, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AsyncJobRequester(PrincipalType.CUSTOMER, null))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test
    void requesterRejectsSentinelAndAnonymousRegisteredIdentities() {
        assertThatThrownBy(() -> new AsyncJobRequester(PrincipalType.SYSTEM, 0L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AsyncJobRequester(PrincipalType.SYS_USER, -1L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AsyncJobRequester(PrincipalType.ANONYMOUS, 7L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new AsyncJobRequester(PrincipalType.ANONYMOUS, null).actorId()).isNull();
    }
}

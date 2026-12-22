package io.saasforge.scheduledtask.core.service;

import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class ScheduledTaskRequesterTest {

    @Test
    void newSystemRequestsHaveNoFabricatedIdentity() {
        assertThat(ScheduledTaskRequester.system().actorId()).isNull();
    }

    @Test
    void systemRequesterRejectsZeroIdentity() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ScheduledTaskRequester(PrincipalType.SYSTEM, 0L));
    }

    @Test
    void authenticatedRequestersStillRequirePositiveIdentity() {
        assertThat(new ScheduledTaskRequester(PrincipalType.SYS_USER, 7L).actorId()).isEqualTo(7L);
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ScheduledTaskRequester(PrincipalType.SYS_USER, null));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ScheduledTaskRequester(PrincipalType.SYS_USER, 0L));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ScheduledTaskRequester(PrincipalType.SYSTEM, -1L));
    }
    @Test
    void anonymousRequestsNeverClaimARegisteredIdentity() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ScheduledTaskRequester(PrincipalType.ANONYMOUS, 7L));
        assertThat(new ScheduledTaskRequester(PrincipalType.ANONYMOUS, null).actorId()).isNull();
    }
}

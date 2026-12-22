package io.saasforge.authsession.application;

import io.saasforge.authsession.domain.RefreshClientType;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class RefreshSessionTtlPolicyTest {

    @Test
    void usesBrowserIdleTtlForBusinessWeb() {
        RefreshSessionTtlPolicy policy = new RefreshSessionTtlPolicy(
                Duration.ofDays(7),
                Duration.ofDays(30),
                Duration.ofDays(90)
        );

        assertThat(policy.idleTtl(RefreshClientType.BUSINESS_WEB)).isEqualTo(Duration.ofDays(7));
    }
}

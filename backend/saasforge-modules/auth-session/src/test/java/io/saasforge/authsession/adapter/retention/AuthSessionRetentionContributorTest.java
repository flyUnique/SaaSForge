package io.saasforge.authsession.adapter.retention;

import io.saasforge.authsession.adapter.persistence.mybatis.AuthRefreshSessionMapper;
import io.saasforge.authsession.adapter.persistence.mybatis.AuthRefreshTokenMapper;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCleanupContext;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthSessionRetentionContributorTest {

    private static final Instant CUTOFF = Instant.parse("2026-05-01T00:00:00Z");

    private final AuthRefreshTokenMapper tokenMapper = mock(AuthRefreshTokenMapper.class);
    private final AuthRefreshSessionMapper sessionMapper = mock(AuthRefreshSessionMapper.class);

    @Test
    void exposesTokenAndSessionPolicies() {
        AuthRefreshTokenRetentionContributor tokens = new AuthRefreshTokenRetentionContributor(tokenMapper);
        AuthRefreshSessionRetentionContributor sessions = new AuthRefreshSessionRetentionContributor(sessionMapper);

        assertThat(tokens.targetCode()).isEqualTo("auth-refresh-token");
        assertThat(tokens.policy().defaultAge()).isEqualTo(Duration.ofDays(30));
        assertThat(sessions.targetCode()).isEqualTo("auth-refresh-session");
        assertThat(sessions.policy().defaultAge()).isEqualTo(Duration.ofDays(90));
    }

    @Test
    void sessionDeletionRequiresExpiryOrRevocationAndNoRemainingTokens() {
        AuthRefreshSessionRetentionContributor contributor =
                new AuthRefreshSessionRetentionContributor(sessionMapper);
        when(sessionMapper.deleteExpiredWithoutTokens(7L, 1L, CUTOFF, List.of(10L))).thenReturn(1);

        contributor.apply(context(), RetentionAction.DELETE, List.of(10L));

        verify(sessionMapper).deleteExpiredWithoutTokens(7L, 1L, CUTOFF, List.of(10L));
    }

    private static RetentionCleanupContext context() {
        return new RetentionCleanupContext(7L, 1L, 991L, CUTOFF.plus(Duration.ofDays(90)), CUTOFF, false, io.saasforge.retention.core.RetentionResourceScope.APP);
    }
}

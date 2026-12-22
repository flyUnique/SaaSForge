package io.saasforge.messaging.adapter.retention;

import io.saasforge.messaging.adapter.persistence.mybatis.consume.MessageConsumeLogMapper;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MessagingConsumeRetentionContributorTest {

    private static final Instant CUTOFF = Instant.parse("2026-07-01T00:00:00Z");

    private final MessageConsumeLogMapper mapper = mock(MessageConsumeLogMapper.class);

    @ParameterizedTest
    @CsvSource({
            "false,messaging-consume,SUCCEEDED,30",
            "true,messaging-consume-failed,FAILED,180"
    })
    void exposesStatusSpecificPolicies(boolean failed, String targetCode, String status, long days) {
        MessagingConsumeRetentionContributor contributor = new MessagingConsumeRetentionContributor(mapper,
                failed,
                io.saasforge.security.ExecutionScope.APP);

        assertThat(contributor.targetCode()).isEqualTo(targetCode);
        assertThat(contributor.status()).isEqualTo(status);
        assertThat(contributor.policy().defaultAge()).isEqualTo(Duration.ofDays(days));
        assertThat(contributor.policy().action()).isEqualTo(RetentionAction.DELETE);
    }

    @ParameterizedTest
    @CsvSource({"false,SUCCEEDED", "true,FAILED"})
    void usesStableCursorAndRechecksTenantStatusCutoffAndIds(boolean failed, String status) {
        MessagingConsumeRetentionContributor contributor = new MessagingConsumeRetentionContributor(mapper,
                failed,
                io.saasforge.security.ExecutionScope.APP);
        Instant firstAt = CUTOFF.minusSeconds(2);
        Instant secondAt = CUTOFF.minusSeconds(1);
        when(mapper.findRetentionCandidates(7L,
                "APP",
                1L,
                status,
                CUTOFF,
                null,
                null,
                2))
                .thenReturn(List.of(
                        new MessagingRetentionCandidateRow(10L, firstAt),
                        new MessagingRetentionCandidateRow(11L, secondAt)
                ));
        when(mapper.deleteTerminalBefore(7L,
                "APP",
                1L,
                status,
                CUTOFF,
                List.of(10L, 11L))).thenReturn(2);

        RetentionCandidateBatch batch = contributor.findCandidates(context(), null, 2);
        contributor.apply(context(), RetentionAction.DELETE, List.of(10L, 11L));

        assertThat(batch.candidates()).extracting(candidate -> candidate.resourceId())
                .containsExactly(10L, 11L);
        assertThat(batch.nextCursor()).isEqualTo(new RetentionCursor(secondAt, 11L));
        assertThat(batch.hasMore()).isTrue();
        verify(mapper).deleteTerminalBefore(7L,
                "APP",
                1L,
                status,
                CUTOFF,
                List.of(10L, 11L));
    }

    @org.junit.jupiter.api.Test
    void platformCleanupHasIndependentScopeAndNeverScansBusinessTenants() {
        var contributor = new MessagingConsumeRetentionContributor(mapper, false, io.saasforge.security.ExecutionScope.PLATFORM);
        var platform = new RetentionCleanupContext(1L, null, 99L, CUTOFF, CUTOFF, false, io.saasforge.retention.core.RetentionResourceScope.TENANT);
        when(mapper.findRetentionCandidates(1L, "PLATFORM", null, contributor.status(), CUTOFF, null, null, 2)).thenReturn(List.of());
        assertThat(contributor.resourceScope()).isEqualTo(io.saasforge.retention.core.RetentionResourceScope.TENANT);
        assertThat(contributor.targetCode()).endsWith("-platform");
        assertThat(contributor.findCandidates(platform, null, 2).candidates()).isEmpty();
        contributor.apply(platform, RetentionAction.DELETE, List.of(10L));
        verify(mapper).deleteTerminalBefore(1L, "PLATFORM", null, contributor.status(), CUTOFF, List.of(10L));
        var businessTenant = new RetentionCleanupContext(7L, null, 99L, CUTOFF, CUTOFF, false, io.saasforge.retention.core.RetentionResourceScope.TENANT);
        assertThat(contributor.findCandidates(businessTenant, null, 2).candidates()).isEmpty();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> contributor.apply(businessTenant, RetentionAction.DELETE, List.of(10L)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static RetentionCleanupContext context() {
        return new RetentionCleanupContext(7L,
                1L,
                99L,
                CUTOFF.plus(Duration.ofDays(30)),
                CUTOFF,
                false,
                io.saasforge.retention.core.RetentionResourceScope.APP);
    }
}

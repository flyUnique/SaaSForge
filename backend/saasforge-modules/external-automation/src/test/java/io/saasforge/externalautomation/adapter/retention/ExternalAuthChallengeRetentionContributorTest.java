package io.saasforge.externalautomation.adapter.retention;

import io.saasforge.externalautomation.adapter.persistence.mybatis.ExternalAuthChallengeMapper;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCleanupContext;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExternalAuthChallengeRetentionContributorTest {

    @Test
    void deletesOnlyOldTerminalChallengeMetadataAfterOneHundredEightyDays() {
        ExternalAuthChallengeMapper mapper = mock(ExternalAuthChallengeMapper.class);
        ExternalAuthChallengeRetentionContributor contributor =
                new ExternalAuthChallengeRetentionContributor(mapper);
        Instant cutoff = Instant.parse("2026-02-10T00:00:00Z");
        Set<String> statuses = Set.of("CONSUMED", "EXPIRED", "CANCELLED");
        when(mapper.deleteTerminalBefore(11L, 7L, statuses, cutoff, List.of(10L))).thenReturn(1);

        contributor.apply(
                new RetentionCleanupContext(7L, 11L, 991L, cutoff.plus(Duration.ofDays(180)), cutoff, false, io.saasforge.retention.core.RetentionResourceScope.APP),
                RetentionAction.DELETE,
                List.of(10L)
        );

        assertThat(contributor.targetCode()).isEqualTo("external-auth-challenge");
        assertThat(contributor.policy().defaultAge()).isEqualTo(Duration.ofDays(180));
        verify(mapper).deleteTerminalBefore(11L, 7L, statuses, cutoff, List.of(10L));
    }
}

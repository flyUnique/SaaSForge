package io.saasforge.audit.adapter.retention;

import io.saasforge.audit.adapter.persistence.mybatis.AuditLogMapper;
import io.saasforge.audit.event.AuditRetentionClass;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCleanupContext;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuditRetentionContributorTest {

    private static final Instant NOW = Instant.parse("2026-08-09T10:00:00Z");

    @Test
    void regulatedAuditWithoutDeadlineIsNeverSelected() {
        AuditLogMapper mapper = mock(AuditLogMapper.class);
        when(mapper.findRetentionDue(7L,
                "APP",
                1L,
                AuditRetentionClass.REGULATED.name(),
                NOW,
                null,
                null,
                500)).thenReturn(List.of());
        AuditLogRetentionContributor contributor = AuditLogRetentionContributor.regulated(mapper,
                io.saasforge.security.ExecutionScope.APP);

        assertThat(contributor.findCandidates(context(), null, 500).candidates()).isEmpty();

        verify(mapper).findRetentionDue(7L,
                "APP",
                1L,
                AuditRetentionClass.REGULATED.name(),
                NOW,
                null,
                null,
                500);
    }

    @Test
    void deletionUsesThePersistedDeadlineWithoutAPayloadErasurePrerequisite() {
        AuditLogMapper mapper = mock(AuditLogMapper.class);
        when(mapper.deleteRetentionDue(7L, "APP", 1L, "OPERATIONAL", NOW, List.of(11L))).thenReturn(1);
        var contributor = AuditLogRetentionContributor.operational(mapper,
                io.saasforge.security.ExecutionScope.APP);

        assertThat(contributor.policy().action()).isEqualTo(RetentionAction.DELETE);
        assertThat(contributor.apply(context(), RetentionAction.DELETE, List.of(11L)).deletedCount()).isEqualTo(1);
        verify(mapper).deleteRetentionDue(7L, "APP", 1L, "OPERATIONAL", NOW, List.of(11L));
    }

    @Test
    void appAuditRetentionNeverClaimsTenantWideAuthorization() {
        AuditLogMapper mapper = mock(AuditLogMapper.class);
        assertThat(AuditLogRetentionContributor.operational(mapper,
                io.saasforge.security.ExecutionScope.APP).resourceScope())
                .isEqualTo(io.saasforge.retention.core.RetentionResourceScope.APP);
    }

    @Test
    void deletionUsesCanonicalSecurityHoldIdentityWithinItsExecutionScope() {
        var mapper = mock(AuditLogMapper.class);
        assertThat(AuditLogRetentionContributor.security(mapper, io.saasforge.security.ExecutionScope.APP).resourceTargetCode())
                .isEqualTo("audit-log");
        assertThat(AuditLogRetentionContributor.security(mapper, io.saasforge.security.ExecutionScope.PLATFORM).resourceTargetCode())
                .isEqualTo("audit-log-platform");
    }

    private static RetentionCleanupContext context() {
        return new RetentionCleanupContext(7L,
                1L,
                99L,
                NOW,
                NOW.minusSeconds(90L * 24 * 60 * 60),
                false,
                io.saasforge.retention.core.RetentionResourceScope.APP);
    }
}

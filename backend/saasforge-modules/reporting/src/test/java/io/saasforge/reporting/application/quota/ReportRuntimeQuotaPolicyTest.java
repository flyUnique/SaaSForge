package io.saasforge.reporting.application.quota;

import io.saasforge.reporting.config.ReportingProperties;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ReportRuntimeQuotaPolicyTest {

    private final ReportingProperties properties = new ReportingProperties();
    private final RecordingProbe probe = new RecordingProbe();
    private final ReportRuntimeQuotaPolicy policy = new ReportRuntimeQuotaPolicy(
            properties, probe, Clock.fixed(Instant.parse("2026-08-23T10:00:00Z"), ZoneOffset.UTC));

    @Test
    void rejectsExecutionWhenTenantActiveExecutionLimitIsReached() {
        properties.getRuntime().setMaximumConcurrentExecutionsPerTenant(1);
        probe.activeExecutions = 1;

        ReportRuntimeQuotaDecision decision = policy.checkExecutionSubmission(context());

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.reasonCode()).isEqualTo("REPORT_ACTIVE_EXECUTION_LIMIT_EXCEEDED");
        assertThat(decision.limit()).isEqualTo(1);
        assertThat(decision.current()).isEqualTo(1);
    }

    @Test
    void rejectsExportWhenTenantDailyExportLimitIsReached() {
        properties.getRuntime().setMaximumExportsPerTenantPerDay(2);
        probe.exportsSince = 2;

        ReportRuntimeQuotaDecision decision = policy.checkExportSubmission(context());

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.reasonCode()).isEqualTo("REPORT_EXPORT_DAILY_LIMIT_EXCEEDED");
        assertThat(probe.since).isEqualTo(Instant.parse("2026-08-22T10:00:00Z"));
    }

    @Test
    void previewLeaseReleasesItsTenantCounterOnClose() {
        properties.getRuntime().setMaximumConcurrentPreviewsPerTenant(1);
        ReportRuntimeQuotaPolicy.PreviewLease lease = policy.acquirePreview(context());

        assertThat(policy.checkPreview(context()).allowed()).isFalse();

        lease.close();

        assertThat(policy.checkPreview(context()).allowed()).isTrue();
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(10L, "tenant-10", "ADMIN", "Tenant 10", 1),
                new AppContext(1L, "platform", "Platform Console", 1),
                Set.of(10L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 17L, "User 17", "INTERNAL"),
                Set.of("REPORT_RUNNER"),
                Set.of("report:execution:run"),
                List.of(), null, Set.of(), Set.of(), "trace", AuthenticationMethod.BEARER, 99L);
    }

    private static final class RecordingProbe implements ReportRuntimeQuotaProbe {
        private long activeExecutions;
        private long activeExports;
        private long submissionsSince;
        private long exportsSince;
        private Instant since;

        @Override
        public long countActiveExecutions(Long sourceAppId, Long tenantId) {
            return activeExecutions;
        }

        @Override
        public long countActiveExports(Long sourceAppId, Long tenantId) {
            return activeExports;
        }

        @Override
        public long countExecutionSubmissionsSince(Long sourceAppId, Long tenantId, Instant since) {
            this.since = since;
            return submissionsSince;
        }

        @Override
        public long countExportSubmissionsSince(Long sourceAppId, Long tenantId, Instant since) {
            this.since = since;
            return exportsSince;
        }
    }
}

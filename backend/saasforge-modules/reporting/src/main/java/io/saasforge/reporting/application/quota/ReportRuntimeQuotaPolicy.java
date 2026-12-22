package io.saasforge.reporting.application.quota;

import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.config.ReportingProperties;
import io.saasforge.security.SecurityContext;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public final class ReportRuntimeQuotaPolicy {

    private final ReportingProperties properties;
    private final ReportRuntimeQuotaProbe probe;
    private final Clock clock;
    private final ConcurrentHashMap<TenantKey, AtomicInteger> activePreviews = new ConcurrentHashMap<>();

    public ReportRuntimeQuotaPolicy(ReportingProperties properties, ReportRuntimeQuotaProbe probe, Clock clock) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.probe = Objects.requireNonNull(probe, "probe");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public ReportRuntimeQuotaDecision checkExecutionSubmission(SecurityContext context) {
        Objects.requireNonNull(context, "context");
        long active = probe.countActiveExecutions(context.appId(), context.tenantId());
        int activeLimit = properties.getRuntime().getMaximumConcurrentExecutionsPerTenant();
        if (active >= activeLimit) {
            return ReportRuntimeQuotaDecision.reject(ReportRuntimeOperation.EXECUTION,
                    ReportRuntimeQuotaScope.TENANT, "REPORT_ACTIVE_EXECUTION_LIMIT_EXCEEDED",
                    activeLimit, active);
        }
        long submissions = probe.countExecutionSubmissionsSince(context.appId(), context.tenantId(),
                clock.instant().minus(java.time.Duration.ofDays(1)));
        int submissionLimit = properties.getRuntime().getMaximumSubmissionsPerTenantPerDay();
        if (submissions >= submissionLimit) {
            return ReportRuntimeQuotaDecision.reject(ReportRuntimeOperation.EXECUTION,
                    ReportRuntimeQuotaScope.TENANT, "REPORT_EXECUTION_DAILY_LIMIT_EXCEEDED",
                    submissionLimit, submissions);
        }
        return ReportRuntimeQuotaDecision.allow(ReportRuntimeOperation.EXECUTION,
                ReportRuntimeQuotaScope.TENANT, activeLimit, active);
    }

    public ReportRuntimeQuotaDecision checkExportSubmission(SecurityContext context) {
        Objects.requireNonNull(context, "context");
        long active = probe.countActiveExports(context.appId(), context.tenantId());
        int activeLimit = properties.getRuntime().getMaximumConcurrentExportsPerTenant();
        if (active >= activeLimit) {
            return ReportRuntimeQuotaDecision.reject(ReportRuntimeOperation.EXPORT,
                    ReportRuntimeQuotaScope.TENANT, "REPORT_ACTIVE_EXPORT_LIMIT_EXCEEDED",
                    activeLimit, active);
        }
        Instant since = clock.instant().minus(java.time.Duration.ofDays(1));
        long exports = probe.countExportSubmissionsSince(context.appId(), context.tenantId(), since);
        int exportLimit = properties.getRuntime().getMaximumExportsPerTenantPerDay();
        if (exports >= exportLimit) {
            return ReportRuntimeQuotaDecision.reject(ReportRuntimeOperation.EXPORT,
                    ReportRuntimeQuotaScope.TENANT, "REPORT_EXPORT_DAILY_LIMIT_EXCEEDED",
                    exportLimit, exports);
        }
        return ReportRuntimeQuotaDecision.allow(ReportRuntimeOperation.EXPORT,
                ReportRuntimeQuotaScope.TENANT, activeLimit, active);
    }

    public ReportRuntimeQuotaDecision checkPreview(SecurityContext context) {
        TenantKey key = key(context);
        long active = activePreviews.getOrDefault(key, new AtomicInteger()).get();
        int limit = properties.getRuntime().getMaximumConcurrentPreviewsPerTenant();
        if (active >= limit) {
            return ReportRuntimeQuotaDecision.reject(ReportRuntimeOperation.PREVIEW,
                    ReportRuntimeQuotaScope.TENANT, "REPORT_PREVIEW_LIMIT_EXCEEDED", limit, active);
        }
        return ReportRuntimeQuotaDecision.allow(ReportRuntimeOperation.PREVIEW,
                ReportRuntimeQuotaScope.TENANT, limit, active);
    }

    public PreviewLease acquirePreview(SecurityContext context) {
        TenantKey key = key(context);
        AtomicInteger counter = activePreviews.computeIfAbsent(key, ignored -> new AtomicInteger());
        int current = counter.incrementAndGet();
        int limit = properties.getRuntime().getMaximumConcurrentPreviewsPerTenant();
        if (current > limit) {
            int remaining = counter.decrementAndGet();
            cleanup(key, counter, remaining);
            throw limitExceeded("REPORT_PREVIEW_LIMIT_EXCEEDED");
        }
        return new PreviewLease(key, counter);
    }

    public void requireAllowed(ReportRuntimeQuotaDecision decision) {
        if (!decision.allowed()) {
            throw limitExceeded(decision.reasonCode());
        }
    }

    public void requireFileBackedPayloadLimit(long count) {
        int limit = properties.getRuntime().getMaximumFileBackedPayloadsPerSnapshot();
        if (count > limit) {
            throw limitExceeded("REPORT_SNAPSHOT_FILE_PAYLOAD_LIMIT_EXCEEDED");
        }
    }

    private ReportingRuntimeException limitExceeded(String externalCode) {
        return new ReportingRuntimeException(ReportingErrorCode.LIMIT_EXCEEDED, externalCode);
    }

    private TenantKey key(SecurityContext context) {
        Objects.requireNonNull(context, "context");
        return new TenantKey(context.appId(), context.tenantId());
    }

    private void cleanup(TenantKey key, AtomicInteger counter, int remaining) {
        if (remaining <= 0) {
            activePreviews.remove(key, counter);
        }
    }

    public final class PreviewLease implements AutoCloseable {
        private final TenantKey key;
        private final AtomicInteger counter;
        private boolean closed;

        private PreviewLease(TenantKey key, AtomicInteger counter) {
            this.key = key;
            this.counter = counter;
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            cleanup(key, counter, counter.decrementAndGet());
        }
    }

    private record TenantKey(Long appId, Long tenantId) {
        private TenantKey {
            if (appId == null || appId <= 0) {
                throw new IllegalArgumentException("appId is required");
            }
            if (tenantId == null || tenantId <= 0) {
                throw new IllegalArgumentException("tenantId is required");
            }
        }
    }
}

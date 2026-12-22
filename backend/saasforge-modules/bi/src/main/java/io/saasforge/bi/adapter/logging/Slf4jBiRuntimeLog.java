package io.saasforge.bi.adapter.logging;

import io.saasforge.bi.application.port.BiRuntimeLog;
import io.saasforge.bi.application.port.BiRuntimeLogEntry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;

public final class Slf4jBiRuntimeLog implements BiRuntimeLog {

    private static final Logger log = LoggerFactory.getLogger(Slf4jBiRuntimeLog.class);

    @Override
    public void dashboardQueryCompleted(BiRuntimeLogEntry entry) {
        BiRuntimeLogEntry value = Objects.requireNonNull(entry, "entry");
        log.info(
                "biDashboardQueryCompleted traceId={} appId={} tenantId={} principalId={} "
                        + "dashboardVersionId={} chartVersionIds={} datasetVersionIds={} "
                        + "queryVersionIds={} widgetCount={} datasetCount={} resultRowCount={} "
                        + "durationMs={} cacheOutcome={} errorClass={}",
                value.traceId(),
                value.appId(),
                value.tenantId(),
                value.principalId(),
                value.dashboardVersionId(),
                value.chartVersionIds(),
                value.datasetVersionIds(),
                value.queryVersionIds(),
                value.widgetCount(),
                value.datasetCount(),
                value.resultRowCount(),
                value.durationMs(),
                value.cacheOutcome(),
                value.errorClass());
    }
}

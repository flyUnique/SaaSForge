package io.saasforge.bi.application.port;

import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.version.BiResourceType;

import java.time.Duration;

public interface BiMetrics {

    void recordDashboardQuery(QueryOutcome outcome, Duration duration);

    void recordDatasetQuery(QueryOutcome outcome, Duration duration);

    void recordCache(CacheOutcome outcome);

    void recordCacheDegraded();

    void recordWidget(WidgetOutcome outcome, BiChartType chartType, ErrorClass errorClass);

    void recordValidation(BiResourceType resourceType, ValidationOutcome outcome);

    void recordPublish(BiResourceType resourceType, PublishOutcome outcome);

    enum QueryOutcome {
        SUCCESS,
        EMPTY,
        ERROR
    }

    enum CacheOutcome {
        HIT,
        MISS,
        SKIP,
        DEGRADED
    }

    enum WidgetOutcome {
        SUCCESS,
        EMPTY,
        WAITING_INPUT,
        ERROR
    }

    enum ErrorClass {
        NONE,
        AUTHORIZATION,
        QUERY_TIMEOUT,
        RESULT_ROW_LIMIT,
        RESULT_BYTE_LIMIT,
        SCHEMA_CHANGED,
        DEPENDENCY_UNAVAILABLE,
        UNKNOWN
    }

    enum ValidationOutcome {
        VALID,
        INVALID
    }

    enum PublishOutcome {
        SUCCESS,
        CONFLICT,
        REJECTED
    }
}

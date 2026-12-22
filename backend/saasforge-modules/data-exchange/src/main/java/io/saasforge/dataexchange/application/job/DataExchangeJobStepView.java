package io.saasforge.dataexchange.application.job;

import io.saasforge.asynctask.core.AsyncJobStep;
import io.saasforge.asynctask.core.AsyncJobStepStatus;

import java.util.Map;

public record DataExchangeJobStepView(
        String stepName,
        AsyncJobStepStatus status,
        Map<String, Object> statistics,
        String errorMessage
) {

    public DataExchangeJobStepView {
        statistics = statistics == null ? Map.of() : Map.copyOf(statistics);
    }

    public static DataExchangeJobStepView from(AsyncJobStep step) {
        return new DataExchangeJobStepView(
                step.stepName(),
                step.status(),
                DataExchangeJobView.safeStatistics(step.resultPayload()),
                null
        );
    }
}

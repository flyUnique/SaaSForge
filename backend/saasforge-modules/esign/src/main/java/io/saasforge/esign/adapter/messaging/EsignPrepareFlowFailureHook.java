package io.saasforge.esign.adapter.messaging;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.port.AsyncJobHook;
import io.saasforge.esign.domain.EsignFlow;
import io.saasforge.esign.domain.EsignFlowStatus;
import io.saasforge.esign.domain.EsignFlowFailed;
import io.saasforge.esign.port.EsignFlowRepository;
import io.saasforge.event.model.EventContext;
import io.saasforge.event.model.StandardEventContext;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.security.AppContextResolver;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Objects;

public final class EsignPrepareFlowFailureHook implements AsyncJobHook {

    private static final String DEFAULT_ERROR = "esign prepare flow async job failed";

    private final EsignFlowRepository flowRepository;
    private final Clock clock;
    private final EventPublisher eventPublisher;
    private final AppContextResolver appContexts;

    public EsignPrepareFlowFailureHook(
            EsignFlowRepository flowRepository,
            EventPublisher eventPublisher,
            Clock clock,
            AppContextResolver appContexts
    ) {
        this.flowRepository = Objects.requireNonNull(flowRepository, "flowRepository must not be null");
        this.eventPublisher = Objects.requireNonNull(eventPublisher, "eventPublisher must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.appContexts = Objects.requireNonNull(appContexts, "appContexts must not be null");
    }

    @Override
    public void onFailed(AsyncJob job) {
        Objects.requireNonNull(job, "job must not be null");
        if (!EsignPrepareFlowJobHandler.JOB_TYPE.equals(job.jobType())) {
            return;
        }
        Long flowId = EsignAsyncJobContract.flowId(job);
        flowRepository.findById(job.tenantId(), flowId)
                .filter(flow -> {
                    EsignAsyncJobContract.requireOwner(job, flow);
                    return flow.status() == EsignFlowStatus.PREPARING;
                })
                .map(flow -> markFailed(flow, job))
                .map(flowRepository::save)
                .ifPresent(flow -> publishFailed(flow, job));
    }

    private void publishFailed(EsignFlow flow, AsyncJob job) {
        var scope = new StandardEventContext(flow.tenantId(), appContexts.requireAppContext(flow.sourceAppId()), job.traceId());
        var values = new LinkedHashMap<>(scope.toEventContext().values());
        values.put("executionReference", "async_job:" + job.jobId());
        values.put("flowId", flow.id().toString());
        eventPublisher.publish(EsignFlowFailed.from(flow), new EventContext(values));
    }

    private EsignFlow markFailed(EsignFlow flow, AsyncJob job) {
        return flow.markFailed(errorMessage(job), clock.instant());
    }

    private static String errorMessage(AsyncJob job) {
        String lastError = job.lastError();
        if (lastError == null || lastError.isBlank()) {
            return DEFAULT_ERROR;
        }
        return lastError;
    }
}

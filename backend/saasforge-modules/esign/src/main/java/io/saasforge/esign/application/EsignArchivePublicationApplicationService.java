package io.saasforge.esign.application;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.esign.domain.EsignFlow;
import io.saasforge.esign.domain.EsignFlowArchived;
import io.saasforge.esign.domain.EsignFlowStatus;
import io.saasforge.esign.port.EsignFlowRepository;
import io.saasforge.event.model.EventContext;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.security.ExecutionScope;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.function.Supplier;

public class EsignArchivePublicationApplicationService {
    public static final String JOB_TYPE = "esign_archive_signed_file";

    private final AsyncJobRepository jobs;
    private final EsignFlowRepository flows;
    private final EventPublisher events;
    private final Clock clock;

    public EsignArchivePublicationApplicationService(AsyncJobRepository jobs, EsignFlowRepository flows,
            EventPublisher events, Clock clock) {
        this.jobs = Objects.requireNonNull(jobs);
        this.flows = Objects.requireNonNull(flows);
        this.events = Objects.requireNonNull(events);
        this.clock = Objects.requireNonNull(clock);
    }

    public void requireCurrentAttempt(AsyncJob submitted, EsignFlow flow) {
        requireCurrent(submitted, flow, false);
    }

    @Transactional
    public EsignFlow publish(AsyncJob submitted, EsignFlow expected, Supplier<String> saveOriginalFile) {
        // File performs its native write outside this transaction. Its local adoption joins this publication.
        String fileCode = saveOriginalFile.get();
        requireCurrent(submitted, expected, true);
        EsignFlow current = flows.findById(expected.tenantId(), expected.id()).orElseThrow(EsignException::flowNotFound);
        if (!expected.sourceAppId().equals(current.sourceAppId()) || expected.provider() != current.provider()
                || !Objects.equals(expected.providerFlowId(), current.providerFlowId())) throw EsignException.fileAccessDenied();
        if (current.status() == EsignFlowStatus.COMPLETED && fileCode.equals(current.signedFileCode())) return current;
        if (current.status() != EsignFlowStatus.COMPLETED_PENDING_ARCHIVE || !expected.versionNo().equals(current.versionNo())) {
            throw EsignException.invalidState();
        }
        var now = clock.instant();
        EsignFlow completed = flows.save(current.markCompleted(fileCode, now, now));
        var values = new LinkedHashMap<String, String>();
        values.put("tenantId", completed.tenantId().toString());
        values.put("sourceAppId", completed.sourceAppId().toString());
        values.put("executionReference", "async_job:" + submitted.jobId());
        values.put("traceId", submitted.traceId() == null ? "" : submitted.traceId());
        values.put("flowId", completed.id().toString());
        events.publish(EsignFlowArchived.from(completed), new EventContext(values));
        return completed;
    }

    private void requireCurrent(AsyncJob submitted, EsignFlow flow, boolean lock) {
        var persisted = (lock ? jobs.findByIdForUpdate(flow.tenantId(), flow.sourceAppId(), submitted.jobId())
                : jobs.findById(flow.tenantId(), flow.sourceAppId(), submitted.jobId()))
                .orElseThrow(EsignException::fileAccessDenied);
        String flowId = flow.id().toString();
        if (submitted.status() != AsyncJobStatus.RUNNING || submitted.attempts() < 1 || persisted.status() != AsyncJobStatus.RUNNING
                || persisted.executionScope() != ExecutionScope.APP || persisted.attempts() != submitted.attempts()
                || persisted.cancellationRequestedAt() != null || !Objects.equals(persisted.timeoutAt(), submitted.timeoutAt())
                || persisted.timeoutAt() != null && !clock.instant().isBefore(persisted.timeoutAt())
                || !JOB_TYPE.equals(persisted.jobType()) || !"esign_flow".equals(persisted.bizType())
                || !flowId.equals(persisted.bizId()) || !flowId.equals(persisted.payload().get("flowId"))
                || !(JOB_TYPE + ":" + flowId).equals(persisted.idempotencyKey())
                || !flow.tenantId().equals(persisted.tenantId()) || !flow.sourceAppId().equals(persisted.sourceAppId())) {
            throw EsignException.fileAccessDenied();
        }
    }
}

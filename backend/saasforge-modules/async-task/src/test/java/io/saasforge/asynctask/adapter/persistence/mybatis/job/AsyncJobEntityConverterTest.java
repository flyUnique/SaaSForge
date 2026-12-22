package io.saasforge.asynctask.adapter.persistence.mybatis.job;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobStep;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AsyncJobEntityConverterTest {

    private final AsyncJobEntityConverter converter = new AsyncJobEntityConverter(new tools.jackson.databind.json.JsonMapper());

    @Test void roundTripsTheAcceptedLogicalTriggerReference() {
        var command=new io.saasforge.asynctask.core.SubmitAsyncJobCommand(2L,11L,"fixture-job","fixture","object",Map.of(),3,"key",AsyncJobTriggerMode.MQ,0,null)
                .withTriggerReference("cluster-a");
        var job=AsyncJob.create(command,100L,AsyncJobRequester.system(),"trace",Instant.EPOCH);
        var entity=converter.toEntity(job);
        assertThat(entity.getTriggerReference()).isEqualTo("cluster-a");
        assertThat(converter.toDomain(entity).triggerReference()).isEqualTo("cluster-a");
    }

    @Test
    void preservesUnregisteredSystemRequesterAndExecutionReferenceThroughPersistenceBoundary() {
        Instant now = Instant.parse("2026-09-07T08:00:00Z");
        AsyncJob job = AsyncJob.create(2L, 3L, 991L, new AsyncJobRequester(PrincipalType.SYSTEM, null),
                "technical_job", "technical_process", "process-1", Map.of("executionReference", "scheduled-trigger:44"),
                1, "system-request", AsyncJobTriggerMode.SCHEDULED, 0, Duration.ofMinutes(10), "trace-44", now);
        AsyncJobEntity entity = converter.toEntity(job);
        AsyncJob restored = converter.toDomain(entity);
        assertThat(entity.getRequestedByType()).isEqualTo("SYSTEM");
        assertThat(entity.getRequestedById()).isNull();
        assertThat(restored.requestedBy().actorId()).isNull();
        assertThat(restored.sourceAppId()).isEqualTo(3L);
        assertThat(restored.tenantId()).isEqualTo(2L);
        assertThat(restored.payload()).containsEntry("executionReference", "scheduled-trigger:44");
        assertThat(restored.jobId()).isEqualTo(991L);
    }

    @Test
    void rehydrationRejectsInventedSystemIdentity() {
        AsyncJob job = AsyncJob.create(1L, 11L, 992L, AsyncJobRequester.system(),
                "technical_job", "technical", "1", Map.of(), 1, null,
                AsyncJobTriggerMode.SCHEDULED, 0, null, null, Instant.parse("2026-09-01T00:00:00Z"));
        AsyncJobEntity entity = converter.toEntity(job);
        entity.setRequestedById(0L);
        assertThatThrownBy(() -> converter.toDomain(entity)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void convertsDomainJobToMybatisEntityAndBack() {
        Instant now = Instant.parse("2026-07-06T00:00:00Z");
        AsyncJob job = AsyncJob.rehydrate(2L, 1L, 9001L, new AsyncJobRequester(PrincipalType.SYS_USER, 7001L), "company_register_submit", "workflow_instance", "workflow-1", Map.of("orderId", "order-1"), 3, "idem-1", AsyncJobTriggerMode.MQ, 8, now.plus(Duration.ofMinutes(30)), "trace-1", now, List.of(AsyncJobStep.succeeded("prepare", Map.of("prepared", true))), AsyncJobStatus.WAITING_RETRY, 1, 40, "waiting for registry response", Map.of("messageId", "msg-1"), "remote unavailable", now.plus(Duration.ofMinutes(5)), now.plusSeconds(1), null, now.plusSeconds(2), 4);

        AsyncJobEntity entity = converter.toEntity(job);
        AsyncJob restored = converter.toDomain(entity);

        assertThat(entity.getJobId()).isEqualTo(9001L);
        assertThat(entity.getTenantId()).isEqualTo(2L);
        assertThat(entity.getSourceAppId()).isEqualTo(1L);
        assertThat(entity.getRequestedByType()).isEqualTo("SYS_USER");
        assertThat(entity.getRequestedById()).isEqualTo(7001L);
        assertThat(entity.getProgressPercent()).isEqualTo(40);
        assertThat(entity.getProgressDescription()).isEqualTo("waiting for registry response");
        assertThat(entity.getPayload()).contains("\"orderId\":\"order-1\"");
        assertThat(entity.getStepsPayload()).contains("\"stepName\":\"prepare\"");
        assertThat(restored.tenantId()).isEqualTo(2L);
        assertThat(restored.sourceAppId()).isEqualTo(1L);
        assertThat(restored.jobId()).isEqualTo(job.jobId());
        assertThat(restored.requestedBy()).isEqualTo(new AsyncJobRequester(PrincipalType.SYS_USER, 7001L));
        assertThat(restored.triggerMode()).isEqualTo(AsyncJobTriggerMode.MQ);
        assertThat(restored.idempotencyKey()).isEqualTo("idem-1");
        assertThat(restored.priority()).isEqualTo(8);
        assertThat(restored.timeoutAt()).isEqualTo(now.plus(Duration.ofMinutes(30)));
        assertThat(restored.status()).isEqualTo(AsyncJobStatus.WAITING_RETRY);
        assertThat(restored.progressPercent()).isEqualTo(40);
        assertThat(restored.progressDescription()).isEqualTo("waiting for registry response");
        assertThat(restored.steps())
                .extracting(AsyncJobStep::stepName)
                .containsExactly("prepare");
        assertThat(restored.versionNo()).isEqualTo(4);
    }

    @Test
    void roundTripsRunningJobCancellationRequestTimestamp() {
        Instant createdAt = Instant.parse("2026-08-23T15:00:00Z");
        Instant cancellationRequestedAt = Instant.parse("2026-08-23T15:05:00Z");
        AsyncJob job = AsyncJob.rehydrate(
                2L,
                1L,
                9001L,
                new AsyncJobRequester(PrincipalType.SYS_USER, 7001L),
                "company_register_submit",
                "workflow_instance",
                "workflow-1",
                Map.of(),
                3,
                "idem-1",
                AsyncJobTriggerMode.MQ,
                8,
                null,
                "trace-1",
                createdAt,
                List.of(),
                AsyncJobStatus.RUNNING,
                1,
                40,
                "calling registry",
                Map.of(),
                null,
                createdAt,
                createdAt,
                null,
                cancellationRequestedAt,
                4,
                cancellationRequestedAt
        );

        AsyncJobEntity entity = converter.toEntity(job);
        AsyncJob restored = converter.toDomain(entity);

        assertThat(entity.getCancellationRequestedAt()).isEqualTo(cancellationRequestedAt);
        assertThat(restored.status()).isEqualTo(AsyncJobStatus.RUNNING);
        assertThat(restored.cancellationRequestedAt()).isEqualTo(cancellationRequestedAt);
    }
}

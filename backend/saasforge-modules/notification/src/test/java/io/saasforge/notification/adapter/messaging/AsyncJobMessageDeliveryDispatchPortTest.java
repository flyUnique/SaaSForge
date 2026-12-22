package io.saasforge.notification.adapter.messaging;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class AsyncJobMessageDeliveryDispatchPortTest {

    private static final Instant NOW = Instant.parse("2026-07-10T02:00:00Z");

    @Test
    void submitsNotificationDeliveryUsingThreadTriggerModeAndSourceApp() {
        CapturingAsyncJobRepository repository = new CapturingAsyncJobRepository();
        AsyncJobTrigger trigger = org.mockito.Mockito.mock(AsyncJobTrigger.class);
        org.mockito.Mockito.when(trigger.supports(AsyncJobTriggerMode.THREAD)).thenReturn(true);
        AsyncJobService asyncJobService = new AsyncJobService(
                repository,
                () -> 9001L,
                Clock.fixed(NOW, ZoneOffset.UTC),
                trigger
        );
        AsyncJobMessageDeliveryDispatchPort dispatchPort = new AsyncJobMessageDeliveryDispatchPort(
                asyncJobService, new NotificationDeliveryProperties(),
                io.saasforge.notification.port.NotificationDeliveryRouting.threadOnly(), trigger);

        dispatchPort.schedule(context(2L), MessageDelivery.pending(
                2001L,
                1L,
                1001L,
                MessageChannel.EMAIL,
                3001L,
                "payment_notice_email",
                1,
                RecipientType.EMAIL_ADDRESS,
                null,
                "email-hash",
                "c***@example.com",
                "付款通知",
                "付款已确认",
                0,
                NOW
        ));

        assertThat(repository.saved).isNotNull();
        org.mockito.Mockito.verify(trigger).trigger(repository.saved);
        assertThat(repository.saved.triggerMode()).isEqualTo(AsyncJobTriggerMode.THREAD);
        assertThat(repository.saved.sourceAppId()).isEqualTo(2L);
        assertThat(repository.saved.jobType()).isEqualTo(NotificationSendJobHandler.JOB_TYPE);
        assertThat(repository.saved.payload()).containsEntry("deliveryId", "2001");
    }

    @Test
    void namedAndDefaultMqSelectionsPreserveTrustedRequesterAndTimeout() {
        for (String code : new String[]{null, "cluster-a"}) {
            var jobs = org.mockito.Mockito.mock(AsyncJobService.class);
            var properties = new NotificationDeliveryProperties();
            properties.setExecutionTimeout(java.time.Duration.ofSeconds(17));
            var trigger = org.mockito.Mockito.mock(AsyncJobTrigger.class);
            org.mockito.Mockito.when(trigger.supports(AsyncJobTriggerMode.MQ)).thenReturn(true);
            var adapter = new AsyncJobMessageDeliveryDispatchPort(jobs, properties, (security, selected) -> AsyncJobTriggerMode.MQ, trigger);
            var context = context(2L);
            var delivery = MessageDelivery.pending(2001L, 1L, 1001L, MessageChannel.INBOX, 3001L, "fixture", 1,
                    RecipientType.CUSTOMER, "5001", null, null, "Subject", "Body", 0, NOW);
            adapter.schedule(context, delivery, code);
            var command = org.mockito.ArgumentCaptor.forClass(SubmitAsyncJobCommand.class);
            org.mockito.Mockito.verify(jobs).submit(command.capture(), org.mockito.ArgumentMatchers.eq(io.saasforge.asynctask.core.AsyncJobRequester.fromSecurityContext(context)), org.mockito.ArgumentMatchers.eq(context));
            assertThat(command.getValue().triggerMode()).isEqualTo(AsyncJobTriggerMode.MQ);
            assertThat(command.getValue().triggerReference()).isEqualTo(code);
            assertThat(command.getValue().timeout()).isEqualTo(java.time.Duration.ofSeconds(17));
        }
    }

    @Test
    void standaloneThreadOnlyRoutingRejectsExplicitMqAndUnavailableTriggerWithoutSubmitting() {
        var jobs = org.mockito.Mockito.mock(AsyncJobService.class);
        var trigger = org.mockito.Mockito.mock(AsyncJobTrigger.class);
        var adapter = new AsyncJobMessageDeliveryDispatchPort(jobs, new NotificationDeliveryProperties(),
                io.saasforge.notification.port.NotificationDeliveryRouting.threadOnly(), trigger);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> adapter.validateSelection(context(2L), "cluster-a"))
                .hasMessageContaining("NOTIFICATION_MQ_ROUTING_UNAVAILABLE");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> adapter.validateSelection(context(2L), null))
                .hasMessageContaining("ASYNC_JOB_TRIGGER_MODE_UNAVAILABLE");
        org.mockito.Mockito.verifyNoInteractions(jobs);
    }

    private static SecurityContext context(Long appId) {
        return SecurityContext.systemExecution(
                new TenantContext(1L, "platform-default", "PLATFORM", "Default Platform Tenant", 1L),
                new io.saasforge.security.AppContext(appId, "app-" + appId, "App " + appId, 0L),
                "trace-test", "test:notification:dispatch", Set.of());
    }

    private static final class CapturingAsyncJobRepository implements AsyncJobRepository {

        private AsyncJob saved;

        @Override
        public void insert(AsyncJob job) {
            this.saved = job;
        }

        @Override
        public boolean updateIfVersionMatches(AsyncJob job, long expectedVersionNo) {
            this.saved = job;
            return true;
        }

        @Override
        public Optional<AsyncJob> findById(Long jobId) {
            return Optional.ofNullable(saved).filter(job -> job.jobId().equals(jobId));
        }

        @Override
        public Optional<AsyncJob> findById(Long tenantId, Long jobId) {
            return findById(jobId).filter(job -> job.tenantId().equals(tenantId));
        }

        @Override
        public Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long jobId) {
            return findById(tenantId, jobId);
        }

        @Override
        public Optional<AsyncJob> findByIdempotencyKey(io.saasforge.security.ExecutionScope executionScope, Long tenantId, Long sourceAppId, String idempotencyKey) {
            return Optional.ofNullable(saved).stream()
                    .filter(job -> job.executionScope() == executionScope)
                    .filter(job -> java.util.Objects.equals(job.tenantId(), tenantId))
                    .filter(job -> java.util.Objects.equals(job.sourceAppId(), sourceAppId))
                    .filter(job -> idempotencyKey.equals(job.idempotencyKey()))
                    .findFirst();
        }

        @Override
        public Optional<AsyncJob> findNextRunnable(Instant now) {
            return Optional.empty();
        }

        @Override
        public List<AsyncJob> findRunnable(Instant now, int limit) {
            return List.of();
        }

        @Override
        public List<AsyncJob> findRunnable(Long tenantId, Instant now, int limit) {
            return List.of();
        }

        @Override
        public List<AsyncJob> findWaitingCallbackTimedOut(Instant now, int limit) {
            return List.of();
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> findLatestByBusinessReference(
            Long tenantId,
            Long sourceAppId,
            String jobType,
            String bizType,
            String bizId
    ) { throw new UnsupportedOperationException("test fixture does not support findLatestByBusinessReference"); }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findFailedByBizIds(
            Long tenantId,
            String jobType,
            String bizType,
            java.util.Collection<String> bizIds
    ) { throw new UnsupportedOperationException("test fixture does not support findFailedByBizIds"); }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunnableAfter(java.time.Instant now, io.saasforge.asynctask.core.AsyncJobRunnableCursor cursor, int limit) { throw new UnsupportedOperationException("test fixture does not support findRunnableAfter"); }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunnable(java.time.Instant now, int limit) { throw new UnsupportedOperationException("test fixture does not support claimRunnable"); }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> claimById(Long jobId, java.time.Instant now) { throw new UnsupportedOperationException("test fixture does not support claimById"); }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimWaitingTimedOut(io.saasforge.asynctask.core.AsyncJobStatus waitingStatus, String errorCode, java.time.Instant now, int limit) { throw new UnsupportedOperationException("test fixture does not support claimWaitingTimedOut"); }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunningTimedOut(java.time.Instant now, int limit) { throw new UnsupportedOperationException("test fixture does not support claimRunningTimedOut"); }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimQueuedTimedOut(java.time.Instant now, int limit) { throw new UnsupportedOperationException("test fixture does not support claimQueuedTimedOut"); }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage page(io.saasforge.asynctask.core.AsyncJobPageQuery query) { throw new UnsupportedOperationException("test fixture does not support page"); }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageVisible(io.saasforge.asynctask.core.AsyncJobPageQuery query) { throw new UnsupportedOperationException("test fixture does not support pageVisible"); }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageByJobTypes(io.saasforge.asynctask.core.AsyncJobPageQuery query, java.util.Set<String> jobTypes) { throw new UnsupportedOperationException("test fixture does not support pageByJobTypes"); }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRetentionCandidates(
            Long tenantId,
            Long sourceAppId,
            java.util.Set<String> jobTypes,
            java.util.Set<io.saasforge.asynctask.core.AsyncJobStatus> statuses,
            java.time.Instant cutoff,
            java.time.Instant cursorAt,
            Long cursorId,
            int limit,
            Long excludedJobId
    ) { throw new UnsupportedOperationException("test fixture does not support findRetentionCandidates"); }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunningTimedOut(java.time.Instant now, int limit) { throw new UnsupportedOperationException("test fixture does not support findRunningTimedOut"); }

        @Override
        public boolean deleteIfVersionMatches(Long tenantId, Long sourceAppId, Long jobId, long expectedVersionNo) { throw new UnsupportedOperationException("test fixture does not support deleteIfVersionMatches"); }

        @Override
        public boolean deletePlatformIfVersionMatches(Long jobId, long expectedVersionNo) { throw new UnsupportedOperationException("test fixture does not support deletePlatformIfVersionMatches"); }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingInputTimedOut(java.time.Instant now, int limit) { throw new UnsupportedOperationException("test fixture does not support findWaitingInputTimedOut"); }
    }
}

package io.saasforge.fileparsing.application.scheduling;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.never;

class FileParseResourceCallsTest {
    private static final Instant NOW = Instant.parse("2026-10-27T10:00:00Z");
    private static FileParseResourceAdmission admission() {
        FileParseResourceAdmission result=mock(FileParseResourceAdmission.class);
        var ownerIds=new java.util.concurrent.atomic.AtomicLong(9000);
        when(result.tryAcquireOwner(any(),org.mockito.ArgumentMatchers.anyInt(),org.mockito.ArgumentMatchers.anyLong(),any()))
                .thenAnswer(call -> new FileParseResourcePermit(ownerIds.incrementAndGet(),9002L,call.getArgument(0),"owner-token",call.getArgument(3),NOW.plusSeconds(600)));
        return result;
    }
    private static FileParseExecutionDeadline deadline(FileParseRequestSnapshot request) {
        var deadline = mock(FileParseExecutionDeadline.class);
        var job = mock(AsyncJob.class);
        when(job.timeoutAt()).thenAnswer(ignored -> request.createdAt().plus(Duration.ofMinutes(15)));
        when(job.attempts()).thenReturn(1);
        when(deadline.requireJob(request)).thenReturn(job);
        return deadline;
    }

    @Test void anAlreadyAdmittedNativeBodyUsesTheSharedVirtualLaneAndItsFixedTimeoutWithoutReacquiringQuota() throws Exception {
        var admission=mock(FileParseResourceAdmission.class);var requests=mock(FileParseRequestRepository.class);
        var stopped=new CountDownLatch(1);var interrupted=new java.util.concurrent.atomic.AtomicBoolean();
        try(var calls=new FileParseResourceCalls(admission,requests,new FileParsingProperties(),Clock.fixed(NOW,ZoneOffset.UTC),List.of())) {
            assertThatThrownBy(() -> calls.executeAdmitted(NOW.plusMillis(100),() -> {
                assertThat(Thread.currentThread().isVirtual()).isTrue();
                try {new CountDownLatch(1).await();return "unreachable";}
                catch(InterruptedException cancelled) {interrupted.set(true);Thread.currentThread().interrupt();return "late";}
                finally {stopped.countDown();}
            })).isInstanceOf(FileParseStageExecutionException.class).hasMessage("FILE_PARSE_RESOURCE_CALL_TIMEOUT");
            assertThat(stopped.await(2,java.util.concurrent.TimeUnit.SECONDS)).isTrue();assertThat(interrupted).isTrue();
            verifyNoInteractions(admission,requests);
        }
    }

    @Test void renewedNativeDeadlineAllowsOldRequestToDispatch() {
        var requests = mock(FileParseRequestRepository.class);
        var request = mock(FileParseRequestSnapshot.class);
        when(requests.findSnapshotById(7L, 10L, 100L)).thenReturn(Optional.of(request));
        when(request.status()).thenReturn(FileParseRequestStatus.PROCESSING);
        when(request.createdAt()).thenReturn(NOW.minus(Duration.ofDays(1)));
        when(request.asyncJobId()).thenReturn(200L);
        var deadline = mock(FileParseExecutionDeadline.class);
        var job = mock(AsyncJob.class);
        when(job.timeoutAt()).thenReturn(NOW.plusSeconds(30));
        when(job.attempts()).thenReturn(1);
        when(deadline.requireJob(request)).thenReturn(job);
        var admission = admission();
        when(admission.tryAcquire(any(), any(), any())).thenAnswer(call -> new FileParseResourcePermit(
                1L, 2L, call.getArgument(0), "token", call.getArgument(2), NOW.plusSeconds(60)));
        var dispatched = new AtomicInteger();
        try (var calls = new FileParseResourceCalls(admission, requests, new FileParsingProperties(),
                Clock.fixed(NOW, ZoneOffset.UTC), List.of()).withExecutionDeadline(deadline)) {
            assertThat(calls.execute(7L, 10L, 100L, "ocr:renewed", "ocr", "actual", "default", Duration.ofSeconds(1),
                    () -> { dispatched.incrementAndGet(); return "confirmed"; })).isEqualTo("confirmed");
        }
        assertThat(dispatched).hasValue(1);
    }
    @Test void cancelledAndExpiredRequestsCannotAcquireOrDispatchAndWaitingDoesNotDispatch() {
        var requests = mock(FileParseRequestRepository.class);
        var request = mock(FileParseRequestSnapshot.class);
        when(requests.findSnapshotById(7L, 10L, 100L)).thenReturn(Optional.of(request));
        var admission = admission();
        var dispatched = new AtomicInteger();
        try (var calls = new FileParseResourceCalls(admission, requests, new FileParsingProperties(), Clock.fixed(NOW,ZoneOffset.UTC),List.of()).withExecutionDeadline(deadline(request))) {
            when(request.status()).thenReturn(FileParseRequestStatus.CANCELLED);
            assertThatThrownBy(() -> call(calls,dispatched)).isInstanceOf(FileParseStageExecutionException.class).hasMessageContaining("INACTIVE");
            when(request.status()).thenReturn(FileParseRequestStatus.PROCESSING);
            when(request.createdAt()).thenReturn(NOW.minus(Duration.ofDays(1)));
            assertThatThrownBy(() -> call(calls,dispatched)).isInstanceOf(FileParseStageExecutionException.class).hasMessageContaining("EXPIRED");
            verifyNoInteractions(admission);
            when(request.createdAt()).thenReturn(NOW);
            when(request.asyncJobId()).thenReturn(200L);
            when(admission.tryAcquire(any(),any(),any())).thenThrow(new FileParseResourceWait(NOW.plusSeconds(2)));
            assertThatThrownBy(() -> call(calls,dispatched)).isInstanceOf(FileParseResourceWait.class);
            assertThat(dispatched).hasValue(0);
        }
    }
    @Test void timedOutProviderRetainsOccupancyAndFixedRequestDeadlineCapsCalls() {
        var requests = mock(FileParseRequestRepository.class);
        var request = mock(FileParseRequestSnapshot.class);
        when(requests.findSnapshotById(7L,10L,100L)).thenReturn(Optional.of(request));
        when(request.status()).thenReturn(FileParseRequestStatus.PROCESSING);
        var properties = new FileParsingProperties();
        when(request.createdAt()).thenReturn(NOW.minus(properties.getRequestTimeout()).plusMillis(40));
        when(request.asyncJobId()).thenReturn(200L);
        var admission = admission();
        when(admission.tryAcquire(any(),any(),any())).thenAnswer(invocation -> {
            assertThat((Instant) invocation.getArgument(2)).isEqualTo(NOW.plusMillis(40));
            return new FileParseResourcePermit(1L,2L,invocation.getArgument(0),"token",NOW.plusMillis(40),NOW.plusSeconds(31));
        });
        try (var calls = new FileParseResourceCalls(admission,requests,properties,Clock.fixed(NOW,ZoneOffset.UTC),List.of()).withExecutionDeadline(deadline(request))) {
            assertThatThrownBy(() -> calls.execute(7L,10L,100L,"ocr:call","ocr","actual","profile",Duration.ofSeconds(30),() -> {
                try { new CountDownLatch(1).await(); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                return "late";
            })).isInstanceOf(FileParseStageExecutionException.class).hasMessageContaining("TIMEOUT");
            verify(admission,never()).release(org.mockito.ArgumentMatchers.argThat(value -> value.leaseId()<9001L),anyBoolean());
        }
    }
    @Test void providerFailureReturnedAsAResultRetainsConservativeOccupancy() {
        var requests=mock(FileParseRequestRepository.class); var request=mock(FileParseRequestSnapshot.class);
        when(requests.findSnapshotById(7L,10L,100L)).thenReturn(Optional.of(request));
        when(request.status()).thenReturn(FileParseRequestStatus.PROCESSING);
        when(request.createdAt()).thenReturn(NOW); when(request.asyncJobId()).thenReturn(200L);
        var admission=admission();
        var permit=new FileParseResourcePermit(1L,2L,new FileParseResourceContext(7L,10L,100L,200L,"ai:call"),"token",NOW.plusSeconds(10),NOW.plusSeconds(40));
        when(admission.tryAcquire(any(),any(),any())).thenReturn(permit);
        try(var calls=new FileParseResourceCalls(admission,requests,new FileParsingProperties(),Clock.fixed(NOW,ZoneOffset.UTC),List.of()).withExecutionDeadline(deadline(request))) {
            assertThat(calls.execute(7L,10L,100L,"ai:call","ai","provider","profile",Duration.ofSeconds(10),() -> "PROVIDER_TIMEOUT",result -> false))
                    .isEqualTo("PROVIDER_TIMEOUT");
            verify(admission).release(permit,false);
        }
    }

    @Test void releasePersistenceFailureCannotDiscardAConfirmedProviderResult() {
        var requests=mock(FileParseRequestRepository.class); var request=mock(FileParseRequestSnapshot.class);
        when(requests.findSnapshotById(7L,10L,100L)).thenReturn(Optional.of(request));
        when(request.status()).thenReturn(FileParseRequestStatus.PROCESSING); when(request.createdAt()).thenReturn(NOW); when(request.asyncJobId()).thenReturn(200L);
        var admission=admission();
        when(admission.tryAcquire(any(),any(),any())).thenReturn(new FileParseResourcePermit(1L,2L,new FileParseResourceContext(7L,10L,100L,200L,"ocr:call"),"token",NOW.plusSeconds(10),NOW.plusSeconds(40)));
        when(admission.release(any(),anyBoolean())).thenThrow(new IllegalStateException("coordination database unavailable"));
        try(var calls=new FileParseResourceCalls(admission,requests,new FileParsingProperties(),Clock.fixed(NOW,ZoneOffset.UTC),List.of()).withExecutionDeadline(deadline(request))) {
            assertThat(calls.execute(7L,10L,100L,"ocr:call","ocr","provider","profile",Duration.ofSeconds(10),() -> "confirmed-result"))
                    .isEqualTo("confirmed-result");
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void completedOcrFailureReleasesOccupancyAndCommitsOnlyTheRetryableDisposition(boolean retryable) {
        try (var fixture = resourceFixture()) {
            var failure = new io.saasforge.ocr.application.OcrCapabilityException("OCR_PROVIDER_UNAVAILABLE", "completed HTTP response", retryable, true);
            var dispatched = new AtomicInteger();
            assertThatThrownBy(() -> fixture.calls().execute(7L, 10L, 100L, "ocr:call", "ocr", "provider", "profile", Duration.ofSeconds(60), () -> {
                dispatched.incrementAndGet();
                throw failure;
            })).isSameAs(failure);
            verify(fixture.admission(), org.mockito.Mockito.times(retryable ? 1 : 2)).release(any(), org.mockito.ArgumentMatchers.eq(true));
            verify(fixture.admission(), org.mockito.Mockito.times(retryable ? 1 : 0)).confirmOcrRetryableFailure(any(), org.mockito.ArgumentMatchers.eq(1));
            assertThat(fixture.calls().execute(7L, 10L, 100L, "ocr:call", "ocr", "provider", "profile", Duration.ofSeconds(60), () -> {
                dispatched.incrementAndGet();
                return "next-explicit-attempt";
            })).isEqualTo("next-explicit-attempt");
            assertThat(dispatched).hasValue(2);
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void unknownOcrFailureKeepsOccupancyRegardlessOfRetryability(boolean retryable) {
        try (var fixture = resourceFixture()) {
            var failure = new io.saasforge.ocr.application.OcrCapabilityException("OCR_PROVIDER_UNAVAILABLE", "outcome unknown", retryable, false);
            var dispatched = new AtomicInteger();
            assertThatThrownBy(() -> fixture.calls().execute(7L, 10L, 100L, "ocr:call", "ocr", "provider", "profile", Duration.ofSeconds(60), () -> {
                dispatched.incrementAndGet();
                throw failure;
            })).isSameAs(failure);
            assertThatThrownBy(() -> fixture.calls().execute(7L, 10L, 100L, "ocr:call", "ocr", "provider", "profile", Duration.ofSeconds(60), dispatched::incrementAndGet))
                    .isInstanceOf(FileParseResourceWait.class);
            verify(fixture.admission(), never()).release(org.mockito.ArgumentMatchers.argThat(value -> value.leaseId()<9001L), anyBoolean());
            assertThat(dispatched).hasValue(1);
        }
    }

    @Test
    void knownOcrExceptionDoesNotClassifyAnotherResourceKindAsCompleted() {
        try (var fixture = resourceFixture()) {
            var failure = new io.saasforge.ocr.application.OcrCapabilityException("OCR_PROVIDER_UNAVAILABLE", "wrong resource contract", true, true);
            assertThatThrownBy(() -> fixture.calls().execute(7L, 10L, 100L, "ai:call", "ai", "provider", "profile", Duration.ofSeconds(60), () -> { throw failure; }))
                    .isSameAs(failure);
            verify(fixture.admission(), never()).release(org.mockito.ArgumentMatchers.argThat(value -> value.leaseId()<9001L), anyBoolean());
        }
    }

    @Test
    void knownFailureAfterCallerTimeoutStillCannotReleaseTheFixedLease() throws Exception {
        var allowLateReturn = new CountDownLatch(1);
        var completed = new CountDownLatch(1);
        var worker = new java.util.concurrent.atomic.AtomicReference<Thread>();
        try (var fixture = resourceFixture()) {
            try {
                assertThatThrownBy(() -> fixture.calls().execute(7L, 10L, 100L, "ocr:call", "ocr", "provider", "profile", Duration.ofMillis(80), () -> {
                    worker.set(Thread.currentThread());
                    while (allowLateReturn.getCount() != 0) {
                        try { allowLateReturn.await(); }
                        catch (InterruptedException ignored) { /* The remote effect can outlive local interruption. */ }
                    }
                    completed.countDown();
                    throw new io.saasforge.ocr.application.OcrCapabilityException("OCR_PROVIDER_UNAVAILABLE", "late completed response", true, true);
                })).isInstanceOf(FileParseStageExecutionException.class).hasMessageContaining("TIMEOUT");
            } finally {
                allowLateReturn.countDown();
            }
            assertThat(completed.await(2, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            worker.get().join(2000);
            assertThat(worker.get().isAlive()).isFalse();
            verify(fixture.admission(), never()).release(org.mockito.ArgumentMatchers.argThat(value -> value.leaseId()<9001L), anyBoolean());
        }
    }

    @Test
    void releaseFailurePreservesTheOriginalConfirmedOcrFailure() {
        try (var fixture = resourceFixture()) {
            var failure = new io.saasforge.ocr.application.OcrCapabilityException("OCR_PROVIDER_UNAVAILABLE", "completed response", true, true);
            when(fixture.admission().confirmOcrRetryableFailure(any(), org.mockito.ArgumentMatchers.eq(1))).thenThrow(new IllegalStateException("coordination unavailable"));
            assertThatThrownBy(() -> fixture.calls().execute(7L, 10L, 100L, "ocr:call", "ocr", "provider", "profile", Duration.ofSeconds(60), () -> { throw failure; }))
                    .isSameAs(failure);
            verify(fixture.admission()).confirmOcrRetryableFailure(any(), org.mockito.ArgumentMatchers.eq(1));
            verify(fixture.admission()).release(any(), org.mockito.ArgumentMatchers.eq(true));
        }
    }

    @Test void aPreDispatchFenceFailureReleasesBothUnexecutedPermits() {
        try(var fixture=resourceFixture()) {
            var failure=new IllegalStateException("controlled dispatch fence failure");
            org.mockito.Mockito.doThrow(failure).when(fixture.admission()).markOcrDispatched(any());
            var calls=new AtomicInteger();
            assertThatThrownBy(() -> fixture.calls().execute(7L,10L,100L,"ocr:call","ocr","provider","profile",Duration.ofSeconds(60),calls::incrementAndGet)).isSameAs(failure);
            assertThat(calls).hasValue(0);
            verify(fixture.admission(),org.mockito.Mockito.times(2)).release(any(),org.mockito.ArgumentMatchers.eq(true));
        }
    }

    private static ResourceFixture resourceFixture() {
        var requests = mock(FileParseRequestRepository.class);
        var request = mock(FileParseRequestSnapshot.class);
        when(requests.findSnapshotById(7L, 10L, 100L)).thenReturn(Optional.of(request));
        when(request.status()).thenReturn(FileParseRequestStatus.PROCESSING);
        when(request.createdAt()).thenReturn(NOW);
        when(request.asyncJobId()).thenReturn(200L);
        var admission = admission();
        var occupied = new java.util.concurrent.atomic.AtomicBoolean();
        when(admission.tryAcquire(any(), any(), any())).thenAnswer(call -> {
            if (!occupied.compareAndSet(false, true)) throw new FileParseResourceWait(NOW.plusSeconds(90));
            Instant deadline = call.getArgument(2);
            return new FileParseResourcePermit(1L, 2L, call.getArgument(0), "token", deadline, deadline.plusSeconds(30));
        });
        when(admission.release(any(), anyBoolean())).thenAnswer(call -> {
            if (!Boolean.TRUE.equals(call.getArgument(1))) return false;
            FileParseResourcePermit permit=call.getArgument(0);
            return permit.leaseId()>=9001L || occupied.compareAndSet(true, false);
        });
        when(admission.confirmOcrRetryableFailure(any(), org.mockito.ArgumentMatchers.eq(1)))
                .thenAnswer(call -> occupied.compareAndSet(true, false));
        return new ResourceFixture(new FileParseResourceCalls(admission, requests, new FileParsingProperties(), Clock.fixed(NOW, ZoneOffset.UTC), List.of()).withExecutionDeadline(deadline(request)), admission);
    }

    private record ResourceFixture(FileParseResourceCalls calls, FileParseResourceAdmission admission) implements AutoCloseable {
        @Override public void close() { calls.close(); }
    }

    private static Integer call(FileParseResourceCalls calls,AtomicInteger dispatched) {
        return calls.execute(7L,10L,100L,"ocr:call","ocr","actual","profile",Duration.ofSeconds(30),dispatched::incrementAndGet);
    }
}

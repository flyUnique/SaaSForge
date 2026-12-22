package io.saasforge.fileparsing.application.scheduling;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.fileparsing.adapter.concurrency.FileParseExecutionLane;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService;
import org.junit.jupiter.api.Test;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;

class FileParseExecutionLaneTest {
    @Test
    void saturatedHeavyNeverClaimsRejectedJobAndLightRetainsCapacity() throws Exception {
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var lightDone = new CountDownLatch(1);
        var rejectedClaims = new AtomicInteger();
        try (var heavy = new FileParseExecutionLane(FileParseWorkload.HEAVY, 1);
             var light = new FileParseExecutionLane(FileParseWorkload.LIGHT, 1)) {
            assertThat(heavy.tryExecute(job(1, Map.of()), () -> {
                started.countDown();
                try { release.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            })).isTrue();
            assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(heavy.tryExecute(job(2, Map.of()), rejectedClaims::incrementAndGet)).isFalse();
            assertThat(heavy.tryExecute(job(1, Map.of()), rejectedClaims::incrementAndGet)).isFalse();
            assertThat(light.tryExecute(job(3, FileParseWorkload.lightMetadata(10)), lightDone::countDown)).isTrue();
            assertThat(lightDone.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(rejectedClaims).hasValue(0);
            release.countDown();
        } finally { release.countDown(); }
    }

    @Test
    void unknownOrForgedClassificationIsConservativelyHeavyAndOnlyPipelineJobsMatch() {
        assertThat(FileParseWorkload.from(Map.of())).isEqualTo(FileParseWorkload.HEAVY);
        assertThat(FileParseWorkload.from(Map.of("workload", "LIGHT"))).isEqualTo(FileParseWorkload.HEAVY);
        try (var light = new FileParseExecutionLane(FileParseWorkload.LIGHT, 1);
             var heavy = new FileParseExecutionLane(FileParseWorkload.HEAVY, 1)) {
            assertThat(light.supports(job(1, Map.of()))).isFalse();
            assertThat(heavy.supports(job(1, Map.of()))).isTrue();
            var foreign = AsyncJob.create(new SubmitAsyncJobCommand(1L, 2L, "other.job", "test", "1", Map.of(),
                    2, null, AsyncJobTriggerMode.SCHEDULED, 0, Duration.ofMinutes(1)),
                    5L, AsyncJobRequester.system(), null, Instant.EPOCH);
            assertThat(heavy.supports(foreign)).isFalse();
        }
    }

    @Test void onlyTrustedBoundedTextCanBeLightAndImagePixelsRemainUnknown() {
        var input = org.mockito.Mockito.mock(io.saasforge.fileparsing.core.workspace.FileParseInputItem.class);
        org.mockito.Mockito.when(input.sizeBytes()).thenReturn(100L);
        org.mockito.Mockito.when(input.contentType()).thenReturn("image/png");
        assertThat(FileParseWorkload.from(FileParseWorkload.metadata(java.util.List.of(input), 1000))).isEqualTo(FileParseWorkload.HEAVY);
        org.mockito.Mockito.when(input.contentType()).thenReturn("text/csv");
        assertThat(FileParseWorkload.from(FileParseWorkload.metadata(java.util.List.of(input), 1000))).isEqualTo(FileParseWorkload.LIGHT);
        assertThat(FileParseWorkload.from(FileParseWorkload.metadata(java.util.List.of(input), 50))).isEqualTo(FileParseWorkload.HEAVY);
        org.mockito.Mockito.when(input.sizeBytes()).thenReturn(0L);
        assertThat(FileParseWorkload.from(FileParseWorkload.metadata(java.util.List.of(input), 1000))).isEqualTo(FileParseWorkload.HEAVY);
    }

    @Test void debugJobsUseTheSameHeavyLaneCapacity() {
        var debug=AsyncJob.create(new SubmitAsyncJobCommand(1L,2L,"file-parsing.debug","FILE_PARSE_DEBUG_RUN","44",Map.of(),
                3,null,AsyncJobTriggerMode.SCHEDULED,0,Duration.ofMinutes(30)),45L,AsyncJobRequester.system(),null,Instant.EPOCH);
        try(var lane=new FileParseExecutionLane(FileParseWorkload.HEAVY,1)) { assertThat(lane.supports(debug)).isTrue(); }
    }
    @Test void standaloneToolDebugSharesTheExistingHeavyLaneAndCannotUseLightCapacity() throws Exception {
        var debug = AsyncJob.create(new SubmitAsyncJobCommand(1L, 2L, "file-parsing.tool-debug", "FILE_PARSE_TOOL_DEBUG_RUN", "44",
                Map.of("workloadClass", "HEAVY"), 3, null, AsyncJobTriggerMode.SCHEDULED, 0, Duration.ofMinutes(5)),
                45L, AsyncJobRequester.system(), null, Instant.EPOCH);
        var completed = new CountDownLatch(1);
        try (var heavy = new FileParseExecutionLane(FileParseWorkload.HEAVY, 1);
             var light = new FileParseExecutionLane(FileParseWorkload.LIGHT, 1)) {
            assertThat(heavy.supports(debug)).isTrue();
            assertThat(light.supports(debug)).isFalse();
            assertThat(heavy.tryExecute(debug, completed::countDown)).isTrue();
            assertThat(completed.await(2, TimeUnit.SECONDS)).isTrue();
        }
    }
    private static AsyncJob job(long id, Map<String, Object> payload) {
        return AsyncJob.create(new SubmitAsyncJobCommand(1L, 2L, FileParseRequestSubmissionService.JOB_TYPE,
                "test", "1", payload, 2, null, AsyncJobTriggerMode.SCHEDULED, 0, Duration.ofMinutes(1)),
                id, AsyncJobRequester.system(), null, Instant.EPOCH);
    }
}

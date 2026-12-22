package io.saasforge.fileparsing.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.fileparsing.application.operation.FileParseLifecycleService;
import io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class FileParseAsyncJobLifecycleHookTest {

    private static final Instant NOW = Instant.parse("2026-08-23T12:00:00Z");

    @Test
    void delegatesFileParseTerminalTransitionsToLifecycleService() {
        FileParseLifecycleService lifecycle = mock(FileParseLifecycleService.class);
        FileParseAsyncJobLifecycleHook hook = new FileParseAsyncJobLifecycleHook(lifecycle);
        AsyncJob failed = job(FileParseRequestSubmissionService.JOB_TYPE, AsyncJobStatus.FAILED);
        AsyncJob cancelled = job(FileParseRequestSubmissionService.JOB_TYPE, AsyncJobStatus.CANCELLED);

        hook.onFailed(failed);
        hook.onCancelled(cancelled);

        verify(lifecycle).onJobFailed(failed);
        verify(lifecycle).onJobCancelled(cancelled);
    }

    @Test
    void ignoresOtherJobTypes() {
        FileParseLifecycleService lifecycle = mock(FileParseLifecycleService.class);
        FileParseAsyncJobLifecycleHook hook = new FileParseAsyncJobLifecycleHook(lifecycle);
        AsyncJob other = job("other-job", AsyncJobStatus.FAILED);

        hook.onFailed(other);
        hook.onCancelled(other);

        verify(lifecycle, never()).onJobFailed(other);
        verify(lifecycle, never()).onJobCancelled(other);
    }

    private static AsyncJob job(String jobType, AsyncJobStatus status) {
        return AsyncJob.rehydrate(
                7L, 11L, 9001L, new AsyncJobRequester(PrincipalType.SYS_USER, 1L), jobType,
                "FILE_PARSE_DEMO_BATCH", "debug-1", Map.of("requestId", "301"), 3,
                "idem-1", AsyncJobTriggerMode.THREAD, 0, NOW.plusSeconds(300), "trace-1",
                NOW.minusSeconds(30), List.of(), status, 3, 0, "", Map.of(), "failed", NOW,
                NOW.minusSeconds(20), NOW, NOW, 3L
        );
    }
}

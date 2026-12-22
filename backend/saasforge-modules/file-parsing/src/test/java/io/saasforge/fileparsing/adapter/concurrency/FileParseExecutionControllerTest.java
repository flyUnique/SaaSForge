package io.saasforge.fileparsing.adapter.concurrency;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.fileparsing.adapter.asynctask.FileParseRemoteStageDispatchAsyncJobHandler;
import io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService;
import io.saasforge.fileparsing.config.FileParsingProperties;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class FileParseExecutionControllerTest {
    @Test void flowNodeJobsUseTheExistingVirtualExecutionLane() throws Exception {
        try (var controller=new FileParseExecutionController(new FileParsingProperties.Execution())) {
            var executed=new java.util.concurrent.CountDownLatch(1);
            var virtual=new java.util.concurrent.atomic.AtomicBoolean();
            assertThat(controller.tryExecute(job(1L,199L,io.saasforge.fileparsing.adapter.asynctask.FileParseFlowNodeAsyncJobHandler.JOB_TYPE),() -> {
                virtual.set(Thread.currentThread().isVirtual());executed.countDown();
            })).isTrue();
            assertThat(executed.await(2,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            assertThat(virtual).isTrue();
        }
    }

    @Test
    void runsFileParsingJobsOnVirtualThreadsWithinGlobalAndTenantLimits() throws Exception {
        FileParsingProperties.Execution settings = settings(2, 1);
        try (FileParseExecutionController controller = new FileParseExecutionController(settings)) {
            CountDownLatch started = new CountDownLatch(2);
            CountDownLatch release = new CountDownLatch(1);
            CountDownLatch completed = new CountDownLatch(2);
            AtomicBoolean virtual = new AtomicBoolean(true);
            AtomicReference<String> threadName = new AtomicReference<>();

            assertThat(controller.tryExecute(job(1L, 101L, FileParseRequestSubmissionService.JOB_TYPE), () -> {
                virtual.compareAndSet(true, Thread.currentThread().isVirtual());
                threadName.set(Thread.currentThread().getName());
                started.countDown();
                await(release);
                completed.countDown();
            })).isTrue();
            assertThat(controller.tryExecute(job(1L, 103L, FileParseRequestSubmissionService.JOB_TYPE), () -> {
            })).isFalse();
            assertThat(controller.tryExecute(job(1L, 101L, FileParseRequestSubmissionService.JOB_TYPE), () -> {
            })).isFalse();
            assertThat(controller.tryExecute(job(2L, 102L,
                    FileParseRemoteStageDispatchAsyncJobHandler.JOB_TYPE), () -> {
                virtual.compareAndSet(true, Thread.currentThread().isVirtual());
                started.countDown();
                await(release);
                completed.countDown();
            })).isTrue();

            assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(controller.tryExecute(job(3L, 104L, FileParseRequestSubmissionService.JOB_TYPE), () -> {
            })).isFalse();

            release.countDown();
            assertThat(completed.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(virtual).isTrue();
            assertThat(threadName.get()).startsWith("file-parse-test-");
        }
    }

    @Test
    void limitsAiCallsPerTenantWhileAllowingOtherTenants() throws Exception {
        FileParsingProperties.Execution settings = settings(4, 2);
        settings.setMaxConcurrentAiCalls(2);
        settings.setMaxConcurrentAiCallsPerTenant(1);
        BoundedFileParseWorkloadGuard guard = new BoundedFileParseWorkloadGuard(settings);
        {
            CountDownLatch firstEntered = new CountDownLatch(1);
            CountDownLatch otherTenantEntered = new CountDownLatch(1);
            CountDownLatch sameTenantEntered = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);

            Thread.ofVirtual().start(() -> guard.withAiPermit(1L, () -> {
                firstEntered.countDown();
                await(release);
                return null;
            }));
            assertThat(firstEntered.await(2, TimeUnit.SECONDS)).isTrue();

            Thread.ofVirtual().start(() -> guard.withAiPermit(1L, () -> {
                sameTenantEntered.countDown();
                return null;
            }));
            Thread.ofVirtual().start(() -> guard.withAiPermit(2L, () -> {
                otherTenantEntered.countDown();
                await(release);
                return null;
            }));

            assertThat(otherTenantEntered.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(sameTenantEntered.await(150, TimeUnit.MILLISECONDS)).isFalse();
            release.countDown();
            assertThat(sameTenantEntered.await(2, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void leavesUnrelatedJobsOnTheDefaultAsyncTaskLane() {
        FileParsingProperties.Execution settings = settings(2, 1);
        try (FileParseExecutionController controller = new FileParseExecutionController(settings)) {
            assertThat(controller.supports(job(1L, 101L, "report.export"))).isFalse();
        }
        settings.setVirtualThreadsEnabled(false);
        try (FileParseExecutionController controller = new FileParseExecutionController(settings)) {
            assertThat(controller.supports(job(1L, 102L, FileParseRequestSubmissionService.JOB_TYPE))).isFalse();
        }
    }

    @Test
    void shutdownDrainsAnAcceptedJobBeforeClosingTheVirtualThreadExecutor() throws Exception {
        FileParseExecutionController controller = new FileParseExecutionController(settings(1, 1));
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch completed = new CountDownLatch(1);
        CountDownLatch closed = new CountDownLatch(1);
        AtomicBoolean interrupted = new AtomicBoolean();
        assertThat(controller.tryExecute(job(1L, 106L, FileParseRequestSubmissionService.JOB_TYPE), () -> {
            started.countDown();
            try {
                release.await();
            } catch (InterruptedException exception) {
                interrupted.set(true);
                Thread.currentThread().interrupt();
            } finally {
                completed.countDown();
            }
        })).isTrue();
        assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();

        Thread.ofPlatform().start(() -> {
            controller.close();
            closed.countDown();
        });

        assertThat(closed.await(150, TimeUnit.MILLISECONDS)).isFalse();
        assertThat(interrupted).isFalse();
        release.countDown();
        assertThat(completed.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(closed.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(interrupted).isFalse();
    }

    @Test
    void limitsPdfRenderingGloballyAndRejectsJobsAfterShutdown() throws Exception {
        FileParsingProperties.Execution settings = settings(2, 1);
        settings.setMaxConcurrentPdfRenders(1);
        BoundedFileParseWorkloadGuard guard = new BoundedFileParseWorkloadGuard(settings);
        {
            CountDownLatch firstEntered = new CountDownLatch(1);
            CountDownLatch secondEntered = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            Thread.ofVirtual().start(() -> guard.withPdfRenderPermit(() -> {
                firstEntered.countDown();
                await(release);
                return null;
            }));
            assertThat(firstEntered.await(2, TimeUnit.SECONDS)).isTrue();
            Thread.ofVirtual().start(() -> guard.withPdfRenderPermit(() -> {
                secondEntered.countDown();
                return null;
            }));

            assertThat(secondEntered.await(150, TimeUnit.MILLISECONDS)).isFalse();
            release.countDown();
            assertThat(secondEntered.await(2, TimeUnit.SECONDS)).isTrue();
        }

        FileParseExecutionController controller = new FileParseExecutionController(settings);
        controller.close();
        assertThat(controller.tryExecute(job(1L, 105L, FileParseRequestSubmissionService.JOB_TYPE), () -> { })).isFalse();
    }

    private static FileParsingProperties.Execution settings(int globalJobs, int tenantJobs) {
        FileParsingProperties.Execution settings = new FileParsingProperties.Execution();
        settings.setMaxConcurrentJobs(globalJobs);
        settings.setMaxConcurrentJobsPerTenant(tenantJobs);
        settings.setThreadNamePrefix("file-parse-test-");
        return settings;
    }

    private static AsyncJob job(Long tenantId, Long jobId, String jobType) {
        return AsyncJob.create(tenantId, 1L, jobId, jobType, "file-parse", jobId.toString(), Map.of(), 3, Instant.parse("2026-09-20T00:00:00Z"));
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError(exception);
        }
    }
}

package io.saasforge.fileparsing.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.port.AsyncJobHook;
import io.saasforge.fileparsing.application.operation.FileParseLifecycleService;
import io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService;

import java.util.Objects;

public class FileParseAsyncJobLifecycleHook implements AsyncJobHook {

    private final FileParseLifecycleService lifecycleService;

    public FileParseAsyncJobLifecycleHook(FileParseLifecycleService lifecycleService) {
        this.lifecycleService = Objects.requireNonNull(lifecycleService, "lifecycleService must not be null");
    }

    @Override
    public void onFailed(AsyncJob job) {
        if (isFileParseJob(job)) {
            lifecycleService.onJobFailed(job);
        }
    }

    @Override
    public void onCancelled(AsyncJob job) {
        if (isFileParseJob(job)) {
            lifecycleService.onJobCancelled(job);
        }
    }

    private static boolean isFileParseJob(AsyncJob job) {
        Objects.requireNonNull(job, "job must not be null");
        return FileParseRequestSubmissionService.JOB_TYPE.equals(job.jobType());
    }
}

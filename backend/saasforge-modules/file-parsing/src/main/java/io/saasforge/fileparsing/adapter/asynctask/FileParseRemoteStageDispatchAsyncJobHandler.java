package io.saasforge.fileparsing.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteStageDispatchJobPayload;
import io.saasforge.fileparsing.application.pipeline.FileParseStageDispatcher;

import java.util.Objects;

public class FileParseRemoteStageDispatchAsyncJobHandler implements AsyncJobHandler {

    public static final String JOB_TYPE = FileParseRemoteStageDispatchJobPayload.JOB_TYPE;

    private final FileParseStageDispatcher dispatcher;

    public FileParseRemoteStageDispatchAsyncJobHandler(FileParseStageDispatcher dispatcher) {
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher must not be null");
    }

    @Override
    public String jobType() {
        return JOB_TYPE;
    }

    @Override
    public AsyncJobResult handle(AsyncJob job) {
        Objects.requireNonNull(job, "job must not be null");
        try {
            var payload = FileParseRemoteStageDispatchJobPayload.from(job);
            var result = dispatcher.dispatchReceipt(job, payload);
            return AsyncJobResult.success(result.safeSummary());
        } catch (IllegalArgumentException exception) {
            return AsyncJobResult.permanentFailure(exception.getMessage());
        }
    }
}

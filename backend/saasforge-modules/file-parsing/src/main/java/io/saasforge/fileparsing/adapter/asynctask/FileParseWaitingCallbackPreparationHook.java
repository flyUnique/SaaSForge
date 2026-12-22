package io.saasforge.fileparsing.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobWaitingCallbackPreparation;
import io.saasforge.asynctask.core.AsyncJobWaitingCallbackPrepared;
import io.saasforge.asynctask.port.AsyncJobWaitingCallbackPreparationHook;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteStagePreparationService;
import io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService;

import java.time.Instant;
import java.util.Map;
import java.util.function.Consumer;
import java.util.Objects;

public class FileParseWaitingCallbackPreparationHook implements AsyncJobWaitingCallbackPreparationHook {

    private final FileParseRemoteStagePreparationService preparationService;

    public FileParseWaitingCallbackPreparationHook(FileParseRemoteStagePreparationService preparationService) {
        this.preparationService = Objects.requireNonNull(
                preparationService,
                "preparationService must not be null"
        );
    }

    @Override
    public String jobType() {
        return FileParseRequestSubmissionService.JOB_TYPE;
    }

    @Override
    public AsyncJobWaitingCallbackPrepared prepare(
            AsyncJob job,
            AsyncJobWaitingCallbackPreparation preparation,
            Instant now
    ) {
        return preparationService.prepare(job, preparation, now);
    }

    @Override
    public void validatePreparation(AsyncJobWaitingCallbackPreparation preparation, Consumer<Map<String, Object>> commonValidator) {
        commonValidator.accept(preparationService.validatePreparation(preparation));
    }

    @Override
    public void cancel(AsyncJob job, Instant now) {
        preparationService.cancel(job, now);
    }
}

package io.saasforge.fileparsing.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.fileparsing.application.pipeline.FileParsePipelineOrchestrator;
import io.saasforge.fileparsing.application.pipeline.FileParsePipelineResult;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteStageAwaitingCallback;
import io.saasforge.fileparsing.application.pipeline.FileParseStageFailedException;
import io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;

import java.util.Objects;

public class FileParseAsyncJobHandler implements AsyncJobHandler {

    private final FileParsePipelineOrchestrator orchestrator;

    public FileParseAsyncJobHandler(FileParsePipelineOrchestrator orchestrator) {
        this.orchestrator = Objects.requireNonNull(orchestrator, "orchestrator must not be null");
    }

    @Override
    public String jobType() {
        return FileParseRequestSubmissionService.JOB_TYPE;
    }

    @Override
    public AsyncJobResult handle(AsyncJob job) {
        try {
            FileParsePipelineResult result = orchestrator.run(job);
            if (result.requestStatus() == FileParseRequestStatus.WAITING_CONFIRMATION) {
                return AsyncJobResult.waitingForInput(
                        "waiting for file parse confirmation",
                        result.safeSummary()
                );
            }
            return AsyncJobResult.success(result.safeSummary());
        } catch (io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowPending pending) {
            if(pending.receiptId()==null)throw new IllegalStateException("FLOW_WAIT_NOT_PERSISTED");
            return AsyncJobResult.rescheduleAtPreservingRetryBudget(pending.nextRunAt(),java.util.Map.of("reason","FLOW_NODES","receiptId",pending.receiptId().toString(),"waitReason",pending.reason()));
        } catch (io.saasforge.fileparsing.application.pipeline.FileParsePipelineDeferred deferred) {
            return AsyncJobResult.rescheduleAtPreservingRetryBudget(deferred.nextRunAt(),
                    java.util.Map.of("reason", "RESOURCE_WAIT", "receiptId", deferred.receiptId().toString()));
        } catch (FileParseRemoteStageAwaitingCallback waiting) {
            return AsyncJobResult.waitingForPreparedCallback(
                    waiting.getMessage(),
                    waiting.resultPayload(),
                    waiting.preparation()
            );
        } catch (FileParseStageFailedException failure) {
            if (failure.retryable() && failure.retryAt() != null) {
                return AsyncJobResult.failureNotBefore(failure.getMessage(), failure.retryAt());
            }
            return failure.retryable()
                    ? AsyncJobResult.failure(failure.getMessage())
                    : AsyncJobResult.permanentFailure(failure.getMessage());
        }
    }
}

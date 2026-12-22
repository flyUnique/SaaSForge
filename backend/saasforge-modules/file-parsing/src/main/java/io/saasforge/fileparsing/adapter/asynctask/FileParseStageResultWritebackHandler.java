package io.saasforge.fileparsing.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResultWritebackProcessor;
import io.saasforge.asynctask.core.AsyncJobWritebackCommand;
import io.saasforge.asynctask.core.AsyncJobWritebackContext;
import io.saasforge.asynctask.core.AsyncJobWritebackDecision;
import io.saasforge.asynctask.port.AsyncJobResultWritebackHandler;
import io.saasforge.fileparsing.adapter.managedfunction.FileParseStageEnvelopeCodec;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteStageCompletionService;
import io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService;
import io.saasforge.fileparsing.core.stage.StageCompletion;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public class FileParseStageResultWritebackHandler implements AsyncJobResultWritebackHandler {

    private final FileParseRemoteStageCompletionService completionService;
    private final FileParseStageEnvelopeCodec codec;

    public FileParseStageResultWritebackHandler(
            FileParseRemoteStageCompletionService completionService,
            FileParseStageEnvelopeCodec codec
    ) {
        this.completionService = Objects.requireNonNull(completionService, "completionService must not be null");
        this.codec = Objects.requireNonNull(codec, "codec must not be null");
    }

    @Override
    public String jobType() {
        return FileParseRequestSubmissionService.JOB_TYPE;
    }

    @Override
    public String evidenceStepName(AsyncJobWritebackContext context) {
        return completionService.evidenceStepName(context);
    }

    @Override
    public boolean requiresExternalVerification(AsyncJobWritebackCommand command) {
        return command.rawResultPayload().get("completedArtifacts") instanceof List<?> artifacts && !artifacts.isEmpty();
    }

    @Override
    public Optional<String> findCommittedExternalDigest(AsyncJobWritebackContext context) {
        return completionService.findVerifiedCallbackDigest(context);
    }

    @Override
    public ExternalVerification prepareVerification(AsyncJob job, AsyncJobWritebackCommand command,
            AsyncJobResultWritebackProcessor.Preflight authority) {
        StageCompletion completion = codec.decodeCompletion(command.rawResultPayload());
        var preparation = completionService.prepareArtifacts(job, command, completion, authority);
        return () -> {
            var verified = completionService.verifyArtifacts(preparation);
            return (current, original, commit) -> completionService.completeVerified(current, original, completion, verified, commit);
        };
    }

    @Override
    public AsyncJobWritebackDecision handle(AsyncJob job, AsyncJobWritebackCommand command) {
        StageCompletion completion = codec.decodeCompletion(command.rawResultPayload());
        return completionService.complete(job, command, completion);
    }
}

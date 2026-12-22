package io.saasforge.asynctask.port;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobWritebackCommand;
import io.saasforge.asynctask.core.AsyncJobWritebackContext;
import io.saasforge.asynctask.core.AsyncJobWritebackDecision;

import java.util.Optional;

public interface AsyncJobResultWritebackHandler {

    String jobType();

    String evidenceStepName(AsyncJobWritebackContext context);

    AsyncJobWritebackDecision handle(AsyncJob job, AsyncJobWritebackCommand command);

    default boolean requiresExternalVerification(AsyncJobWritebackCommand command) {
        return false;
    }

    /** Durable owner evidence for an externally verified result, independent of mutable Job steps. */
    default Optional<String> findCommittedExternalDigest(AsyncJobWritebackContext context) {
        return Optional.empty();
    }

    /** Called with authenticated processor authority after current-job and duplicate checks. */
    default ExternalVerification prepareVerification(AsyncJob job, AsyncJobWritebackCommand command,
            io.saasforge.asynctask.core.AsyncJobResultWritebackProcessor.Preflight authority) {
        throw new UnsupportedOperationException("External result verification is unavailable");
    }

    interface ExternalVerification {
        VerifiedWriteback verify();
    }

    interface VerifiedWriteback {
        AsyncJobWritebackDecision complete(AsyncJob job, AsyncJobWritebackCommand command,
                io.saasforge.asynctask.core.AsyncJobResultWritebackProcessor.Commit authority);
    }
}

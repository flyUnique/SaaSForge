package io.saasforge.fileparsing.application.pipeline;

import io.saasforge.asynctask.core.AsyncJobResultWritebackProcessor;
import io.saasforge.asynctask.core.AsyncJobWritebackContext;
import io.saasforge.file.port.SystemFileStorageProof;
import io.saasforge.fileparsing.core.stage.CompletedArtifactRef;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;

import java.time.Instant;
import java.util.Locale;
import java.util.Set;

/** One verified preflight's exact output. Coordinates alone do not grant native use. */
public final class FileParseRemoteCallbackStorageProof implements SystemFileStorageProof {
    private final AsyncJobResultWritebackProcessor.Preflight authority;
    private final Callback callback;
    private final CompletedArtifactRef artifact;
    private final Slot slot;

    FileParseRemoteCallbackStorageProof(AsyncJobResultWritebackProcessor.Preflight authority,
            Callback callback, CompletedArtifactRef artifact, Slot slot) {
        this.authority = authority;
        this.callback = callback;
        this.artifact = artifact;
        this.slot = slot;
    }

    public Callback callback() { return callback; }
    public CompletedArtifactRef artifact() { return artifact; }
    public Slot slot() { return slot; }

    public void requireVerifying(AsyncJobResultWritebackProcessor issuer) {
        authority.requireVerifying(issuer, callback.context());
    }

    void requirePublishing(AsyncJobResultWritebackProcessor.Commit commit, AsyncJobResultWritebackProcessor issuer) {
        commit.requirePublishing(authority, issuer, callback.context());
    }

    public static final class Callback {
        private final AsyncJobWritebackContext context;
        private final Long receiptId;
        private final Long requestId;
        private final long requestGeneration;
        private final FileParseStageCode stageCode;
        private final int stageAttempt;
        private final String dispatchReference;
        private final Instant dispatchedAt;

        Callback(AsyncJobWritebackContext context, Long receiptId, Long requestId, long requestGeneration,
                FileParseStageCode stageCode, int stageAttempt, String dispatchReference, Instant dispatchedAt) {
            this.context = context;
            this.receiptId = receiptId;
            this.requestId = requestId;
            this.requestGeneration = requestGeneration;
            this.stageCode = stageCode;
            this.stageAttempt = stageAttempt;
            this.dispatchReference = dispatchReference;
            this.dispatchedAt = dispatchedAt;
        }

        public AsyncJobWritebackContext context() { return context; }
        public Long receiptId() { return receiptId; }
        public Long requestId() { return requestId; }
        public long requestGeneration() { return requestGeneration; }
        public FileParseStageCode stageCode() { return stageCode; }
        public int stageAttempt() { return stageAttempt; }
        public String dispatchReference() { return dispatchReference; }
        public Instant dispatchedAt() { return dispatchedAt; }

        public String reference() {
            return "file-parse-stage-completion:" + receiptId + ":" + stageAttempt;
        }

        public String purpose() {
            return "file-parse-stage-output-verify-" + stageCode.name().toLowerCase(Locale.ROOT).replace('_', '-');
        }
    }

    public record Slot(String slotCode, long maximumBytes, Instant originalExpiry, Set<String> allowedContentTypes) {
        public Slot {
            allowedContentTypes = Set.copyOf(allowedContentTypes);
        }
    }
}

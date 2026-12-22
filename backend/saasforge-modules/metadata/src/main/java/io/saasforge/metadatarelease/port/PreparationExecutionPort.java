package io.saasforge.metadatarelease.port;

import io.saasforge.metadatarelease.core.model.ReleaseAccess;

import java.util.Objects;

/** Exact live execution admission; locked checks join the coordinator's short transaction. */
public interface PreparationExecutionPort {
    void requireCurrent(Execution execution, boolean lock);

    record Execution(ReleaseAccess access,Long installationId,long planRevision,Long jobId,int attempt) {
        public Execution {
            Objects.requireNonNull(access,"access");
            if (installationId == null || installationId <= 0 || planRevision <= 0 || jobId == null || jobId <= 0 || attempt <= 0)
                throw new IllegalArgumentException("METADATA_RELEASE_EXECUTION_REFERENCE_INVALID");
        }
        public String reference() { return "async-job:"+jobId+":attempt:"+attempt; }
    }
}

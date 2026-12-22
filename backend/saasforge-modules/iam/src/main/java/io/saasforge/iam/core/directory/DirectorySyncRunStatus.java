package io.saasforge.iam.core.directory;

public enum DirectorySyncRunStatus {
    QUEUED, RUNNING, COMPLETED, COMPLETED_WITH_ISSUES, FAILED;
    public boolean terminal() { return this == COMPLETED || this == COMPLETED_WITH_ISSUES || this == FAILED; }
}

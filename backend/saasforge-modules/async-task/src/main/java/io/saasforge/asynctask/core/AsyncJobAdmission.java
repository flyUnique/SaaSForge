package io.saasforge.asynctask.core;

import io.saasforge.security.SecurityContext;
import java.util.Objects;

/** Only the owning service creates this capability, immediately after inserting a new task. */
public final class AsyncJobAdmission {
    private final AsyncJob job;
    private final SecurityContext authorization;
    AsyncJobAdmission(AsyncJob job,SecurityContext authorization) {
        this.job=Objects.requireNonNull(job);this.authorization=authorization;
    }
    public AsyncJob job() { return job; }
    public SecurityContext authorization() { return authorization; }
    @Override public String toString() { return "AsyncJobAdmission[jobId="+job.jobId()+"]"; }
}

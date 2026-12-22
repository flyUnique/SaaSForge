package io.saasforge.app.im.provider;

import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.asynctask.port.AsyncJobReconciliationContributor;
import io.saasforge.im.core.ImScope;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;

final class ImProviderAttachmentJobs implements AsyncJobHandler, AsyncJobReconciliationContributor {
    private static final ImProviderJobScheduler.Kind KIND = ImProviderJobScheduler.Kind.IM_PROVIDER_ATTACHMENT;

    private final ImProviderAttachmentInbox inbox;
    private final ImProviderRuntime runtime;
    private final ImProviderJobScheduler jobs;
    private final ImApplicationPolicy policy;
    private final Clock clock;
    private long recoveryCursor;

    ImProviderAttachmentJobs(ImProviderAttachmentInbox inbox, ImProviderRuntime runtime,
            ImProviderJobScheduler jobs, ImApplicationPolicy policy, Clock clock) {
        this.inbox = inbox;
        this.runtime = runtime;
        this.jobs = jobs;
        this.policy = policy;
        this.clock = clock;
    }

    @Override public String jobType() { return KIND.name(); }

    @Override public AsyncJobResult handle(AsyncJob job) {
        Long id;
        try {
            id = ImProviderJobScheduler.reference(KIND, job);
        } catch (IllegalArgumentException invalid) {
            return AsyncJobResult.permanentFailure("IM_PROVIDER_ATTACHMENT_JOB_INVALID");
        }
        if (!jobs.current(job)) { return AsyncJobResult.permanentFailure("IM_PROVIDER_ATTACHMENT_JOB_STALE"); }

        var scope = new ImScope(job.tenantId(), job.sourceAppId());
        Instant now = clock.instant();
        if (!policy.isOperationalScope(scope)) { return AsyncJobResult.rescheduleAt(now.plusSeconds(15), Map.of()); }
        Instant next = inbox.pendingAt(scope, id);
        if (next == null) { return AsyncJobResult.success(Map.of()); }
        if (!next.isAfter(now)) {
            var work = inbox.claim(scope, id, now);
            next = work == null ? now.plusSeconds(1) : runtime.processAttachment(work, () -> jobs.current(job));
        }
        return next == null ? AsyncJobResult.success(Map.of()) : AsyncJobResult.rescheduleAt(next, Map.of());
    }

    @Override public synchronized void reconcile(int limit) {
        if (limit <= 0) { return; }
        var pendingRows = inbox.recoveryCandidates(clock.instant(), recoveryCursor, limit);
        recoveryCursor = pendingRows.size() < limit ? 0 : pendingRows.getLast().id();
        for (var pending : pendingRows) {
            if (!policy.isOperationalScope(pending.scope())) { continue; }
            if (!jobs.ensure(KIND, pending.scope(), pending.id(), pending.readyAt())) {
                var work = inbox.claim(pending.scope(), pending.id(), clock.instant());
                if (work != null) { inbox.finish(work, clock.instant(), "IM_PROVIDER_ATTACHMENT_CANCELLED", false); }
            }
        }
    }
}

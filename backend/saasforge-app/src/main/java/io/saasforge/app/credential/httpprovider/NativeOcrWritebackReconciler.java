package io.saasforge.app.credential.httpprovider;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.port.AsyncJobReconciliationContributor;
import io.saasforge.asynctask.port.AsyncJobRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicLong;

@Component
final class NativeOcrWritebackReconciler implements AsyncJobReconciliationContributor {
    private static final Duration PUBLICATION_GRACE = Duration.ofSeconds(30);
    private final JdbcTemplate jdbc;
    private final AsyncJobRepository jobs;
    private final AsyncJobControlService control;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final NativeOcrWorkerLease workerLease;
    private final AtomicLong recoveryCursor = new AtomicLong();

    NativeOcrWritebackReconciler(JdbcTemplate jdbc, AsyncJobRepository jobs, AsyncJobControlService control,
            PlatformTransactionManager transactionManager, Clock clock, NativeOcrWorkerLease workerLease) {
        this.jdbc = jdbc;
        this.jobs = jobs;
        this.control = control;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.workerLease = workerLease;
    }

    @Override public void reconcile(int limit) {
        if (limit < 1) return;
        int batch = Math.min(limit, 100);
        var now = clock.instant();
        var cutoff = Timestamp.from(now.minus(PUBLICATION_GRACE));
        var current = Timestamp.from(now);
        var outcomes = transactions.execute(status -> {
            var candidates = jdbc.query("""
                    select j.tenant_id,j.source_app_id,j.job_id,j.attempts from async_job j
                    where j.execution_scope='APP' and j.status='RUNNING'
                      -- Claiming a new attempt refreshes updated_at, while started_at records the first execution.
                      and j.updated_at<=? and (
                        (""" + NativeOcrWritebackEligibility.RETURNED_EVIDENCE + """
                        ) or (j.created_at+interval '5 minutes'<=? and
                        """ + NativeOcrWritebackEligibility.HISTORICAL_STANDALONE_PIN + """
                        ))
                    order by (j.job_id<=?),j.job_id limit ? for update of j skip locked
                    """, (row,index) -> new Candidate(row.getLong(1),row.getLong(2),row.getLong(3),row.getInt(4)),
                    cutoff,cutoff,cutoff,cutoff,current,recoveryCursor.get(),batch);
            if (!candidates.isEmpty()) recoveryCursor.set(candidates.getLast().jobId());
            var changed = new ArrayList<AsyncJob>();
            for (var candidate : candidates) {
                if (workerLease.acquireForReconciliation(candidate.tenantId(),candidate.appId(),candidate.jobId(),candidate.attempt())) {
                    jobs.findByIdForUpdate(candidate.tenantId(),candidate.appId(),candidate.jobId())
                            .filter(job -> control.requeueInterruptedExecution(job,job.createdAt().plus(Duration.ofMinutes(5))))
                            .ifPresent(changed::add);
                }
            }
            return changed;
        });
        outcomes.forEach(control::dispatchInterruptedExecutionOutcome);
        jdbc.update("""
                delete from ocr_native_provider_result r using (
                    select s.dispatch_id,s.tenant_id,s.source_app_id from ocr_native_provider_result s
                    join ocr_native_provider_dispatch d on d.id=s.dispatch_id and d.tenant_id=s.tenant_id and d.source_app_id=s.source_app_id
                    join async_job j on j.job_id=d.job_id and j.tenant_id=d.tenant_id and j.source_app_id=d.source_app_id
                    where j.execution_scope='APP' and (j.status in ('SUCCEEDED','CANCELLED')
                      or j.status in ('FAILED','TIMEOUT') and (coalesce(j.timeout_at,j.created_at+interval '5 minutes')<=?
                        or j.last_error='ASYNC_INTERRUPTED_RETRY_BUDGET_EXHAUSTED'))
                    order by s.staged_at,s.dispatch_id limit ? for update of j,s skip locked
                ) eligible where r.dispatch_id=eligible.dispatch_id and r.tenant_id=eligible.tenant_id
                    and r.source_app_id=eligible.source_app_id
                """, current, batch);
    }

    private record Candidate(Long tenantId, Long appId, Long jobId, int attempt) { }
}

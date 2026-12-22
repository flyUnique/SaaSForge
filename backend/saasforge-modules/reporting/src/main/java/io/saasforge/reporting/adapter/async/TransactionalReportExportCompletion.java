package io.saasforge.reporting.adapter.async;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.reporting.application.export.ReportExportAttempt;
import io.saasforge.reporting.application.port.ReportExportCompletionPort;
import io.saasforge.reporting.application.port.ReportExportRepository;
import io.saasforge.reporting.domain.export.ReportExport;
import io.saasforge.reporting.domain.export.ReportExportStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;

public final class TransactionalReportExportCompletion implements ReportExportCompletionPort {
    private final AsyncJobRepository jobs;
    private final ReportExportRepository exports;
    private final Clock clock;
    private final TransactionTemplate transaction;

    public TransactionalReportExportCompletion(AsyncJobRepository jobs, ReportExportRepository exports,
            PlatformTransactionManager manager, Clock clock) {
        this.jobs = jobs;
        this.exports = exports;
        this.clock = clock;
        transaction = new TransactionTemplate(manager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    public boolean complete(ReportExportAttempt attempt, ReportExport running, ReportExport terminal) {
        return Boolean.TRUE.equals(transaction.execute(status -> {
            var job = jobs.findByIdForUpdate(attempt.tenantId(), attempt.sourceAppId(), attempt.jobId()).orElse(null);
            if (job == null || !attempt.isCurrent(job, clock.instant())) return false;
            var current = exports.findByIdForUpdate(attempt.sourceAppId(), attempt.tenantId(), attempt.exportId()).orElse(null);
            if (current == null || !attempt.matchesExport(current) || current.status() != ReportExportStatus.RUNNING
                    || current.versionNo() != running.versionNo() || !attempt.isCurrent(job, clock.instant())) return false;
            exports.transition(current, terminal);
            return true;
        }));
    }
}

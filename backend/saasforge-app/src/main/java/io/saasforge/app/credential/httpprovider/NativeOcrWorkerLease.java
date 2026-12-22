package io.saasforge.app.credential.httpprovider;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobExecutionResources;
import io.saasforge.asynctask.port.AsyncJobExecutionStartContributor;
import io.saasforge.common.http.ProviderHttpCredentials;
import io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner;
import io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService;
import io.saasforge.fileparsing.application.scheduling.FileParseHttpProviderAttempt;
import io.saasforge.fileparsing.application.scheduling.FileParseNativeOcrRecoveryAttempt;
import io.saasforge.ocr.adapter.asynctask.OcrAsyncJobHandler;
import io.saasforge.ocr.port.OcrNativeCredentials;
import io.saasforge.security.ExecutionScope;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.SQLException;

@Component
final class NativeOcrWorkerLease implements AsyncJobExecutionStartContributor {
    private static final String CURRENT_ATTEMPT = """
            from async_job j where j.execution_scope='APP' and j.tenant_id=? and j.source_app_id=?
              and j.job_id=? and j.attempts=? and j.status='RUNNING' and j.job_type=?
            """;

    private final DriverManagerDataSource leaseConnections;
    private final JdbcTemplate jdbc;

    NativeOcrWorkerLease(DataSourceProperties properties, JdbcTemplate jdbc) {
        leaseConnections = new DriverManagerDataSource(properties.determineUrl(), properties.determineUsername(), properties.determinePassword());
        leaseConnections.setDriverClassName(properties.determineDriverClassName());
        this.jdbc = jdbc;
    }

    @Override public boolean prepare(AsyncJob job) {
        if (job.executionScope() != ExecutionScope.APP || !recoverableType(job.jobType())) return true;
        var needsLease = jdbc.query("""
                select (
                """ + NativeOcrWritebackEligibility.RETURNED_EVIDENCE + ") or ("
                + NativeOcrWritebackEligibility.UNCONFIRMED_PREDECESSOR + ") or ("
                + NativeOcrWritebackEligibility.HISTORICAL_STANDALONE_PIN + ")\n" + CURRENT_ATTEMPT,
                (row, index) -> row.getBoolean(1), null, null, null,
                job.tenantId(), job.sourceAppId(), job.jobId(), job.attempts(), job.jobType());
        if (needsLease.isEmpty()) return false;
        if (!needsLease.getFirst()) return true;
        if (!retain(job.tenantId(), job.sourceAppId(), job.jobId(), job.attempts())) return false;
        // A reconciler can advance the attempt between our eligibility read and the advisory lock.
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 " + CURRENT_ATTEMPT + ")",
                Boolean.class, job.tenantId(), job.sourceAppId(), job.jobId(), job.attempts(), job.jobType()));
    }

    private static boolean recoverableType(String jobType) {
        return switch (jobType) {
            case OcrAsyncJobHandler.JOB_TYPE, FileParseRequestSubmissionService.JOB_TYPE,
                 FileParseDebugExecutionOwner.JOB_TYPE -> true;
            default -> false;
        };
    }

    void retain(ProviderHttpCredentials.Attempt owner) {
        var attempt = switch (owner) {
            case OcrAsyncJobHandler.Attempt ocr -> new JobAttempt(ocr.job().jobId(),ocr.job().attempts());
            case FileParseHttpProviderAttempt file -> new JobAttempt(file.permit().context().asyncJobId(),file.jobAttempt());
            case FileParseNativeOcrRecoveryAttempt.Formal formal -> new JobAttempt(formal.source().execution().jobId(),formal.source().execution().attempt());
            case FileParseNativeOcrRecoveryAttempt.Debug debug -> new JobAttempt(debug.execution().asyncJobId(),debug.execution().jobAttempt());
            default -> null;
        };
        if (attempt == null) return;
        if (!retain(owner.tenantId(), owner.sourceAppId(), attempt.id(), attempt.number())) {
            throw new OcrNativeCredentials.Denied();
        }
    }

    private boolean retain(Long tenantId, Long appId, Long jobId, int attempt) {
        String key = key(tenantId, appId, jobId, attempt);
        return AsyncJobExecutionResources.retainAppResource(tenantId, appId, jobId, attempt, key, () -> acquire(key));
    }

    boolean acquireForReconciliation(Long tenantId, Long appId, Long jobId, int attempt) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select pg_try_advisory_xact_lock(hashtextextended(?,0))",
                Boolean.class,key(tenantId,appId,jobId,attempt)));
    }

    private AutoCloseable acquire(String key) {
        Connection session = null;
        try {
            session = leaseConnections.getConnection();
            try (var claim = session.prepareStatement("select pg_try_advisory_lock(hashtextextended(?,0))")) {
                claim.setString(1,key);
                try (var row = claim.executeQuery()) {
                    if (row.next() && row.getBoolean(1)) return session;
                }
            }
        } catch (SQLException unavailable) {
            if (session != null) close(session);
            throw new OcrNativeCredentials.Denied();
        }
        if (session != null) close(session);
        return null;
    }

    private static void close(Connection session) {
        try { session.close(); }
        catch (SQLException unavailable) { throw new OcrNativeCredentials.Denied(); }
    }

    private static String key(Long tenantId, Long appId, Long jobId, int attempt) {
        return "async-job-execution|APP|" + tenantId + "|" + appId + "|" + jobId + "|" + attempt;
    }

    private record JobAttempt(Long id, int number) { }
}

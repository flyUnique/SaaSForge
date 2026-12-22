package io.saasforge.app.workflow.http;

import org.springframework.jdbc.core.simple.JdbcClient;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

final class WorkflowHttpJobStore {
    // This bounds receipt persistence after the original Job times out. It is not a request timeout.
    private static final int TIMEOUT_RECEIPT_SECONDS = 5;

    private final JdbcClient jdbc;

    WorkflowHttpJobStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    record Key(Long appId, Long tenantId, Long jobId) { }

    record HeaderReceipt(int statusCode, Instant observedAt) { }

    record Binding(Key key, Long instanceId, Long nodeRunId, Long attemptId, Long fence, Long subscriptionId,
                   Long profileId, Long profileVersion, String requestDigest, Instant deadline,
                   Instant dispatchedAt, Instant settledAt, HeaderReceipt headers) {
        String correlation() { return WorkflowHttpNode.correlation(instanceId, nodeRunId, attemptId, fence); }
    }

    void insert(Binding row) {
        jdbc.sql("""
                insert into workflow_http_job (source_app_id, tenant_id, job_id, workflow_instance_id, node_run_id,
                    node_attempt_id, fence, subscription_id, profile_id, profile_version, request_digest, deadline_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """).params(java.util.Arrays.asList(row.key().appId(), row.key().tenantId(), row.key().jobId(), row.instanceId(),
                row.nodeRunId(), row.attemptId(), row.fence(), row.subscriptionId(), row.profileId(), row.profileVersion(),
                row.requestDigest(), timestamp(row.deadline()))).update();
    }

    Optional<Binding> find(Key key) {
        return find(key, false);
    }

    Optional<Binding> findForUpdate(Key key) {
        return find(key, true);
    }

    private Optional<Binding> find(Key key, boolean lock) {
        var sql = """
                select * from workflow_http_job where source_app_id=? and tenant_id=? and job_id=?
                """;
        return jdbc.sql(lock ? sql + " for update" : sql).params(key.appId(), key.tenantId(), key.jobId())
                .query(WorkflowHttpJobStore::row).optional();
    }

    boolean dispatch(Key key, Instant now) {
        return jdbc.sql("""
                update workflow_http_job set dispatched_at=?
                where source_app_id=? and tenant_id=? and job_id=? and dispatched_at is null and settled_at is null
                    and deadline_at>?
                """).params(timestamp(now), key.appId(), key.tenantId(), key.jobId(), timestamp(now)).update() == 1;
    }

    boolean recordHeaders(Binding owner, int statusCode, Instant observedAt) {
        var observed = timestamp(observedAt);
        var key = owner.key();
        // The caller's transaction holds this lock through the write. Check the cutoff after any lock wait.
        if (findForUpdate(key).isEmpty()) { return false; }
        return jdbc.sql("""
                update workflow_http_job h set response_status_code=?, response_headers_at=?
                where h.source_app_id=? and h.tenant_id=? and h.job_id=? and h.node_attempt_id=? and h.fence=?
                    and h.response_headers_at is null and h.settled_at is null
                    and h.dispatched_at<=? and h.deadline_at>?
                    and exists (select 1 from async_job j
                        where j.job_id=h.job_id and j.tenant_id=h.tenant_id and j.source_app_id=h.source_app_id
                            and j.execution_scope='APP' and j.job_type='workflow-http' and j.biz_type='workflow_node_attempt'
                            and j.biz_id=h.node_attempt_id::text and j.timeout_at=h.deadline_at
                            and j.attempts=1 and j.max_attempts=1 and j.cancellation_requested_at is null
                            and (j.status='RUNNING' or (j.status='TIMEOUT'
                                and clock_timestamp() < j.finished_at + (? * interval '1 second'))))
                """).params(statusCode, observed, key.appId(), key.tenantId(), key.jobId(), owner.attemptId(), owner.fence(),
                observed, observed, TIMEOUT_RECEIPT_SECONDS).update() == 1;
    }

    boolean timeoutReceiptWindowOpen(Instant finishedAt) {
        return jdbc.sql("select clock_timestamp() < ?").param(timestamp(finishedAt.plusSeconds(TIMEOUT_RECEIPT_SECONDS)))
                .query(Boolean.class).single();
    }

    void settle(Key key, Instant now) {
        jdbc.sql("""
                update workflow_http_job set settled_at=?
                where source_app_id=? and tenant_id=? and job_id=? and settled_at is null
                """).params(timestamp(now), key.appId(), key.tenantId(), key.jobId()).update();
    }

    List<Key> terminalUnsettled(int limit) {
        return jdbc.sql("""
                select h.source_app_id, h.tenant_id, h.job_id
                from workflow_http_job h
                join async_job j on j.job_id=h.job_id and j.tenant_id=h.tenant_id and j.source_app_id=h.source_app_id
                where h.settled_at is null and j.execution_scope='APP' and j.job_type='workflow-http'
                    and j.status in ('SUCCEEDED','FAILED','TIMEOUT','CANCELLED') and j.finished_at is not null
                    and (j.status<>'TIMEOUT' or h.dispatched_at is null or h.response_headers_at is not null
                        or j.cancellation_requested_at is not null
                        or clock_timestamp() >= j.finished_at + (? * interval '1 second'))
                order by h.job_id limit ?
                """).params(TIMEOUT_RECEIPT_SECONDS, limit)
                .query((row, number) -> new Key(row.getLong(1), row.getLong(2), row.getLong(3))).list();
    }

    private static Binding row(ResultSet row, int number) throws SQLException {
        var observedAt = instant(row, "response_headers_at");
        return new Binding(new Key(row.getLong("source_app_id"), row.getLong("tenant_id"), row.getLong("job_id")),
                row.getLong("workflow_instance_id"), row.getLong("node_run_id"), row.getLong("node_attempt_id"),
                row.getLong("fence"), row.getLong("subscription_id"), row.getLong("profile_id"),
                row.getObject("profile_version", Long.class), row.getString("request_digest"), instant(row, "deadline_at"),
                instant(row, "dispatched_at"), instant(row, "settled_at"),
                observedAt == null ? null : new HeaderReceipt(row.getInt("response_status_code"), observedAt));
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        var value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime timestamp(Instant instant) { return instant.atOffset(ZoneOffset.UTC); }
}

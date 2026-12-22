package io.saasforge.app.workflow.authority.persistence;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/** Same transaction as the immutable execution authority insert. No separate in-progress record. */
@Repository
public class WorkflowManualStartReceipts {
    private final JdbcTemplate jdbc;

    public WorkflowManualStartReceipts(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record Key(Long sourceAppId, Long tenantId, Long userId, String requestId) { }

    public record Accepted(Long runId, String digest) { }

    public void lock(Key key) {
        // A hash collision can only serialize unrelated starts. The exact key below decides replay.
        String scope = "workflow-manual-start:" + key.sourceAppId() + ":" + key.tenantId()
                + ":" + key.userId() + ":" + key.requestId();
        jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", row -> { }, scope);
    }

    public Optional<Accepted> find(Key key) {
        return jdbc.query("""
                select workflow_instance_id, manual_start_digest from workflow_run_execution_authority
                where source_app_id = ? and tenant_id = ? and principal_type = 'SYS_USER'
                  and principal_id = ? and manual_start_request_id = ?
                """, (row, index) -> new Accepted(row.getLong(1), row.getString(2)),
                key.sourceAppId(), key.tenantId(), key.userId(), key.requestId()).stream().findFirst();
    }
}

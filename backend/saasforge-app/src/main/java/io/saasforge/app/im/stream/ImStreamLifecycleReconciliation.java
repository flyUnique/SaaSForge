package io.saasforge.app.im.stream;

import io.saasforge.asynctask.port.AsyncJobReconciliationContributor;
import io.saasforge.im.core.ImRules;
import org.springframework.jdbc.core.JdbcTemplate;

/** Canonical message recovery takes attempt locks only: never cursor, conversation or Run row locks. */
public final class ImStreamLifecycleReconciliation implements AsyncJobReconciliationContributor {
    private final JdbcTemplate jdbc;

    public ImStreamLifecycleReconciliation(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void reconcile(int limit) {
        ImRules.require(limit >= 0 && limit <= 1000, "IM_INVALID_LIMIT");
        if (limit == 0) { return; }
        jdbc.update("""
                update im_stream_attempt s set status='CANONICAL'
                where (s.tenant_id,s.source_app_id,s.invocation_id,s.attempt_no) in (
                    select a.tenant_id,a.source_app_id,a.invocation_id,a.attempt_no
                    from im_stream_attempt a join im_canonical_stream_run c on c.tenant_id=a.tenant_id
                        and c.source_app_id=a.source_app_id and c.conversation_id=a.conversation_id and c.run_id=a.run_id
                    join ai_invocation i on i.tenant_id=a.tenant_id and i.source_app_id=a.source_app_id
                        and i.id=a.invocation_id and i.attempt_count=a.attempt_no and i.status='SUCCEEDED'
                    where a.status in ('ACTIVE','VALIDATED')
                    order by a.tenant_id,a.source_app_id,a.invocation_id,a.attempt_no limit ?
                ) and s.status in ('ACTIVE','VALIDATED')
                """, limit);
    }
}

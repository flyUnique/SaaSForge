package io.saasforge.app.im.stream;

import io.saasforge.im.core.ImRules;
import io.saasforge.im.core.ImScope;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * One cursor allocation per transaction avoids rechecking its conversation FK on repeated updates.
 */
public final class ImEventBatchWriter {
    private final JdbcTemplate jdbc;

    public ImEventBatchWriter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record Event(
            String kind,
            Long reference,
            Long run,
            Instant at,
            Long invocation,
            int attempt,
            long sequence,
            String body,
            Instant expires) {
        @Override
        public String toString() {
            return "Event[kind=" + kind + ", reference=" + reference + ", run=" + run
                    + ", invocation=" + invocation + ", attempt=" + attempt
                    + ", sequence=" + sequence + "]";
        }
    }

    public void append(ImScope scope, Long conversation, List<Event> events) {
        ImRules.require(
                TransactionSynchronizationManager.isActualTransactionActive(),
                "IM_OUTPUT_TRANSACTION_REQUIRED");
        ImRules.require(!events.isEmpty() && events.size() <= 66, "IM_OUTPUT_BATCH_INVALID");
        var cursors =
                jdbc.query(
                        """
update im_event_cursor set cursor=cursor+?
where tenant_id=? and source_app_id=? and conversation_id=? returning cursor
""",
                        (r, n) -> r.getLong(1),
                        events.size(),
                        scope.tenantId(),
                        scope.sourceAppId(),
                        conversation);
        ImRules.require(cursors.size() == 1, "IM_EVENT_CURSOR_MISSING");
        long cursor = cursors.getFirst() - events.size();
        var rows = new ArrayList<Object[]>();
        for (var event : events)
            rows.add(
                    new Object[] {
                        scope.tenantId(),
                        scope.sourceAppId(),
                        conversation,
                        ++cursor,
                        event.kind(),
                        event.reference(),
                        event.run(),
                        Timestamp.from(event.at()),
                        event.invocation(),
                        event.attempt(),
                        event.sequence(),
                        event.body(),
                        event.expires() == null ? null : Timestamp.from(event.expires())
                    });
        jdbc.batchUpdate(
                """
insert into im_event(tenant_id,source_app_id,conversation_id,cursor,kind,reference_id,run_id,
occurred_at,invocation_id,attempt_no,sequence_no,body,body_expires_at)
values(?,?,?,?,?,?,?,?,?,?,?,cast(? as jsonb),?)
""",
                rows);
    }
}

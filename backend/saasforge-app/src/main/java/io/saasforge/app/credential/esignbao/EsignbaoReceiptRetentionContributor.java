package io.saasforge.app.credential.esignbao;

import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidate;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionMutationResult;
import io.saasforge.retention.core.RetentionPolicyView;
import io.saasforge.retention.core.RetentionResourceScope;
import io.saasforge.retention.port.RetentionCleanupContributor;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Duration;
import java.util.List;

final class EsignbaoReceiptRetentionContributor implements RetentionCleanupContributor {
    private final JdbcTemplate jdbc;

    EsignbaoReceiptRetentionContributor(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override public String targetCode() { return "esignbao-provider-receipt"; }
    @Override public int order() { return 353; }
    @Override public RetentionResourceScope resourceScope() { return RetentionResourceScope.APP; }
    @Override public boolean supportsHolds() { return false; }

    @Override
    public RetentionPolicyView policy() {
        return new RetentionPolicyView(targetCode(), order(), RetentionAction.DELETE, Duration.ZERO, Duration.ZERO, true);
    }

    @Override
    public RetentionCandidateBatch findCandidates(RetentionCleanupContext context, RetentionCursor cursor, int limit) {
        requireScope(context);
        int batch = Math.min(1000, limit);
        if (batch < 1) throw new IllegalArgumentException("ESIGNBAO_RETENTION_LIMIT_INVALID");
        var rows = jdbc.query("""
                select id,receipt_expires_at from esignbao_provider_effect where tenant_id=? and source_app_id=?
                    and receipt_expires_at<=? and receipt_ciphertext is not null
                    and (?::timestamptz is null or (receipt_expires_at,id)>(?::timestamptz,?::bigint))
                order by receipt_expires_at,id limit ?
                """, (row, index) -> new RetentionCandidate(row.getLong(1), RetentionAction.DELETE, row.getTimestamp(2).toInstant()),
                context.tenantId(), context.sourceAppId(), Timestamp.from(context.cutoff()),
                cursor == null ? null : Timestamp.from(cursor.eligibleAt()), cursor == null ? null : Timestamp.from(cursor.eligibleAt()),
                cursor == null ? null : cursor.resourceId(), batch);
        if (rows.isEmpty()) return RetentionCandidateBatch.empty();
        var last = rows.getLast();
        return new RetentionCandidateBatch(rows, new RetentionCursor(last.eligibleAt(), last.resourceId()), rows.size() == batch);
    }

    @Override
    public RetentionMutationResult apply(RetentionCleanupContext context, RetentionAction action, List<Long> ids) {
        requireScope(context);
        if (action != RetentionAction.DELETE || ids == null || ids.isEmpty() || ids.size() > 1000) {
            throw new IllegalArgumentException("ESIGNBAO_RETENTION_REQUEST_INVALID");
        }
        if (context.dryRun()) return RetentionMutationResult.deleted(0);
        if (context.currentJobId() == null || context.currentJobId() <= 0) throw new IllegalArgumentException("ESIGNBAO_RETENTION_SOURCE_REQUIRED");
        long changed = 0;
        for (Long id : ids.stream().distinct().sorted().toList()) {
            changed += jdbc.update("""
                    update esignbao_provider_effect set receipt_ciphertext=null,receipt_nonce=null,receipt_key_version=null,
                        receipt_expires_at=null,receipt_result_expires_at=null,receipt_destroyed_at=?,receipt_destroy_execution_ref=?
                    where id=? and tenant_id=? and source_app_id=? and receipt_expires_at<=? and receipt_ciphertext is not null
                    """, Timestamp.from(context.now()), "data-retention-job:" + context.currentJobId(), id,
                    context.tenantId(), context.sourceAppId(), Timestamp.from(context.cutoff()));
        }
        return RetentionMutationResult.deleted(changed);
    }

    private static void requireScope(RetentionCleanupContext context) {
        if (context.resourceScope() != RetentionResourceScope.APP || context.sourceAppId() == null || context.tenantId() == null) {
            throw new IllegalArgumentException("ESIGNBAO_RETENTION_SCOPE_INVALID");
        }
    }
}

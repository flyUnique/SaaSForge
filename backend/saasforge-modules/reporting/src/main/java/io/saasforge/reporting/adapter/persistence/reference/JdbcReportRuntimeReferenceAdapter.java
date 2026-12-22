package io.saasforge.reporting.adapter.persistence.reference;

import io.saasforge.reporting.application.port.ReportRuntimeReferencePort;
import io.saasforge.reporting.domain.business.ReportBusinessReference;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import javax.sql.DataSource;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;

public final class JdbcReportRuntimeReferenceAdapter implements ReportRuntimeReferencePort {
    private final JdbcTemplate jdbc;
    public JdbcReportRuntimeReferenceAdapter(DataSource source) { jdbc = new JdbcTemplate(Objects.requireNonNull(source)); }
    @Override public void retain(Long app, Long tenant, Long execution, ReportBusinessReference reference, String executionReference, Instant boundAt) {
        ReportBusinessReference.requireId(app, "sourceAppId"); ReportBusinessReference.requireId(tenant, "tenantId");
        ReportBusinessReference.requireId(execution, "executionId"); Objects.requireNonNull(reference); Objects.requireNonNull(boundAt);
        if (executionReference == null || executionReference.isBlank()) throw new IllegalArgumentException("execution reference is required");
        if (!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("runtime reference requires association transaction");
        jdbc.update("""
                insert into report_runtime_reference(source_app_id, tenant_id, execution_id, biz_type, biz_id, bound_by_type, bound_by_id, execution_ref, bound_at)
                values (?, ?, ?, ?, ?, 'SYSTEM', null, ?, ?)
                on conflict (source_app_id, tenant_id, execution_id, biz_type, biz_id) do nothing
                """, app, tenant, execution, reference.bizType(), reference.bizId(), executionReference, Timestamp.from(boundAt));
    }
}

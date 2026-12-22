package io.saasforge.app.credential.httpprovider;

import io.saasforge.asynctask.port.AsyncJobDeletionListener;
import io.saasforge.security.ExecutionScope;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

@Component
final class NativeOcrStagedResultsRetention implements AsyncJobDeletionListener {
    private final NamedParameterJdbcTemplate jdbc;

    NativeOcrStagedResultsRetention(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override public void beforeDelete(ExecutionScope executionScope, Long tenantId, Long sourceAppId, List<Long> jobIds) {
        if (executionScope != ExecutionScope.APP || tenantId == null || sourceAppId == null || jobIds.isEmpty()) return;
        jdbc.update("""
                delete from ocr_native_provider_result s using ocr_native_provider_dispatch d
                where s.dispatch_id=d.id and s.tenant_id=d.tenant_id and s.source_app_id=d.source_app_id
                    and d.tenant_id=:tenantId and d.source_app_id=:appId and d.job_id in (:jobIds)
                """, Map.of("tenantId", tenantId, "appId", sourceAppId, "jobIds", jobIds));
    }
}

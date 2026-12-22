package io.saasforge.notification.adapter.retention;

import io.saasforge.asynctask.port.AsyncJobDeletionListener;
import io.saasforge.notification.port.NotificationHttpRetentionPort;
import io.saasforge.security.ExecutionScope;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.List;
import java.util.Map;

/** Local retention extension; it never opens credentials, replays calls or extends secret lifetimes. */
public final class JdbcNotificationHttpRetentionPort implements NotificationHttpRetentionPort,AsyncJobDeletionListener {
    private final NamedParameterJdbcTemplate jdbc;
    public JdbcNotificationHttpRetentionPort(JdbcTemplate jdbc) { this.jdbc=new NamedParameterJdbcTemplate(jdbc); }
    @Override public void lockJobs(Long appId,Long tenantId,List<Long> requestIds) {
        requireTransaction(appId,tenantId);if (requestIds.isEmpty()) return;
        jdbc.query("""
                select j.job_id from async_job j join notification_http_delivery b
                    on j.job_id=b.active_job_id and j.source_app_id=b.source_app_id and j.tenant_id=b.tenant_id and j.execution_scope='APP'
                where b.source_app_id=:app and b.tenant_id=:tenant and b.request_id in (:requests)
                order by j.job_id for update of j
                """,Map.of("app",appId,"tenant",tenantId,"requests",requestIds),(row,n)->row.getLong(1));
    }
    @Override public void deleteKnownFacts(Long appId,Long tenantId,List<Long> requestIds) {
        requireTransaction(appId,tenantId);if (requestIds.isEmpty()) return;
        var scope=Map.of("app",appId,"tenant",tenantId,"requests",requestIds);
        var ids=jdbc.query("""
                select b.id from notification_http_delivery b
                where b.source_app_id=:app and b.tenant_id=:tenant and b.request_id in (:requests)
                order by b.id for update
                """,scope,(row,n)->row.getLong(1));
        if (ids.isEmpty()) return;
        var parameters=Map.of("app",appId,"tenant",tenantId,"bindings",ids);
        var phases=jdbc.query("""
                select phase from notification_http_attempt where source_app_id=:app and tenant_id=:tenant
                    and binding_id in (:bindings) order by id for update
                """,parameters,(row,n)->row.getString(1));
        if (phases.stream().anyMatch(p -> !p.equals("PUBLISHED") && !p.equals("NOT_SENT"))) throw new IllegalStateException("NOTIFICATION_HTTP_UNRESOLVED");
        Integer unsettled=jdbc.queryForObject("""
                select count(*) from notification_http_delivery b left join async_job j
                    on j.job_id=b.active_job_id and j.source_app_id=b.source_app_id and j.tenant_id=b.tenant_id and j.execution_scope='APP'
                where b.source_app_id=:app and b.tenant_id=:tenant and b.id in (:bindings)
                    and (j.job_id is null or j.status not in ('SUCCEEDED','FAILED','TIMEOUT','CANCELLED'))
                """,parameters,Integer.class);
        if (unsettled==null || unsettled>0) throw new IllegalStateException("NOTIFICATION_HTTP_UNRESOLVED");
        for (String table:List.of("notification_http_reconciliation","notification_http_attempt")) {
            jdbc.update("delete from "+table+" where source_app_id=:app and tenant_id=:tenant and binding_id in (:bindings)",parameters);
        }
        jdbc.update("delete from notification_http_delivery where source_app_id=:app and tenant_id=:tenant and id in (:bindings)",parameters);
    }
    @Override public void beforeDelete(ExecutionScope executionScope,Long tenantId,Long sourceAppId,List<Long> jobIds) {
        if (executionScope!=ExecutionScope.APP || jobIds.isEmpty()) return;
        requireTransaction(sourceAppId,tenantId);
        var parameters=Map.of("app",sourceAppId,"tenant",tenantId,"jobs",jobIds);
        Boolean referenced=jdbc.queryForObject("""
                select exists(select 1 from notification_http_delivery where source_app_id=:app and tenant_id=:tenant and active_job_id in (:jobs))
                    or exists(select 1 from notification_http_attempt where source_app_id=:app and tenant_id=:tenant and job_id in (:jobs))
                """,parameters,Boolean.class);
        if (Boolean.TRUE.equals(referenced)) throw new IllegalStateException("NOTIFICATION_HTTP_JOB_REFERENCED");
    }
    private static void requireTransaction(Long appId,Long tenantId) {
        ExecutionScope.APP.validate(tenantId,appId);
        if (!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("HTTP_RETENTION_TRANSACTION_REQUIRED");
    }
}

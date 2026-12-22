package io.saasforge.notification.adapter.persistence.jdbc;

import io.saasforge.notification.domain.http.NotificationHttpDelivery;
import io.saasforge.notification.domain.http.NotificationHttpAttempt;
import io.saasforge.notification.domain.http.NotificationHttpPhase;
import io.saasforge.notification.domain.http.NotificationHttpReconciliation;
import io.saasforge.notification.port.NotificationHttpRepository;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class JdbcNotificationHttpRepository implements NotificationHttpRepository {
    private final JdbcTemplate jdbc;
    public JdbcNotificationHttpRepository(JdbcTemplate jdbc) { this.jdbc = java.util.Objects.requireNonNull(jdbc); }

    @Override
    public List<JobBinding> findJobBindings(Long appId, Long tenantId, List<Long> deliveryIds) {
        scope(appId, tenantId);
        if (deliveryIds.isEmpty()) return List.of();
        return new NamedParameterJdbcTemplate(jdbc).query("""
                select delivery_id, active_job_id from notification_http_delivery
                where source_app_id = :app and tenant_id = :tenant and delivery_id in (:ids)
                """, Map.of("app", appId, "tenant", tenantId, "ids", deliveryIds),
                (row, index) -> new JobBinding(row.getLong("delivery_id"), row.getObject("active_job_id", Long.class)));
    }

    @Override public Optional<NotificationHttpDelivery> findDelivery(Long appId, Long tenantId, Long deliveryId) {
        scope(appId,tenantId);
        return jdbc.query("select * from notification_http_delivery where source_app_id=? and tenant_id=? and delivery_id=?",
                (r,n) -> binding(r), appId,tenantId,deliveryId).stream().findFirst();
    }
    @Override public Optional<NotificationHttpDelivery> lockDelivery(Long appId, Long tenantId, Long deliveryId) {
        transaction(); scope(appId,tenantId);
        return jdbc.query("select * from notification_http_delivery where source_app_id=? and tenant_id=? and delivery_id=? for update",
                (r,n) -> binding(r), appId,tenantId,deliveryId).stream().findFirst();
    }
    @Override public void updateDelivery(NotificationHttpDelivery b, long expectedVersion) {
        transaction();
        requireOne(jdbc.update("""
                update notification_http_delivery set generation=?,active_job_id=?,generation_accepted_at=?,generation_deadline=?,version_no=?
                where source_app_id=? and tenant_id=? and id=? and delivery_id=? and version_no=?
                """, b.generation(),b.activeJobId(),time(b.generationAcceptedAt()),time(b.generationDeadline()),b.versionNo(),
                b.sourceAppId(),b.tenantId(),b.id(),b.deliveryId(),expectedVersion));
    }
    @Override public List<NotificationHttpAttempt> attempts(Long appId, Long tenantId, Long bindingId) {
        scope(appId,tenantId);
        return jdbc.query("select * from notification_http_attempt where source_app_id=? and tenant_id=? and binding_id=? order by id",
                (r,n) -> attempt(r),appId,tenantId,bindingId);
    }
    @Override public void updateAttempt(NotificationHttpAttempt a, NotificationHttpPhase expectedPhase) {
        transaction();
        requireOne(jdbc.update("""
                update notification_http_attempt set phase=?,status_code=?,result_digest=?,dispatched_at=?,returned_at=?,published_at=?,updated_at=?
                where source_app_id=? and tenant_id=? and id=? and binding_id=? and generation=? and job_id=? and physical_attempt=? and call_token=? and phase=?
                """,a.phase().name(),a.statusCode(),a.resultDigest(),time(a.dispatchedAt()),time(a.returnedAt()),time(a.publishedAt()),time(a.updatedAt()),
                a.sourceAppId(),a.tenantId(),a.id(),a.bindingId(),a.generation(),a.jobId(),a.physicalAttempt(),a.callToken(),expectedPhase.name()));
    }
    @Override public Optional<NotificationHttpReconciliation> findAction(Long appId, Long tenantId, Long bindingId, String actionKey) {
        scope(appId,tenantId);
        return jdbc.query("select * from notification_http_reconciliation where source_app_id=? and tenant_id=? and binding_id=? and action_key=?",
                (r,n) -> action(r),appId,tenantId,bindingId,actionKey).stream().findFirst();
    }
    @Override public List<NotificationHttpReconciliation> actions(Long appId, Long tenantId, Long bindingId) {
        scope(appId,tenantId);
        return jdbc.query("select * from notification_http_reconciliation where source_app_id=? and tenant_id=? and binding_id=? order by id",
                (r,n) -> action(r),appId,tenantId,bindingId);
    }
    @Override public void insertDelivery(NotificationHttpDelivery b) {
        transaction();
        jdbc.update("insert into notification_http_delivery(id,source_app_id,tenant_id,request_id,delivery_id,account_id,account_version,profile_id,profile_version,callback_path,origin,base_path,final_path,target_digest,body_digest,idempotency_key,secret,generation,active_job_id,generation_accepted_at,generation_deadline,version_no) values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                b.id(),b.sourceAppId(),b.tenantId(),b.requestId(),b.deliveryId(),b.accountId(),b.accountVersion(),b.profileId(),b.profileVersion(),b.callbackPath(),b.origin(),b.basePath(),b.finalPath(),b.targetDigest(),b.bodyDigest(),b.idempotencyKey(),b.secret(),b.generation(),b.activeJobId(),time(b.generationAcceptedAt()),time(b.generationDeadline()),b.versionNo());
    }
    private static NotificationHttpDelivery binding(ResultSet r) throws SQLException {
        return new NotificationHttpDelivery(
                r.getObject("id", Long.class),r.getObject("source_app_id", Long.class),r.getObject("tenant_id", Long.class),r.getObject("request_id", Long.class),
                r.getObject("delivery_id", Long.class),r.getObject("account_id", Long.class),r.getLong("account_version"),r.getObject("profile_id", Long.class),
                r.getLong("profile_version"),r.getString("callback_path"),r.getString("origin"),r.getString("base_path"),
                r.getString("final_path"),r.getString("target_digest"),r.getString("body_digest"),r.getString("idempotency_key"),
                r.getBoolean("secret"),r.getInt("generation"),r.getObject("active_job_id", Long.class),instant(r,"generation_accepted_at"),
                instant(r,"generation_deadline"),r.getLong("version_no"));
    }
    @Override public void insertAttempt(NotificationHttpAttempt a) {
        transaction();
        jdbc.update("insert into notification_http_attempt(id,source_app_id,tenant_id,binding_id,generation,job_id,physical_attempt,call_token,delivery_version,deadline,phase,status_code,result_digest,prepared_at,dispatched_at,returned_at,published_at,updated_at) values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                a.id(),a.sourceAppId(),a.tenantId(),a.bindingId(),a.generation(),a.jobId(),a.physicalAttempt(),a.callToken(),a.deliveryVersion(),time(a.deadline()),a.phase().name(),a.statusCode(),a.resultDigest(),time(a.preparedAt()),time(a.dispatchedAt()),time(a.returnedAt()),time(a.publishedAt()),time(a.updatedAt()));
    }
    private static NotificationHttpAttempt attempt(ResultSet r) throws SQLException {
        return new NotificationHttpAttempt(
                r.getObject("id", Long.class),r.getObject("source_app_id", Long.class),r.getObject("tenant_id", Long.class),r.getObject("binding_id", Long.class),
                r.getInt("generation"),r.getObject("job_id", Long.class),r.getInt("physical_attempt"),r.getString("call_token"),r.getLong("delivery_version"),
                instant(r,"deadline"),NotificationHttpPhase.valueOf(r.getString("phase")),r.getObject("status_code", Integer.class),r.getString("result_digest"),
                instant(r,"prepared_at"),instant(r,"dispatched_at"),instant(r,"returned_at"),instant(r,"published_at"),
                instant(r,"updated_at"));
    }
    @Override public void insertAction(NotificationHttpReconciliation a) {
        transaction();
        jdbc.update("insert into notification_http_reconciliation(id,source_app_id,tenant_id,binding_id,attempt_id,action_key,decision,evidence_reference,actor_id,occurred_at,expected_version,old_generation,old_job_id,old_deadline,new_generation,new_job_id,new_deadline) values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                a.id(),a.sourceAppId(),a.tenantId(),a.bindingId(),a.attemptId(),a.actionKey(),a.decision().name(),a.evidenceReference(),a.actorId(),time(a.occurredAt()),a.expectedVersion(),a.oldGeneration(),a.oldJobId(),time(a.oldDeadline()),a.newGeneration(),a.newJobId(),time(a.newDeadline()));
    }
    private static NotificationHttpReconciliation action(ResultSet r) throws SQLException {
        return new NotificationHttpReconciliation(
                r.getObject("id", Long.class),r.getObject("source_app_id", Long.class),r.getObject("tenant_id", Long.class),r.getObject("binding_id", Long.class),
                r.getObject("attempt_id", Long.class),r.getString("action_key"),NotificationHttpReconciliation.Decision.valueOf(r.getString("decision")),r.getString("evidence_reference"),
                r.getObject("actor_id", Long.class),instant(r,"occurred_at"),r.getLong("expected_version"),r.getInt("old_generation"),
                r.getObject("old_job_id", Long.class),instant(r,"old_deadline"),r.getObject("new_generation", Integer.class),r.getObject("new_job_id", Long.class),
                instant(r,"new_deadline"));
    }
    private static Timestamp time(Instant value) { return value == null ? null : Timestamp.from(value); }
    private static Instant instant(ResultSet row,String column) throws SQLException {
        Timestamp value = row.getTimestamp(column); return value == null ? null : value.toInstant();
    }
    private static void requireOne(int rows) { if (rows != 1) throw new IllegalStateException("NOTIFICATION_HTTP_WRITE_FENCED"); }
    private static void scope(Long appId,Long tenantId) {
        if (appId == null || appId <= 0 || tenantId == null || tenantId <= 0) throw new IllegalArgumentException("HTTP_SCOPE_REQUIRED");
    }
    private static void transaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("HTTP_FACT_TRANSACTION_REQUIRED");
    }
}

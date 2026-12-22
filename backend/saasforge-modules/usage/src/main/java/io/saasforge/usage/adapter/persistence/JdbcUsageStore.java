package io.saasforge.usage.adapter.persistence;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.common.persistence.DatabaseTimestampPrecision;
import io.saasforge.security.ExecutionScope;
import io.saasforge.usage.UsageCompletion;
import io.saasforge.usage.UsageRecord;
import io.saasforge.usage.UsageStatus;
import io.saasforge.usage.core.UsageFactIdentity;
import io.saasforge.usage.port.UsageStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class JdbcUsageStore implements UsageStore {
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final ObjectMapper json = new tools.jackson.databind.json.JsonMapper();
    public JdbcUsageStore(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.named = new NamedParameterJdbcTemplate(jdbc);
    }
    @Override public void append(UsageRecord record) {
        Objects.requireNonNull(record, "record");
        String digest = UsageFactIdentity.digest(record);
        int inserted = jdbc.update("""
                insert into usage_record(id,source_app_id,tenant_id,source_type,resource_type,resource_id,
                    execution_reference_type,execution_reference_id,purpose,fingerprint,
                    requested_by_type,requested_by_id,request_session_id,occurred_at,completed_at,status,safe_code,
                    dimensions,append_fact_digest)
                values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,cast(? as jsonb),?) on conflict(id) do nothing
                """,record.id(),record.sourceAppId(),record.tenantId(),record.sourceType(),record.resourceType(),record.resourceId(),
                record.executionReferenceType(),record.executionReferenceId(),record.purpose(),record.fingerprint(),
                record.requestedByType().name(),record.requestedById(),record.sessionId(),timestamp(record.occurredAt()),
                timestamp(record.completedAt()),record.status().name(),record.safeCode(),JsonContractSupport.canonicalJson(json.valueToTree(record.dimensions())),digest);
        if (inserted == 0) {
            var existing = jdbc.queryForList("select append_fact_digest from usage_record where id=? and source_app_id=? and tenant_id=?",
                    String.class,record.id(),record.sourceAppId(),record.tenantId());
            if (existing.size()!=1 || !digest.equals(existing.getFirst())) throw new IllegalStateException("usage record identity conflicts with an existing fact");
            return;
        }
        for (var metric : record.measurements()) {
            jdbc.update("insert into usage_measurement(id,record_id,source_app_id,tenant_id,metric_code,quantity,unit) values (?,?,?,?,?,?,?)",
                    MybatisPlusIdGenerator.nextId(),record.id(),record.sourceAppId(),record.tenantId(),metric.metricCode(),metric.quantity(),metric.unit());
        }
    }
    @Override public boolean complete(Long app, Long tenant, Long id, UsageCompletion completion) {
        ExecutionScope.APP.validate(tenant,app); positive(id,"recordId"); Objects.requireNonNull(completion,"completion");
        var rows = jdbc.query("select status,occurred_at from usage_record where source_app_id=? and tenant_id=? and id=? for update",
                (row,index) -> new Start(UsageStatus.valueOf(row.getString("status")),row.getTimestamp("occurred_at").toInstant()),app,tenant,id);
        if (rows.isEmpty() || rows.getFirst().status()!=UsageStatus.STARTED) return false;
        if (DatabaseTimestampPrecision.microseconds(completion.completedAt()).isBefore(rows.getFirst().occurredAt())) {
            throw new IllegalArgumentException("completion precedes occurrence");
        }
        Map<String,String> units = new java.util.HashMap<>();
        jdbc.query("select metric_code,unit from usage_measurement where source_app_id=? and tenant_id=? and record_id=?",
                row -> { units.put(row.getString("metric_code"),row.getString("unit")); },app,tenant,id);
        for (var metric : completion.measurements()) {
            if (!metric.unit().equals(units.get(metric.metricCode()))) throw new IllegalArgumentException("completion metric code or unit differs from the declared measurement");
        }
        for (var metric : completion.measurements()) {
            jdbc.update("update usage_measurement set quantity=? where source_app_id=? and tenant_id=? and record_id=? and metric_code=? and unit=?",
                    metric.quantity(),app,tenant,id,metric.metricCode(),metric.unit());
        }
        return jdbc.update("update usage_record set status=?,completed_at=?,safe_code=? where source_app_id=? and tenant_id=? and id=? and status='STARTED'",
                completion.status().name(),timestamp(completion.completedAt()),completion.safeCode(),app,tenant,id)==1;
    }
    @Override public boolean hasLegalHold(Long app, Long tenant, String source, String resource, List<String> ids) {
        var parameters = resources(app,tenant,source,resource,ids);
        if(ids.isEmpty()) return false;
        Long count = named.queryForObject("""
                select count(*) from usage_record where source_app_id=:app and tenant_id=:tenant
                and source_type=:source and resource_type=:resource and resource_id in (:ids) and legal_hold_until > current_timestamp
                """,parameters,Long.class);
        return count != null && count > 0;
    }
    @Override public List<String> findRetainedResourceIds(Long app, Long tenant, String source, String resource,
            List<String> ids, Instant cutoff) {
        var parameters = resources(app,tenant,source,resource,ids).addValue("cutoff",timestamp(Objects.requireNonNull(cutoff,"cutoff")));
        if (ids.isEmpty()) return List.of();
        return named.query("""
                select resource_id, (status='STARTED' or completed_at>:cutoff or legal_hold_until>current_timestamp) as retained
                from usage_record where source_app_id=:app and tenant_id=:tenant
                and source_type=:source and resource_type=:resource and resource_id in (:ids)
                order by id for update
                """, parameters, (row,index) -> row.getBoolean("retained") ? row.getString("resource_id") : null)
                .stream().filter(Objects::nonNull).distinct().toList();
    }
    @Override public long deleteByResources(Long app, Long tenant, String source, String resource, List<String> ids, Instant cutoff) {
        var parameters = resources(app,tenant,source,resource,ids).addValue("cutoff",timestamp(Objects.requireNonNull(cutoff,"cutoff")));
        if(ids.isEmpty()) return 0;
        List<Long> recordIds = named.queryForList("""
                select id from usage_record where source_app_id=:app and tenant_id=:tenant
                and source_type=:source and resource_type=:resource and resource_id in (:ids)
                and status<>'STARTED' and completed_at<=:cutoff and (legal_hold_until is null or legal_hold_until<=current_timestamp)
                order by id for update
                """, parameters, Long.class);
        if (recordIds.isEmpty()) return 0;
        parameters.addValue("recordIds", recordIds);
        named.update("""
                delete from usage_measurement where source_app_id=:app and tenant_id=:tenant
                and record_id in (:recordIds)
                """, parameters);
        return named.update("""
                delete from usage_record where source_app_id=:app and tenant_id=:tenant
                and id in (:recordIds)
                """, parameters);
    }
    private static MapSqlParameterSource resources(Long app, Long tenant, String source, String resource, List<String> ids) {
        ExecutionScope.APP.validate(tenant,app);
        text(source,"sourceType"); text(resource,"resourceType");
        var copied = List.copyOf(Objects.requireNonNull(ids,"resourceIds")); copied.forEach(id -> text(id,"resourceId"));
        return new MapSqlParameterSource().addValue("app",app).addValue("tenant",tenant).addValue("source",source)
                .addValue("resource",resource).addValue("ids",copied);
    }
    private static void positive(Long value,String name) { if(value==null || value<=0) throw new IllegalArgumentException(name+" must be positive"); }
    private static void text(String value,String name) { if(value==null || value.isBlank()) throw new IllegalArgumentException(name+" must not be blank"); }
    private static Timestamp timestamp(Instant instant) { return instant==null?null:Timestamp.from(DatabaseTimestampPrecision.microseconds(instant)); }
    private record Start(UsageStatus status, Instant occurredAt) { }
}

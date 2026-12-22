package io.saasforge.fileparsing.adapter.retention;

import io.saasforge.asynctask.port.AsyncJobDeletionListener;
import io.saasforge.retention.port.RetentionReferenceGuard;
import io.saasforge.security.ExecutionScope;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** A held or deferred debug Run still needs its authoritative Job. No reverse owner locks under Job locks. */
public final class FileParseDebugJobRetentionGuard implements RetentionReferenceGuard, AsyncJobDeletionListener {
    private final JdbcTemplate jdbc;
    public FileParseDebugJobRetentionGuard(JdbcTemplate jdbc) { this.jdbc=java.util.Objects.requireNonNull(jdbc); }
    @Override public String targetCode() { return "async-job"; }
    @Override public boolean supports(String target) { return "async-job".equals(target) || "async-job-failed".equals(target); }
    @Override public Set<Long> blockedResourceIds(Long tenantId,Set<Long> ids,Instant now) {
        return ids.stream().filter(id -> retained(tenantId,null,id)).collect(Collectors.toUnmodifiableSet());
    }
    @Override public void beforeDelete(ExecutionScope scope,Long tenantId,Long sourceAppId,List<Long> ids) {
        if(scope!=ExecutionScope.APP) return;
        for(var id:ids) if(retained(tenantId,sourceAppId,id)) throw new IllegalStateException("DEBUG_RUN_RETAINS_JOB");
    }
    private boolean retained(Long tenantId,Long appId,Long jobId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from file_parse_debug_run r where r.tenant_id=? and (?::bigint is null or r.source_app_id=?)
                    and r.async_job_id=? and r.references_released_at is null)
                    or exists(select 1 from file_parse_flow_run f where f.tenant_id=? and (?::bigint is null or f.source_app_id=?)
                        and (f.parent_job_id=? or exists(select 1 from file_parse_flow_node n where n.tenant_id=f.tenant_id
                            and n.source_app_id=f.source_app_id and n.flow_run_id=f.id and n.current_job_id=?)
                            or exists(select 1 from file_parse_flow_attempt a where a.tenant_id=f.tenant_id
                                and a.source_app_id=f.source_app_id and a.flow_run_id=f.id and a.job_id=?)))
                """,Boolean.class,tenantId,appId,appId,jobId,tenantId,appId,appId,jobId,jobId,jobId));
    }
}

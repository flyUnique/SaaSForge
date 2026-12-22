package io.saasforge.fileparsing.adapter.retention;

import io.saasforge.asynctask.port.AsyncJobDeletionListener;
import io.saasforge.retention.port.RetentionReferenceGuard;
import io.saasforge.security.ExecutionScope;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

public final class ToolDebugJobRetentionGuard implements RetentionReferenceGuard,AsyncJobDeletionListener {
    private final JdbcTemplate jdbc;
    public ToolDebugJobRetentionGuard(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Override public String targetCode(){return "async-job";}
    @Override public boolean supports(String target){return "async-job".equals(target)||"async-job-failed".equals(target);}
    @Override public Set<Long> blockedResourceIds(Long tenant,Set<Long> ids,Instant now){return ids.stream().filter(id->retained(tenant,null,id)).collect(Collectors.toUnmodifiableSet());}
    @Override public void beforeDelete(ExecutionScope scope,Long tenant,Long app,List<Long> ids){if(scope==ExecutionScope.APP)for(Long id:ids)if(retained(tenant,app,id))throw new IllegalStateException("TOOL_DEBUG_RETAINS_JOB");}
    private boolean retained(Long tenant,Long app,Long id){return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from file_parse_tool_debug_run where tenant_id=? and (?::bigint is null or source_app_id=?) and async_job_id=? and references_released_at is null)",Boolean.class,tenant,app,app,id));}
}

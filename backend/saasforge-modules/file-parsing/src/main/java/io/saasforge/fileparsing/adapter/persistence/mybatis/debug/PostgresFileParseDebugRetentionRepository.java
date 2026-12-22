package io.saasforge.fileparsing.adapter.persistence.mybatis.debug;

import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.fileparsing.port.FileParseDebugRetentionRepository;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidate;
import io.saasforge.retention.core.RetentionCursor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

public final class PostgresFileParseDebugRetentionRepository implements FileParseDebugRetentionRepository {
    private final JdbcTemplate jdbc;
    public PostgresFileParseDebugRetentionRepository(JdbcTemplate jdbc) { this.jdbc=java.util.Objects.requireNonNull(jdbc); }
    @Override public List<RetentionCandidate> candidates(Scope s, boolean expected, Instant now, RetentionCursor cursor, int limit) {
        if(limit<1 || limit>1000) throw new IllegalArgumentException("bounded retention scan required");
        String query=expected ? """
                select r.id, min(a.action_at) eligible_at from file_parse_debug_case_revision r
                join file_parse_debug_case_action a on a.tenant_id=r.tenant_id and a.source_app_id=r.source_app_id
                    and a.case_id=r.case_id and (a.action_type='ARCHIVE' or (a.action_type='RETIRE' and a.revision_id=r.id))
                where r.tenant_id=? and r.source_app_id=? and exists(select 1 from file_parse_debug_staging s
                    where s.tenant_id=r.tenant_id and s.source_app_id=r.source_app_id and s.revision_id=r.id and s.role='EXPECTED' and s.state='PUBLISHED')
                group by r.id
                """ : """
                select id,retention_expires_at eligible_at from file_parse_debug_run
                where tenant_id=? and source_app_id=? and references_released_at is null
                    and state in ('COMPLETED','CANCELLED','ERROR') and retention_expires_at is not null
                """;
        return jdbc.query("select * from ("+query+") q where eligible_at<=? and (?::timestamptz is null or (eligible_at,id)>(?::timestamptz,?::bigint)) order by eligible_at,id limit ?",
                (r,n) -> new RetentionCandidate(r.getLong("id"),RetentionAction.DELETE,r.getTimestamp("eligible_at").toInstant()),
                s.tenantId(),s.sourceAppId(),ts(now),ts(cursor==null?null:cursor.eligibleAt()),ts(cursor==null?null:cursor.eligibleAt()),cursor==null?null:cursor.resourceId(),limit);
    }
    @Override public Closure closure(Scope s,List<Long> selectedRuns,List<Long> selectedRevisions) {
        var sources=new TreeSet<Long>(); var cases=new TreeSet<Long>(); var runs=new TreeSet<Long>(selectedRuns);
        var revisions=new TreeSet<Long>(selectedRevisions); var visited=new TreeSet<Long>(); var codes=new TreeSet<String>();
        // Follow only owned dependencies and resume ancestors. A shared Source/Case is a lock key,
        // not an invitation to traverse every historical or unrelated current owner referencing it.
        while(!visited.containsAll(runs)) {
            bounded(sources,cases,runs,codes);
            for(var id:List.copyOf(runs)) {
                if(!visited.add(id)) continue;
                runs.addAll(ids(s,"select resume_from_run_id from file_parse_debug_run where tenant_id=? and source_app_id=? and id=? and resume_from_run_id is not null",id));
                revisions.addAll(ids(s,"select revision_id from file_parse_debug_run_case where tenant_id=? and source_app_id=? and run_id=?",id));
                sources.addAll(ids(s,"select distinct source_request_id from file_parse_debug_run_source where tenant_id=? and source_app_id=? and run_id=?",id));
                sources.addAll(ids(s,"select distinct source_request_id from file_parse_debug_source_pin where tenant_id=? and source_app_id=? and owner_type='RUN' and owner_id=? and unbound_at is null",id));
                codes.addAll(jdbc.queryForList("select file_code from file_parse_debug_run_source where tenant_id=? and source_app_id=? and run_id=? and file_code is not null",String.class,s.tenantId(),s.sourceAppId(),id));
                codes.addAll(jdbc.queryForList("select file_code from file_parse_debug_source_pin where tenant_id=? and source_app_id=? and owner_type='RUN' and owner_id=? and unbound_at is null and file_code is not null",String.class,s.tenantId(),s.sourceAppId(),id));
                bounded(sources,cases,runs,codes);
            }
        }
        for(var id:revisions) {
            sources.addAll(ids(s,"select source_request_id from file_parse_debug_case_revision where tenant_id=? and source_app_id=? and id=?",id));
            cases.addAll(ids(s,"select case_id from file_parse_debug_case_revision where tenant_id=? and source_app_id=? and id=?",id));
            sources.addAll(ids(s,"select distinct source_request_id from file_parse_debug_source_pin where tenant_id=? and source_app_id=? and owner_type='REVISION' and owner_id=? and unbound_at is null",id));
            codes.addAll(jdbc.queryForList("select file_code from file_parse_debug_source_pin where tenant_id=? and source_app_id=? and owner_type='REVISION' and owner_id=? and unbound_at is null and file_code is not null",String.class,s.tenantId(),s.sourceAppId(),id));
            codes.addAll(jdbc.queryForList("select file_code from file_parse_debug_staging where tenant_id=? and source_app_id=? and revision_id=? and role='EXPECTED'",String.class,s.tenantId(),s.sourceAppId(),id));
            bounded(sources,cases,runs,codes);
        }
        for(var id:selectedRuns) {
            sources.addAll(ids(s,"select distinct unnest(source_request_ids) from file_parse_debug_staging where tenant_id=? and source_app_id=? and run_id=? and state<>'RECONCILING'",id));
            codes.addAll(jdbc.queryForList("select file_code from file_parse_debug_staging where tenant_id=? and source_app_id=? and run_id=? and state<>'RECONCILING'",String.class,s.tenantId(),s.sourceAppId(),id));
            bounded(sources,cases,runs,codes);
        }
        for(var source:sources) {
            codes.addAll(jdbc.queryForList("select distinct file_code from file_parse_artifact where tenant_id=? and source_app_id=? and request_id=? and file_code is not null limit 10001",String.class,s.tenantId(),s.sourceAppId(),source));
            bounded(sources,cases,runs,codes);
        }
        // Inbound live Run/reused-case pins are checked fresh by runDue/revisionDue/hasActiveDescendants
        // under these same Source/Case/Run locks. Admission/reuse must acquire them before creating refs.
        return new Closure(List.copyOf(sources),List.copyOf(cases),List.copyOf(runs),List.copyOf(codes));
    }
    private static void bounded(java.util.Set<Long> sources,java.util.Set<Long> cases,java.util.Set<Long> runs,java.util.Set<String> codes) {
        if(sources.size()>1000 || cases.size()>1000 || runs.size()>1000 || codes.size()>10000) throw new IllegalStateException("DEBUG_RETENTION_CLOSURE_LIMIT");
    }
    @Override public List<Long> fileIds(Scope s,List<String> codes) {
        var ids=new TreeSet<Long>();
        for(var code:codes.stream().filter(java.util.Objects::nonNull).distinct().toList()) ids.addAll(jdbc.queryForList(
                "select a.id from file_asset a where a.tenant_id=? and a.file_code=? and exists(select 1 from file_binding b where b.tenant_id=a.tenant_id and b.source_app_id=? and b.file_id=a.id)",Long.class,s.tenantId(),code,s.sourceAppId()));
        return List.copyOf(ids);
    }
    @Override public boolean runDue(Scope s,Long id,Instant now) {
        return exists(s,"select exists(select 1 from file_parse_debug_run where tenant_id=? and source_app_id=? and id=? and references_released_at is null and retention_expires_at<=? and completed_at is not null and retention_expires_at=completed_at+retention_seconds*interval '1 second')",id,ts(now));
    }
    @Override public boolean released(Scope s,Long id) {
        return exists(s,"select exists(select 1 from file_parse_debug_run where tenant_id=? and source_app_id=? and id=? and references_released_at is not null)",id);
    }
    @Override public boolean hasActiveDescendants(Scope s,Long id,Instant now) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from file_parse_debug_run r where r.tenant_id=? and r.source_app_id=? and r.resume_from_run_id=? and r.references_released_at is null)
                  or exists(select 1 from file_parse_debug_source_pin p join file_parse_debug_run_case c on c.tenant_id=p.tenant_id and c.source_app_id=p.source_app_id and c.id=p.dependency_id
                    where p.tenant_id=? and p.source_app_id=? and c.run_id=? and p.dependency_kind='REUSED_RUN_CASE' and p.unbound_at is null)
                  or exists(select 1 from file_parse_debug_staging where tenant_id=? and source_app_id=? and run_id=? and state not in ('PUBLISHED','OWNED_RECONCILING','RECONCILING'))
                  or exists(select 1 from file_parse_resource_lease where tenant_id=? and source_app_id=? and owner_type='DEBUG_RUN' and owner_id=? and state='ACTIVE' and lease_until>?)
                """,Boolean.class,s.tenantId(),s.sourceAppId(),id,s.tenantId(),s.sourceAppId(),id,s.tenantId(),s.sourceAppId(),id,s.tenantId(),s.sourceAppId(),id,ts(now)));
    }
    @Override public boolean revisionDue(Scope s,Long id,Instant now) {
        return exists(s,"""
                select exists(select 1 from file_parse_debug_case_revision r where r.tenant_id=? and r.source_app_id=? and r.id=?
                    and exists(select 1 from file_parse_debug_case_action a where a.tenant_id=r.tenant_id and a.source_app_id=r.source_app_id and a.case_id=r.case_id
                        and a.action_at<=? and (a.action_type='ARCHIVE' or (a.action_type='RETIRE' and a.revision_id=r.id)))
                    and not exists(select 1 from file_parse_debug_source_pin p where p.tenant_id=r.tenant_id and p.source_app_id=r.source_app_id and p.owner_type='REVISION' and p.owner_id=r.id and p.unbound_at is null)
                    and not exists(select 1 from file_parse_debug_run_case c join file_parse_debug_run u on u.tenant_id=c.tenant_id and u.source_app_id=c.source_app_id and u.id=c.run_id
                        where c.tenant_id=r.tenant_id and c.source_app_id=r.source_app_id and c.revision_id=r.id and u.references_released_at is null)
                    and not exists(select 1 from file_parse_debug_staging t where t.tenant_id=r.tenant_id and t.source_app_id=r.source_app_id and t.case_id=r.case_id and t.revision_id=r.id and t.state not in ('PUBLISHED','OWNED_RECONCILING','RECONCILING')))
                """,id,ts(now));
    }
    @Override public void markReleased(Scope s,Long id,Long jobId,Instant now) {
        if(!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("retention transaction required");
        if(jdbc.update("update file_parse_debug_run set references_released_at=?,retention_cleanup_job_id=? where tenant_id=? and source_app_id=? and id=? and references_released_at is null",
                ts(now),jobId,s.tenantId(),s.sourceAppId(),id)!=1) throw new IllegalStateException("DEBUG_RETENTION_FENCE_REJECTED");
    }
    private List<Long> ids(Scope s,String sql,Long id) { return jdbc.queryForList(sql+" limit 1001",Long.class,s.tenantId(),s.sourceAppId(),id); }
    private boolean exists(Scope s,String sql,Object... values) {
        var args=new ArrayList<Object>(); args.add(s.tenantId()); args.add(s.sourceAppId()); args.addAll(List.of(values));
        return Boolean.TRUE.equals(jdbc.queryForObject(sql,Boolean.class,args.toArray()));
    }
    private static Timestamp ts(Instant value) { return value==null?null:Timestamp.from(value); }
}

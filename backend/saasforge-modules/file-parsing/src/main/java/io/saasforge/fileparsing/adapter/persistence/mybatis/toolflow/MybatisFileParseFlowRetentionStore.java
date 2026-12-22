package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.adapter.toolflow.retention.FileParseFlowRetentionContributor;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeRetentionProbe;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidate;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionResourceScope;
import io.saasforge.retention.port.RetentionHoldLookup;
import io.saasforge.retention.port.RetentionResourceLock;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Technical facts only. Business candidates, review history, Stage receipts and File objects are never deleted here. */
public final class MybatisFileParseFlowRetentionStore implements FileParseFlowRetentionContributor.Store {
    private static final String TERMINAL="('SUCCEEDED','FAILED','CANCELLED')";
    private static final String DUE="""
            (f.production_request_id is not null and exists(
                select 1 from file_parse_request r join file_parse_profile_version v on v.id=r.profile_version_id
                    and v.app_id=r.source_app_id and v.profile_id=r.profile_id
                where r.tenant_id=f.tenant_id and r.source_app_id=f.source_app_id and r.id=f.production_request_id
                    and r.status in ('ACCEPTED','PARTIALLY_ACCEPTED','REJECTED','CANCELLED','FAILED')
                    and r.terminal_at is not null and v.status in ('PUBLISHED','RETIRED') and v.published_at is not null
                    and r.terminal_at+(v.retention_policy->>'intermediateDays')::integer*interval '24 hours'<=?))
            or (f.debug_run_id is not null and exists(select 1 from file_parse_debug_run r
                where r.tenant_id=f.tenant_id and r.source_app_id=f.source_app_id and r.id=f.debug_run_id
                    and r.state in ('COMPLETED','CANCELLED','ERROR') and r.retention_expires_at is not null and r.retention_expires_at<=?))
            """;
    private final FileParseFlowPersistenceSupport s;
    private final RetentionHoldLookup holds;
    private final RetentionResourceLock resources;
    private final FileParseFlowNativeRetentionProbe nativeFacts;
    public MybatisFileParseFlowRetentionStore(FileParseFlowPersistenceSupport support,RetentionHoldLookup holds,
            RetentionResourceLock resources,FileParseFlowNativeRetentionProbe nativeFacts) {
        this.s=Objects.requireNonNull(support);this.holds=Objects.requireNonNull(holds);
        this.resources=Objects.requireNonNull(resources);this.nativeFacts=Objects.requireNonNull(nativeFacts);
    }
    @Override public RetentionCandidateBatch candidates(RetentionCleanupContext context,RetentionCursor cursor,int limit) {
        scope(context);
        if(limit<1||limit>FileParseFlowRetentionContributor.MAX_BATCH_SIZE) throw new IllegalArgumentException("FLOW_RETENTION_BATCH_INVALID");
        var cutoff=ts(context.cutoff());
        var values=s.jdbc.query("select f.id,f.updated_at from file_parse_flow_run f where f.tenant_id=? and f.source_app_id=? and f.state in "+TERMINAL
                        +" and ("+DUE+") and (?::timestamptz is null or (f.updated_at,f.id)>(?::timestamptz,?::bigint)) order by f.updated_at,f.id limit ?",
                (row,n)->new RetentionCandidate(row.getLong("id"),RetentionAction.DELETE,row.getTimestamp("updated_at").toInstant()),
                context.tenantId(),context.sourceAppId(),cutoff,cutoff,ts(cursor==null?null:cursor.eligibleAt()),ts(cursor==null?null:cursor.eligibleAt()),cursor==null?null:cursor.resourceId(),limit);
        if(values.isEmpty()) return RetentionCandidateBatch.empty();
        var last=values.getLast();return new RetentionCandidateBatch(values,new RetentionCursor(last.eligibleAt(),last.resourceId()),values.size()==limit);
    }
    @Override public long deleteEligible(RetentionCleanupContext context,List<Long> flowIds) {
        scope(context);
        if(!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("FLOW_RETENTION_TRANSACTION_REQUIRED");
        if(context.dryRun()) return 0;
        if(context.currentJobId()==null||context.currentJobId()<1||flowIds==null||flowIds.isEmpty()||flowIds.size()>FileParseFlowRetentionContributor.MAX_BATCH_SIZE
                ||flowIds.stream().anyMatch(id->id==null||id<1)) throw new IllegalArgumentException("FLOW_RETENTION_EXECUTION_REQUIRED");
        long count=0;for(var id:flowIds.stream().distinct().sorted().toList()) if(deleteOne(context,id)) count++;return count;
    }
    private boolean deleteOne(RetentionCleanupContext context,Long id) {
        var scope=new FileParseFlowScope(context.tenantId(),context.sourceAppId());
        var before=s.runs.scoped(scope,id);if(before==null) return false;
        var sourceIds=before.productionRequestId==null?debugSources(scope,before.debugRunId):List.of(before.productionRequestId);
        resources.lockResource(scope.tenantId(),scope.sourceAppId(),FileParseFlowRetentionContributor.TARGET_CODE);
        resources.lockResource(scope.tenantId(),scope.sourceAppId(),"file-parse-request");
        if(before.debugRunId!=null) resources.lockResource(scope.tenantId(),scope.sourceAppId(),"file-parse-debug-run");
        resources.lockResource(scope.tenantId(),scope.sourceAppId(),"file-internal-upload");
        for(var source:sourceIds) if(s.jdbc.queryForList("select id from file_parse_request where tenant_id=? and source_app_id=? and id=? for update",Long.class,scope.tenantId(),scope.sourceAppId(),source).isEmpty()) return false;
        if(before.productionRequestId!=null) {
            if(before.unitId!=null) s.row("file_parse_execution_unit","id",before.unitId,scope,true);
            if(before.originalRootUnitId!=null&&!before.originalRootUnitId.equals(before.unitId)) s.row("file_parse_execution_unit","id",before.originalRootUnitId,scope,true);
        } else {
            var caseIds=s.jdbc.queryForList("select v.case_id from file_parse_debug_case_revision v join file_parse_debug_run_case c on c.tenant_id=v.tenant_id and c.source_app_id=v.source_app_id and c.revision_id=v.id where c.tenant_id=? and c.source_app_id=? and c.id=?",Long.class,scope.tenantId(),scope.sourceAppId(),before.runCaseId);
            if(caseIds.size()!=1) return false;
            s.row("file_parse_debug_case","id",caseIds.getFirst(),scope,true);
            s.row("file_parse_debug_run","id",before.debugRunId,scope,true);
            s.row("file_parse_debug_run_case","id",before.runCaseId,scope,true);
            if(!sourceIds.equals(debugSources(scope,before.debugRunId))) return false;
        }
        s.jdbc.queryForList("select id from file_parse_flow_run where tenant_id=? and source_app_id=? and id=? for update",Long.class,scope.tenantId(),scope.sourceAppId(),id);
        var run=s.runs.scoped(scope,id);if(run==null||!due(context,id)) return false;
        if(held(context,FileParseFlowRetentionContributor.TARGET_CODE,Set.of(id))||held(context,"file-parse-request",Set.copyOf(sourceIds))
                ||run.debugRunId!=null&&held(context,"file-parse-debug-run",Set.of(run.debugRunId))) return false;
        if(referenced(scope,run)||activeJobs(scope,run)) return false;
        try {if(nativeFacts.hasUnresolved(new FileParseFlowRunRef(scope,id))) return false;}
        catch(RuntimeException unavailable) {return false;}
        var files=s.jdbc.queryForList("select distinct reference_id from file_parse_flow_dependency where tenant_id=? and source_app_id=? and flow_run_id=? and reference_kind='FILE' order by reference_id limit 100001",Long.class,scope.tenantId(),scope.sourceAppId(),id);
        if(run.debugRunId!=null) {
            var sourceFiles=s.jdbc.queryForList("""
                    select a.id from file_asset a where a.tenant_id=? and a.file_code in (
                        select p.file_code from file_parse_debug_source_pin p where p.tenant_id=? and p.source_app_id=?
                            and p.owner_type='RUN' and p.owner_id=? and p.unbound_at is null and p.file_code is not null
                        union select v.expected_file_code from file_parse_debug_case_revision v join file_parse_debug_run_case c
                            on c.tenant_id=v.tenant_id and c.source_app_id=v.source_app_id and c.revision_id=v.id
                            where c.tenant_id=? and c.source_app_id=? and c.id=?) order by a.id limit 100001
                    """,Long.class,scope.tenantId(),scope.tenantId(),scope.sourceAppId(),run.debugRunId,scope.tenantId(),scope.sourceAppId(),run.runCaseId);
            if(sourceFiles.size()>100000) return false;
            files=java.util.stream.Stream.concat(files.stream(),sourceFiles.stream()).distinct().sorted().toList();
        }
        if(files.size()>100000) return false;
        for(int offset=0;offset<files.size();offset+=1000) if(held(context,"file-internal-upload",Set.copyOf(files.subList(offset,Math.min(files.size(),offset+1000))))) return false;
        // The existing immutability trigger admits deletion only for this exact owned retention Flow.
        var prior=s.jdbc.queryForObject("select current_setting('saasforge.file_parse_flow_retention_run',true)",String.class);
        s.jdbc.queryForObject("select set_config('saasforge.file_parse_flow_retention_run',?,true)",String.class,id.toString());
        // One Flow is bounded by the compiled node/output budgets. Delete it atomically, never expose partial proof retirement.
        for(var table:List.of("file_parse_flow_dependency","file_parse_flow_item","file_parse_flow_decision","file_parse_flow_attempt","file_parse_flow_node"))
            s.jdbc.update("delete from "+table+" where tenant_id=? and source_app_id=? and flow_run_id=?",scope.tenantId(),scope.sourceAppId(),id);
        boolean deleted=s.jdbc.update("delete from file_parse_flow_run where tenant_id=? and source_app_id=? and id=?",scope.tenantId(),scope.sourceAppId(),id)==1;
        s.jdbc.queryForObject("select set_config('saasforge.file_parse_flow_retention_run',?,true)",String.class,prior==null?"":prior);
        return deleted;
    }
    private boolean due(RetentionCleanupContext context,Long id) {
        return Boolean.TRUE.equals(s.jdbc.queryForObject("select exists(select 1 from file_parse_flow_run f where f.tenant_id=? and f.source_app_id=? and f.id=? and f.state in "+TERMINAL+" and ("+DUE+"))",Boolean.class,context.tenantId(),context.sourceAppId(),id,ts(context.cutoff()),ts(context.cutoff())));
    }
    private boolean referenced(FileParseFlowScope scope,FileParseFlowRunEntity run) {
        if(Boolean.TRUE.equals(s.jdbc.queryForObject("""
                select exists(select 1 from file_parse_flow_dependency d where d.tenant_id=? and d.source_app_id=? and d.flow_run_id<>?
                    and ((d.reference_kind='FLOW_RUN' and d.reference_id=?) or (d.reference_kind='FLOW_ATTEMPT' and d.reference_id in
                        (select id from file_parse_flow_attempt where tenant_id=? and source_app_id=? and flow_run_id=?))))
                """,Boolean.class,scope.tenantId(),scope.sourceAppId(),run.id,run.id,scope.tenantId(),scope.sourceAppId(),run.id))) return true;
        if(run.productionRequestId!=null) return Boolean.TRUE.equals(s.jdbc.queryForObject("""
                select exists(select 1 from file_parse_debug_source_pin where tenant_id=? and source_app_id=? and source_request_id=? and unbound_at is null)
                    or exists(select 1 from file_parse_candidate_item where tenant_id=? and source_app_id=? and request_id=? and state in ('DRAFT','READY'))
                    or exists(select 1 from file_parse_checkpoint where tenant_id=? and source_app_id=? and request_id=? and state='OPEN')
                """,Boolean.class,scope.tenantId(),scope.sourceAppId(),run.productionRequestId,scope.tenantId(),scope.sourceAppId(),run.productionRequestId,scope.tenantId(),scope.sourceAppId(),run.productionRequestId));
        return Boolean.TRUE.equals(s.jdbc.queryForObject("""
                select exists(select 1 from file_parse_debug_run where tenant_id=? and source_app_id=? and resume_from_run_id=? and references_released_at is null)
                    or exists(select 1 from file_parse_debug_source_pin p join file_parse_debug_run_case c on c.tenant_id=p.tenant_id and c.source_app_id=p.source_app_id and c.id=p.dependency_id
                        where p.tenant_id=? and p.source_app_id=? and c.run_id=? and p.dependency_kind='REUSED_RUN_CASE' and p.unbound_at is null)
                """,Boolean.class,scope.tenantId(),scope.sourceAppId(),run.debugRunId,scope.tenantId(),scope.sourceAppId(),run.debugRunId));
    }
    private boolean activeJobs(FileParseFlowScope scope,FileParseFlowRunEntity run) {
        return Boolean.TRUE.equals(s.jdbc.queryForObject("""
                select exists(select 1 from async_job j where j.tenant_id=? and j.source_app_id=? and j.execution_scope='APP' and j.status not in ('SUCCEEDED','FAILED','CANCELLED')
                    and (j.job_id=? or j.job_id in (select current_job_id from file_parse_flow_node where tenant_id=? and source_app_id=? and flow_run_id=?)
                        or j.job_id in (select job_id from file_parse_flow_attempt where tenant_id=? and source_app_id=? and flow_run_id=?)))
                """,Boolean.class,scope.tenantId(),scope.sourceAppId(),run.parentJobId,scope.tenantId(),scope.sourceAppId(),run.id,scope.tenantId(),scope.sourceAppId(),run.id));
    }
    private List<Long> debugSources(FileParseFlowScope scope,Long runId) {
        var values=s.jdbc.queryForList("""
                select source_request_id from file_parse_debug_run_source where tenant_id=? and source_app_id=? and run_id=?
                union select source_request_id from file_parse_debug_source_pin where tenant_id=? and source_app_id=?
                    and owner_type='RUN' and owner_id=? and unbound_at is null order by source_request_id limit 1001
                """,Long.class,scope.tenantId(),scope.sourceAppId(),runId,scope.tenantId(),scope.sourceAppId(),runId);
        if(values.size()>1000) throw new IllegalStateException("FLOW_RETENTION_SOURCE_BUDGET");return List.copyOf(values);
    }
    private boolean held(RetentionCleanupContext context,String target,Set<Long> ids) {return !ids.isEmpty()&&!holds.heldResourceIds(context,target,ids,s.clock.instant()).isEmpty();}
    private static void scope(RetentionCleanupContext context) {if(Objects.requireNonNull(context).resourceScope()!=RetentionResourceScope.APP) throw new IllegalArgumentException("FLOW_RETENTION_APP_REQUIRED");}
    private static Timestamp ts(Instant instant) {return instant==null?null:Timestamp.from(instant);}
}

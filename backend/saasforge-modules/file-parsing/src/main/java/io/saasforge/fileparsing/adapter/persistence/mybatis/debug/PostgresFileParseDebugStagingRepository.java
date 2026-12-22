package io.saasforge.fileparsing.adapter.persistence.mybatis.debug;

import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.fileparsing.core.debug.FileParseDebugStaging;
import io.saasforge.fileparsing.core.debug.FileParseDebugStaging.Role;
import io.saasforge.fileparsing.core.debug.FileParseDebugStaging.State;
import io.saasforge.fileparsing.port.FileParseDebugStagingRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class PostgresFileParseDebugStagingRepository implements FileParseDebugStagingRepository {
    private final JdbcTemplate jdbc;
    public PostgresFileParseDebugStagingRepository(JdbcTemplate jdbc) { this.jdbc=Objects.requireNonNull(jdbc); }
    @Override public void lockExistingSourceRequests(Scope scope,List<Long> ids) {
        transaction();
        for(var id:ids.stream().distinct().sorted().toList()) jdbc.queryForList(
                "select id from file_parse_request where tenant_id=? and source_app_id=? and id=? for update",Long.class,scope.tenantId(),scope.sourceAppId(),id);
    }
    @Override public List<Long> sourceFileIds(Scope s,List<Long> requestIds) {
        if(requestIds.isEmpty()) return List.of();
        if(requestIds.size()>1000) throw new IllegalArgumentException("bounded source Hold lookup required");
        var ids="{"+String.join(",",requestIds.stream().distinct().map(String::valueOf).toList())+"}";
        return jdbc.queryForList("""
                select distinct a.id from file_asset a where a.tenant_id=? and a.file_code in (
                    select p.file_code from file_parse_debug_source_pin p where p.tenant_id=? and p.source_app_id=?
                        and p.source_request_id=any(?::bigint[]) and p.dependency_kind='ARTIFACT' and p.file_code is not null
                    union select f.file_code from file_parse_artifact f where f.tenant_id=? and f.source_app_id=? and f.request_id=any(?::bigint[]))
                """,Long.class,s.tenantId(),s.tenantId(),s.sourceAppId(),ids,s.tenantId(),s.sourceAppId(),ids);
    }
    @Override public long reservedRunBytes(Scope scope,Long runId) {
        transaction();
        return Objects.requireNonNull(jdbc.queryForObject("""
                select greatest(r.output_bytes,
                    coalesce((select sum(s.size_bytes) from file_parse_debug_staging s
                        where s.tenant_id=r.tenant_id and s.source_app_id=r.source_app_id and s.run_id=r.id),0)
                    +coalesce((select sum(c.output_bytes) from file_parse_debug_run_case c
                        where c.tenant_id=r.tenant_id and c.source_app_id=r.source_app_id and c.run_id=r.id
                            and c.reused_from_run_case_id is not null),0))
                from file_parse_debug_run r where r.tenant_id=? and r.source_app_id=? and r.id=?
                """,Long.class,scope.tenantId(),scope.sourceAppId(),runId));
    }
    @Override public void insert(FileParseDebugStaging v) {
        transaction();
        var t=v.execution().tenantContext(); var a=v.execution().appContext();
        jdbc.update("""
                insert into file_parse_debug_staging(id,tenant_id,source_app_id,case_id,revision_id,source_request_ids,
                    owner_version,run_id,run_case_id,async_job_id,generation,attempt,lease_token,lease_until,role,
                    file_id,file_code,digest,size_bytes,tenant_code,tenant_type,tenant_name,tenant_version,app_code,app_name,app_version,
                    execution_type,execution_reference,requested_by,hard_deadline,created_at,state,version_no,next_cleanup_at,flow_attempt_id,flow_output_snapshot,flow_output_digest,flow_upload_acknowledged_at)
                values(?,?,?,?,?,?::bigint[],?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,'SYSTEM',?,?,?,?,?,?,?,?,?::jsonb,?,?)
                """,v.id(),v.scope().tenantId(),v.scope().sourceAppId(),v.caseId(),v.revisionId(),
                "{"+String.join(",",v.sourceRequestIds().stream().map(String::valueOf).toList())+"}",v.ownerVersion(),v.runId(),v.runCaseId(),v.asyncJobId(),
                v.generation(),v.attempt(),v.leaseToken(),ts(v.leaseUntil()),v.role().name(),v.fileId(),v.fileCode(),v.digest(),v.sizeBytes(),
                t.tenantCode(),t.tenantType(),t.tenantName(),t.tenantVersion(),a.appCode(),a.appName(),a.appVersion(),
                v.execution().executionReference(),v.requestedBy(),ts(v.hardDeadline()),ts(v.createdAt()),v.state().name(),v.version(),ts(v.nextCleanupAt()),v.flowAttemptId(),v.flowOutputSnapshot()==null?null:v.flowOutputSnapshot().toString(),v.flowOutputDigest(),ts(v.flowUploadAcknowledgedAt()));
    }
    @Override public void bindFlowOutput(Scope scope,Long stagingId,Long attemptId,tools.jackson.databind.JsonNode supplied) {
        transaction();
        var snapshot=io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.json(supplied,262144);
        if (!snapshot.isObject()) throw new IllegalArgumentException("DEBUG_FLOW_NATIVE_FILE_SNAPSHOT_INVALID");
        var current=jdbc.query("select * from file_parse_debug_staging where tenant_id=? and source_app_id=? and id=? for update",this::read,
                scope.tenantId(),scope.sourceAppId(),stagingId).stream().findFirst().orElseThrow();
        if (!Objects.equals(current.flowAttemptId(),attemptId)) throw new IllegalStateException("DEBUG_FLOW_NATIVE_FILE_ORIGIN_CHANGED");
        if (current.flowOutputSnapshot()!=null) {
            if (!current.flowOutputSnapshot().equals(snapshot)) throw new IllegalStateException("DEBUG_FLOW_NATIVE_FILE_SNAPSHOT_IMMUTABLE");
            return;
        }
        if (jdbc.update("""
                update file_parse_debug_staging set flow_output_snapshot=?::jsonb,flow_output_digest=?
                where tenant_id=? and source_app_id=? and id=? and flow_attempt_id=? and state='RESERVED' and flow_output_snapshot is null
                """,snapshot.toString(),io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(snapshot),
                scope.tenantId(),scope.sourceAppId(),stagingId,attemptId)!=1) throw new IllegalStateException("DEBUG_FLOW_NATIVE_FILE_SNAPSHOT_FENCE_CHANGED");
    }
    @Override public Optional<FileParseDebugStaging> find(Scope s,String fileCode,boolean lock) {
        if(lock) transaction();
        return jdbc.query("select * from file_parse_debug_staging where tenant_id=? and source_app_id=? and file_code=?"+(lock?" for update":""),
                this::read,s.tenantId(),s.sourceAppId(),fileCode).stream().findFirst();
    }
    @Override public Optional<FileParseDebugStaging> find(Scope s,Long id) {
        return jdbc.query("select * from file_parse_debug_staging where tenant_id=? and source_app_id=? and id=?",this::read,s.tenantId(),s.sourceAppId(),id).stream().findFirst();
    }
    @Override public List<FileParseDebugStaging> candidates(Scope s,Instant now,Instant afterTime,Long afterId,int limit) {
        if(limit<1 || limit>1000) throw new IllegalArgumentException("bounded staging scan required");
        return jdbc.query("""
                select * from file_parse_debug_staging where tenant_id=? and source_app_id=? and state<>'PUBLISHED'
                    and next_cleanup_at<=? and (?::timestamptz is null or (next_cleanup_at,id)>(?::timestamptz,?::bigint))
                order by next_cleanup_at,id limit ?
                """,this::read,s.tenantId(),s.sourceAppId(),ts(now),ts(afterTime),ts(afterTime),afterId,limit);
    }
    @Override public boolean publishedDeletionAuthorized(FileParseDebugStaging v,Instant now) {
        var s=v.scope();
        if(v.runId()!=null) return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from file_parse_debug_run r join file_parse_debug_run_case c
                    on c.tenant_id=r.tenant_id and c.source_app_id=r.source_app_id and c.run_id=r.id
                    where r.tenant_id=? and r.source_app_id=? and r.id=? and c.id=? and c.revision_id=? and r.async_job_id=?
                    and r.state in ('COMPLETED','CANCELLED','ERROR') and r.retention_cleanup_job_id is not null
                    and r.references_released_at>=r.retention_expires_at and r.references_released_at<=?
                    and r.retention_expires_at=r.completed_at+r.retention_seconds*interval '1 second'
                    and c.reused_from_run_case_id is null and ((c.output_file_code=? and c.output_digest=?) or (c.diff_file_code=? and c.diff_digest=?)
                        or exists(select 1 from file_parse_debug_technical_file t where t.tenant_id=c.tenant_id and t.source_app_id=c.source_app_id
                            and t.run_id=c.run_id and t.run_case_id=c.id and t.file_code=? and t.digest=? and t.file_id=? and t.role=?))
                    and not exists(select 1 from file_parse_debug_source_pin p where p.tenant_id=r.tenant_id and p.source_app_id=r.source_app_id
                        and p.file_code=? and p.unbound_at is null))
                """,Boolean.class,s.tenantId(),s.sourceAppId(),v.runId(),v.runCaseId(),v.revisionId(),v.asyncJobId(),ts(now),v.fileCode(),v.digest(),v.fileCode(),v.digest(),v.fileCode(),v.digest(),v.fileId(),v.role().name(),v.fileCode()));
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from file_parse_debug_case_revision r where r.tenant_id=? and r.source_app_id=?
                    and r.id=? and r.case_id=? and r.expected_file_code=? and r.expected_digest=?
                    and exists(select 1 from file_parse_debug_case_action a where a.tenant_id=r.tenant_id and a.source_app_id=r.source_app_id
                        and a.case_id=r.case_id and a.action_at<=? and (a.action_type='ARCHIVE' or (a.action_type='RETIRE' and a.revision_id=r.id)))
                    and not exists(select 1 from file_parse_debug_source_pin p where p.tenant_id=r.tenant_id and p.source_app_id=r.source_app_id
                        and p.unbound_at is null and ((p.owner_type='REVISION' and p.owner_id=r.id) or p.file_code=r.expected_file_code))
                    and not exists(select 1 from file_parse_debug_run_case c join file_parse_debug_run u
                        on u.tenant_id=c.tenant_id and u.source_app_id=c.source_app_id and u.id=c.run_id
                        where c.tenant_id=r.tenant_id and c.source_app_id=r.source_app_id and c.revision_id=r.id and u.references_released_at is null))
                """,Boolean.class,s.tenantId(),s.sourceAppId(),v.revisionId(),v.caseId(),v.fileCode(),v.digest(),ts(now)));
    }
    @Override public boolean beginOwnedDeletion(FileParseDebugStaging v,Instant next,Long jobId,Instant now) {
        transaction();
        if(v.state()!=State.PUBLISHED || jobId==null || !publishedDeletionAuthorized(v,now)) return false;
        return changeState(v,State.OWNED_RECONCILING,next,jobId,now);
    }
    @Override public boolean reclaimOcrOutput(FileParseDebugStaging previous, int attempt, String leaseToken, Instant leaseUntil) {
        transaction();
        return jdbc.update("""
                update file_parse_debug_staging set attempt=?,lease_token=?,lease_until=?,version_no=version_no+1
                where tenant_id=? and source_app_id=? and id=? and version_no=? and role='OCR_RAW'
                    and flow_attempt_id is null and state in ('RESERVED','UPLOADING','UPLOADED')
                """, attempt,leaseToken,ts(leaseUntil),previous.scope().tenantId(),previous.scope().sourceAppId(),
                previous.id(),previous.version())==1;
    }
    @Override public boolean transition(FileParseDebugStaging v,State state,Instant next,Long cleanupJobId,Instant now) {
        transaction();
        if(state==State.OWNED_RECONCILING && (v.state()!=State.OWNED_RECONCILING || !publishedDeletionAuthorized(v,now))) return false;
        return changeState(v,state,next,cleanupJobId,now);
    }
    private boolean changeState(FileParseDebugStaging v,State state,Instant next,Long cleanupJobId,Instant now) {
        return jdbc.update("""
                update file_parse_debug_staging set state=?,version_no=version_no+1,next_cleanup_at=?,
                    cleanup_job_id=coalesce(?,cleanup_job_id),last_cleanup_at=case when ?::bigint is null then last_cleanup_at else ? end,
                    flow_upload_acknowledged_at=case when flow_attempt_id is not null and ?='UPLOADED'
                        then coalesce(flow_upload_acknowledged_at,?::timestamptz) else flow_upload_acknowledged_at end
                where tenant_id=? and source_app_id=? and id=? and version_no=? and state=?
                """,state.name(),ts(next),cleanupJobId,cleanupJobId,ts(now),state.name(),ts(now),v.scope().tenantId(),v.scope().sourceAppId(),v.id(),v.version(),v.state().name())==1;
    }
    private FileParseDebugStaging read(ResultSet r,int row) throws SQLException {
        var scope=new Scope(r.getLong("tenant_id"),r.getLong("source_app_id"));
        var actor=SecurityContext.systemExecution(new TenantContext(scope.tenantId(),r.getString("tenant_code"),r.getString("tenant_type"),r.getString("tenant_name"),r.getLong("tenant_version")),
                new AppContext(scope.sourceAppId(),r.getString("app_code"),r.getString("app_name"),r.getLong("app_version")),null,r.getString("execution_reference"));
        return new FileParseDebugStaging(r.getLong("id"),scope,r.getLong("case_id"),r.getLong("revision_id"),
                Arrays.asList((Long[])r.getArray("source_request_ids").getArray()),r.getLong("owner_version"),nullable(r,"run_id"),nullable(r,"run_case_id"),nullable(r,"async_job_id"),
                nullable(r,"generation"),(Integer)r.getObject("attempt"),r.getString("lease_token"),instant(r,"lease_until"),Role.valueOf(r.getString("role")),
                r.getLong("file_id"),r.getString("file_code"),r.getString("digest"),r.getLong("size_bytes"),actor,r.getLong("requested_by"),instant(r,"hard_deadline"),
                instant(r,"created_at"),State.valueOf(r.getString("state")),r.getLong("version_no"),instant(r,"next_cleanup_at"),nullable(r,"flow_attempt_id"),r.getString("flow_output_snapshot")==null?null:
                io.saasforge.common.json.JsonContractSupport.strictMapper().readTree(r.getString("flow_output_snapshot")),r.getString("flow_output_digest"),
                r.getTimestamp("flow_upload_acknowledged_at")==null?null:r.getTimestamp("flow_upload_acknowledged_at").toInstant());
    }
    private static Long nullable(ResultSet r,String name) throws SQLException { return (Long)r.getObject(name); }
    private static Instant instant(ResultSet r,String name) throws SQLException { return r.getTimestamp(name).toInstant(); }
    private static Timestamp ts(Instant value) { return value==null?null:Timestamp.from(value); }
    private static void transaction() { if(!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("DEBUG_STAGING_TRANSACTION_REQUIRED"); }
}

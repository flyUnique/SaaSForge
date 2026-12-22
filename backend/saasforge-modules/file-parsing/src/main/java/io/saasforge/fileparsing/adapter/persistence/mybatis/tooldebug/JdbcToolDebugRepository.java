package io.saasforge.fileparsing.adapter.persistence.mybatis.tooldebug;

import io.saasforge.fileparsing.core.tooldebug.ToolDebugScope;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.Artifact;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.FileState;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.NativeCall;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.Run;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.Session;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.Staging;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.State;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import tools.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Every owner query carries App, tenant and requester. SQL never infers a default scope. */
public final class JdbcToolDebugRepository implements ToolDebugRepository {
    private static final String SCOPE="tenant_id=? and source_app_id=? and requested_by=?";
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    public JdbcToolDebugRepository(JdbcTemplate jdbc, ObjectMapper json) { this.jdbc=Objects.requireNonNull(jdbc); this.json=io.saasforge.common.json.JsonContractSupport.strictCopy(Objects.requireNonNull(json)); }
    @Override public void insertSession(Session s) {
        jdbc.update("insert into file_parse_tool_debug_session(id,tenant_id,source_app_id,requested_by,tool_code,tool_version,implementation_digest,created_at,expires_at) values(?,?,?,?,?,?,?,?,?)",
                s.id(),s.scope().tenantId(),s.scope().sourceAppId(),s.scope().requestedBy(),s.toolCode(),s.toolVersion(),s.implementationDigest(),ts(s.createdAt()),ts(s.expiresAt()));
    }
    @Override public Optional<Session> session(ToolDebugScope s, Long id, boolean lock) {
        return one("select * from file_parse_tool_debug_session where "+SCOPE+" and id=?"+(lock?" for update":""),this::session,s.tenantId(),s.sourceAppId(),s.requestedBy(),id);
    }
    @Override public void insertRun(Run r) {
        jdbc.update("""
                insert into file_parse_tool_debug_run(id,tenant_id,source_app_id,requested_by,session_id,tool_code,tool_version,implementation_digest,
                    idempotency_key,command,command_digest,async_job_id,state,created_at,deadline,job_attempt,version_no,input_artifact_id)
                values(?,?,?,?,?,?,?,?,?,?::jsonb,?,?,?,?,?,?,?,?)
                """,r.id(),r.scope().tenantId(),r.scope().sourceAppId(),r.scope().requestedBy(),r.sessionId(),r.toolCode(),r.toolVersion(),r.implementationDigest(),
                r.idempotencyKey(),boundedJson(r.command()),r.commandDigest(),r.asyncJobId(),r.state().name(),ts(r.createdAt()),ts(r.deadline()),r.jobAttempt(),r.versionNo(),r.inputArtifactId());
    }
    @Override public Optional<Run> run(ToolDebugScope s,Long id,boolean lock) { return one("select * from file_parse_tool_debug_run where "+SCOPE+" and id=?"+(lock?" for update":""),this::run,s.tenantId(),s.sourceAppId(),s.requestedBy(),id); }
    @Override public Optional<Run> byKey(ToolDebugScope s,Long session,String key) { return one("select * from file_parse_tool_debug_run where "+SCOPE+" and session_id=? and idempotency_key=?",this::run,s.tenantId(),s.sourceAppId(),s.requestedBy(),session,key); }
    @Override public boolean updateRun(Run b,Run a) {
        if (!b.id().equals(a.id()) || !b.scope().equals(a.scope()) || !b.commandDigest().equals(a.commandDigest()) || a.versionNo()!=b.versionNo()+1) throw new IllegalArgumentException("TOOL_DEBUG_RUN_CAS_INVALID");
        return jdbc.update("""
                update file_parse_tool_debug_run set state=?,started_at=?,finished_at=?,error_code=?,output_artifact_id=?,job_attempt=?,version_no=?,retention_expires_at=?,references_released_at=?,cleanup_job_id=?,local_recovery_attempts=?
                where tenant_id=? and source_app_id=? and requested_by=? and id=? and version_no=? and state=?
                """,a.state().name(),ts(a.startedAt()),ts(a.finishedAt()),a.errorCode(),a.outputArtifactId(),a.jobAttempt(),a.versionNo(),ts(a.retentionExpiresAt()),ts(a.referencesReleasedAt()),a.cleanupJobId(),a.localRecoveryAttempts(),
                b.scope().tenantId(),b.scope().sourceAppId(),b.scope().requestedBy(),b.id(),b.versionNo(),b.state().name())==1;
    }
    @Override public void insertArtifact(Artifact a) { jdbc.update("""
            insert into file_parse_tool_debug_artifact(id,tenant_id,source_app_id,requested_by,session_id,run_id,role,parent_artifact_id,file_id,file_code,filename,content_type,size_bytes,digest,execution_reference,created_at)
            values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """,a.id(),a.scope().tenantId(),a.scope().sourceAppId(),a.scope().requestedBy(),a.sessionId(),a.runId(),a.role(),a.parentArtifactId(),a.fileId(),a.fileCode(),a.filename(),a.contentType(),a.sizeBytes(),a.digest(),a.executionReference(),ts(a.createdAt())); }
    @Override public Optional<Artifact> artifact(ToolDebugScope s,Long id) { return one("select * from file_parse_tool_debug_artifact where "+SCOPE+" and id=?",this::artifact,s.tenantId(),s.sourceAppId(),s.requestedBy(),id); }
    @Override public Optional<Artifact> ownedArtifactByCode(ToolDebugScope s,String code){return one("select * from file_parse_tool_debug_artifact where "+SCOPE+" and file_code=?",this::artifact,s.tenantId(),s.sourceAppId(),s.requestedBy(),code);}
    @Override public boolean hasArtifactConsumers(ToolDebugScope s,Long id){return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from file_parse_tool_debug_run where "+SCOPE+" and input_artifact_id=? and references_released_at is null)",Boolean.class,s.tenantId(),s.sourceAppId(),s.requestedBy(),id));}
    @Override public Optional<Artifact> sessionInput(ToolDebugScope s,Long session,String code) { return one("select * from file_parse_tool_debug_artifact where "+SCOPE+" and session_id=? and file_code=? and run_id is null and role='INPUT'",this::artifact,s.tenantId(),s.sourceAppId(),s.requestedBy(),session,code); }
    @Override public List<Artifact> artifacts(ToolDebugScope s,Long run,int offset,int limit) { bounded(offset,limit);return jdbc.query("select * from file_parse_tool_debug_artifact where "+SCOPE+" and run_id=? order by id limit ? offset ?",this::artifact,s.tenantId(),s.sourceAppId(),s.requestedBy(),run,limit,offset); }
    @Override public void insertStaging(Staging s) { jdbc.update("""
            insert into file_parse_tool_debug_file_staging(id,tenant_id,source_app_id,requested_by,session_id,run_id,async_job_id,job_attempt,role,parent_artifact_id,file_id,file_code,filename,content_type,size_bytes,digest,execution_reference,state,created_at,hard_deadline,next_cleanup_at,version_no,tenant_code,tenant_type,tenant_name,tenant_version,app_code,app_name,app_version)
            values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """,s.id(),s.scope().tenantId(),s.scope().sourceAppId(),s.scope().requestedBy(),s.sessionId(),s.runId(),s.asyncJobId(),s.jobAttempt(),s.role(),s.parentArtifactId(),s.fileId(),s.fileCode(),s.filename(),s.contentType(),s.sizeBytes(),s.digest(),s.executionReference(),s.state().name(),ts(s.createdAt()),ts(s.hardDeadline()),ts(s.nextCleanupAt()),s.versionNo(),s.tenantContext().tenantCode(),s.tenantContext().tenantType(),s.tenantContext().tenantName(),s.tenantContext().tenantVersion(),s.appContext().appCode(),s.appContext().appName(),s.appContext().appVersion()); }
    @Override public Optional<Staging> staging(ToolDebugScope s,Long id,boolean lock) { return one("select * from file_parse_tool_debug_file_staging where "+SCOPE+" and id=?"+(lock?" for update":""),this::staging,s.tenantId(),s.sourceAppId(),s.requestedBy(),id); }
    @Override public boolean updateStaging(Staging b,Staging a) { return jdbc.update("update file_parse_tool_debug_file_staging set state=?,next_cleanup_at=?,cleanup_job_id=?,version_no=version_no+1 where "+SCOPE+" and id=? and version_no=? and state=?",a.state().name(),ts(a.nextCleanupAt()),a.cleanupJobId(),b.scope().tenantId(),b.scope().sourceAppId(),b.scope().requestedBy(),b.id(),b.versionNo(),b.state().name())==1; }
    @Override public List<Staging> stagedFiles(ToolDebugScope s,Long session,Long run) { return jdbc.query("select * from file_parse_tool_debug_file_staging where "+SCOPE+" and session_id=? and run_id is not distinct from ? order by file_id,id",this::staging,s.tenantId(),s.sourceAppId(),s.requestedBy(),session,run); }
    @Override public Optional<Run> retentionRun(Long tenant,Long app,Long id){return one("select * from file_parse_tool_debug_run where tenant_id=? and source_app_id=? and id=?",this::run,tenant,app,id);}
    @Override public Optional<Staging> retentionStaging(Long tenant,Long app,Long id){return one("select * from file_parse_tool_debug_file_staging where tenant_id=? and source_app_id=? and id=?",this::staging,tenant,app,id);}
    @Override public Optional<Staging> stagingByFile(Long tenant,Long app,Long file) {return one("select * from file_parse_tool_debug_file_staging where tenant_id=? and source_app_id=? and file_id=?",this::staging,tenant,app,file);}
    @Override public List<Staging> dueStaging(Long tenant,Long app,Instant now,Instant after,Long afterId,int limit) { bounded(0,limit);return jdbc.query("select * from file_parse_tool_debug_file_staging where tenant_id=? and source_app_id=? and next_cleanup_at<=? and (?::timestamptz is null or (next_cleanup_at,id)>(?::timestamptz,?::bigint)) order by next_cleanup_at,id limit ?",this::staging,tenant,app,ts(now),ts(after),ts(after),afterId,limit); }
    @Override public List<Run> dueRuns(Long tenant,Long app,Instant now,Instant after,Long afterId,int limit) { bounded(0,limit);return jdbc.query("select * from file_parse_tool_debug_run where tenant_id=? and source_app_id=? and references_released_at is null and retention_expires_at<=? and (?::timestamptz is null or (retention_expires_at,id)>(?::timestamptz,?::bigint)) order by retention_expires_at,id limit ?",this::run,tenant,app,ts(now),ts(after),ts(after),afterId,limit); }
    @Override public List<Run> activeRuns(Long after,int limit) { bounded(0,limit);return jdbc.query("select * from file_parse_tool_debug_run where id>? and state in ('PENDING','WAITING_RESOURCE','RUNNING') order by id limit ?",this::run,after,limit); }

    @Override public void associateNative(NativeCall c) {
        jdbc.update("""
                insert into file_parse_tool_debug_native_call(id,tenant_id,source_app_id,requested_by,run_id,call_identity,native_kind,native_id,state,fact,execution_reference,created_at,updated_at)
                values(?,?,?,?,?,?,?,?,?,?::jsonb,?,?,?) on conflict(tenant_id,source_app_id,requested_by,run_id,call_identity) do nothing
                """,c.id(),c.scope().tenantId(),c.scope().sourceAppId(),c.scope().requestedBy(),c.runId(),c.callIdentity(),c.nativeKind(),c.nativeId(),c.state(),boundedJson(c.fact()),c.executionReference(),ts(c.createdAt()),ts(c.updatedAt()));
        var existing=nativeCalls(c.scope(),c.runId()).stream().filter(v->v.callIdentity().equals(c.callIdentity())).findFirst().orElseThrow();
        if (!existing.nativeKind().equals(c.nativeKind()) || !existing.nativeId().equals(c.nativeId()) || !existing.executionReference().equals(c.executionReference())) throw new IllegalStateException("TOOL_DEBUG_NATIVE_IDENTITY_CONFLICT");
        if (List.of("RETURNED","KNOWN_FAILED","SUCCEEDED").contains(existing.state()) && !existing.state().equals(c.state())) throw new IllegalStateException("TOOL_DEBUG_NATIVE_TERMINAL_IMMUTABLE");
        if ("UNKNOWN".equals(existing.state()) && !List.of("UNKNOWN","RETURNED","KNOWN_FAILED").contains(c.state())) throw new IllegalStateException("TOOL_DEBUG_UNKNOWN_NOT_REDISPATCHABLE");
        jdbc.update("update file_parse_tool_debug_native_call set state=?,fact=?::jsonb,updated_at=? where "+SCOPE+" and id=? and state=?",c.state(),boundedJson(c.fact()),ts(c.updatedAt()),c.scope().tenantId(),c.scope().sourceAppId(),c.scope().requestedBy(),existing.id(),existing.state());
    }
    @Override public List<NativeCall> nativeCalls(ToolDebugScope s,Long run) { return jdbc.query("select * from file_parse_tool_debug_native_call where "+SCOPE+" and run_id=? order by id",this::nativeCall,s.tenantId(),s.sourceAppId(),s.requestedBy(),run); }
    @Override public boolean hasUnresolvedNative(ToolDebugScope s,Long run){return hasUnresolvedNativeExcept(s,run,java.util.Set.of());}
    @Override public boolean hasUnresolvedNativeExcept(ToolDebugScope s,Long run,java.util.Set<String> known){
        if(known.size()>1000||known.stream().anyMatch(id->id==null||!id.matches("[A-Za-z0-9._:-]{1,200}")))throw new IllegalArgumentException("TOOL_DEBUG_NATIVE_PROOF_INVALID");
        String ids="{"+String.join(",",known.stream().sorted().toList())+"}";
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from file_parse_tool_debug_native_call c
                    where c.tenant_id=? and c.source_app_id=? and c.requested_by=? and c.run_id=?
                        and c.state in ('RESERVED','DISPATCHED','UNKNOWN') and not(c.call_identity=any(?::varchar[])))
                or exists(select 1 from file_parse_resource_lease l where l.tenant_id=? and l.source_app_id=?
                    and l.owner_type='TOOL_DEBUG_RUN' and l.owner_id=? and l.outcome_unknown
                    and not exists(select 1 from file_parse_tool_debug_native_call c where c.tenant_id=l.tenant_id
                        and c.source_app_id=l.source_app_id and c.requested_by=? and c.run_id=l.owner_id
                        and c.native_kind=l.native_ref_kind and c.native_id=l.native_ref_id
                        and c.call_identity=any(?::varchar[])))
                """,Boolean.class,s.tenantId(),s.sourceAppId(),s.requestedBy(),run,ids,s.tenantId(),s.sourceAppId(),run,s.requestedBy(),ids));
    }
    private static String boundedJson(tools.jackson.databind.JsonNode value){return new String(io.saasforge.fileparsing.core.tooldebug.ToolDebugJson.canonicalBytes(value,262144),java.nio.charset.StandardCharsets.UTF_8);}

    private Session session(ResultSet r,int n)throws SQLException{return new Session(r.getLong("id"),scope(r),r.getString("tool_code"),r.getString("tool_version"),r.getString("implementation_digest"),instant(r,"created_at"),instant(r,"expires_at"));}
    private Run run(ResultSet r,int n)throws SQLException{return new Run(r.getLong("id"),scope(r),r.getLong("session_id"),r.getString("tool_code"),r.getString("tool_version"),r.getString("implementation_digest"),r.getString("idempotency_key"),json.readTree(r.getString("command")),r.getString("command_digest"),r.getLong("async_job_id"),State.valueOf(r.getString("state")),instant(r,"created_at"),instant(r,"deadline"),instant(r,"started_at"),instant(r,"finished_at"),r.getString("error_code"),number(r,"output_artifact_id"),r.getInt("job_attempt"),r.getLong("version_no"),instant(r,"retention_expires_at"),instant(r,"references_released_at"),number(r,"cleanup_job_id"),number(r,"input_artifact_id"),r.getInt("local_recovery_attempts"));}
    private Artifact artifact(ResultSet r,int n)throws SQLException{return new Artifact(r.getLong("id"),scope(r),r.getLong("session_id"),number(r,"run_id"),r.getString("role"),number(r,"parent_artifact_id"),r.getLong("file_id"),r.getString("file_code"),r.getString("filename"),r.getString("content_type"),r.getLong("size_bytes"),r.getString("digest"),r.getString("execution_reference"),instant(r,"created_at"));}
    private Staging staging(ResultSet r,int n)throws SQLException{return new Staging(r.getLong("id"),scope(r),r.getLong("session_id"),number(r,"run_id"),number(r,"async_job_id"),r.getInt("job_attempt"),r.getString("role"),number(r,"parent_artifact_id"),r.getLong("file_id"),r.getString("file_code"),r.getString("filename"),r.getString("content_type"),r.getLong("size_bytes"),r.getString("digest"),r.getString("execution_reference"),FileState.valueOf(r.getString("state")),instant(r,"created_at"),instant(r,"hard_deadline"),instant(r,"next_cleanup_at"),number(r,"cleanup_job_id"),r.getLong("version_no"),new io.saasforge.security.TenantContext(r.getLong("tenant_id"),r.getString("tenant_code"),r.getString("tenant_type"),r.getString("tenant_name"),r.getLong("tenant_version")),new io.saasforge.security.AppContext(r.getLong("source_app_id"),r.getString("app_code"),r.getString("app_name"),r.getLong("app_version")));}
    private NativeCall nativeCall(ResultSet r,int n)throws SQLException{return new NativeCall(r.getLong("id"),scope(r),r.getLong("run_id"),r.getString("call_identity"),r.getString("native_kind"),r.getLong("native_id"),r.getString("state"),json.readTree(r.getString("fact")),r.getString("execution_reference"),instant(r,"created_at"),instant(r,"updated_at"));}
    private static ToolDebugScope scope(ResultSet r)throws SQLException{return new ToolDebugScope(r.getLong("tenant_id"),r.getLong("source_app_id"),r.getLong("requested_by"));}
    private static Instant instant(ResultSet r,String key)throws SQLException{var t=r.getTimestamp(key);return t==null?null:t.toInstant();}
    private static Long number(ResultSet r,String key)throws SQLException{long n=r.getLong(key);return r.wasNull()?null:n;}
    private static Timestamp ts(Instant value){return value==null?null:Timestamp.from(value);}
    private <T> Optional<T> one(String sql,RowMapper<T> mapper,Object... args){var rows=jdbc.query(sql,mapper,args);if(rows.size()>1)throw new IllegalStateException("TOOL_DEBUG_AMBIGUOUS_OWNER");return rows.stream().findFirst();}
    private static void bounded(int offset,int limit){if(offset<0||limit<1||limit>1000)throw new IllegalArgumentException("TOOL_DEBUG_PAGE_INVALID");}
}

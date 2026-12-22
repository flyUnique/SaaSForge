package io.saasforge.fileparsing.adapter.persistence.mybatis.debug;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.CaseRecord;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.CaseState;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Dependency;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.DependencyKind;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Lease;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.OwnerType;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Revision;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Run;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.RunCase;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.RunState;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Parent run locks serialize cancellation, output publication and total byte accounting. */
public final class PostgresFileParseDebugRepository implements FileParseDebugRepository {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;
    private final java.util.function.Supplier<io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeRetentionProbe> nativeRetention;
    public PostgresFileParseDebugRepository(JdbcTemplate jdbc, TransactionTemplate transactions, ObjectMapper json) {
        this(jdbc, transactions, json, () -> null);
    }
    public PostgresFileParseDebugRepository(JdbcTemplate jdbc, TransactionTemplate transactions, ObjectMapper json,
            java.util.function.Supplier<io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeRetentionProbe> nativeRetention) {
        this.jdbc = Objects.requireNonNull(jdbc); this.transactions = Objects.requireNonNull(transactions); this.json = io.saasforge.common.json.JsonContractSupport.strictCopy(json);
        this.nativeRetention = Objects.requireNonNull(nativeRetention);
    }
    @Override public void insertCase(CaseRecord value) {
        transactionRequired();
        jdbc.update("""
                insert into file_parse_debug_case(id,tenant_id,source_app_id,code,description,tags,current_revision_id,
                    archived,created_by,updated_by,version_no,created_at,updated_at) values(?,?,?,?,?,?::jsonb,?,?,?,?,?,?,?)
                """, value.caseId(), value.scope().tenantId(), value.scope().sourceAppId(), value.code(), value.description(),
                json.writeValueAsString(value.tags()), value.currentRevisionId(), value.archived(), value.createdBy(), value.updatedBy(),
                value.versionNo(), ts(value.createdAt()), ts(value.updatedAt()));
    }
    @Override public Optional<CaseRecord> lockCase(Scope scope, Long caseId) {
        transactionRequired();
        return jdbc.query("select * from file_parse_debug_case where tenant_id=? and source_app_id=? and id=? for update",
                this::readCase, scope.tenantId(), scope.sourceAppId(), caseId).stream().findFirst();
    }
    @Override public Optional<CaseRecord> findCase(Scope scope, Long caseId) {
        return jdbc.query("select * from file_parse_debug_case where tenant_id=? and source_app_id=? and id=?",
                this::readCase, scope.tenantId(), scope.sourceAppId(), caseId).stream().findFirst();
    }
    @Override public List<CaseRecord> pageCases(Scope scope, int offset, int limit) {
        page(offset, limit);
        return jdbc.query("select * from file_parse_debug_case where tenant_id=? and source_app_id=? order by id desc limit ? offset ?",
                this::readCase, scope.tenantId(), scope.sourceAppId(), limit, offset);
    }
    @Override public boolean updateCaseMetadata(CaseRecord value, long expectedVersion) {
        transactionRequired();
        if (value.versionNo()!=expectedVersion+1 || value.archived()) throw new IllegalArgumentException("invalid case metadata transition");
        return jdbc.update("""
                update file_parse_debug_case set code=?,description=?,tags=?::jsonb,updated_by=?,updated_at=?,version_no=version_no+1
                where tenant_id=? and source_app_id=? and id=? and version_no=? and not archived
                """,value.code(),value.description(),json.writeValueAsString(value.tags()),value.updatedBy(),ts(value.updatedAt()),
                value.scope().tenantId(),value.scope().sourceAppId(),value.caseId(),expectedVersion)==1;
    }
    @Override public void appendRevision(Revision revision, long expectedCaseVersion) {
        transactionRequired();
        var scope = revision.scope();
        var owner = jdbc.query("select * from file_parse_debug_case where tenant_id=? and source_app_id=? and id=? for update",
                this::readCase, scope.tenantId(), scope.sourceAppId(), revision.caseId()).stream().findFirst().orElseThrow();
        if (owner.archived() || owner.versionNo() != expectedCaseVersion || !Objects.equals(owner.currentRevisionId(), revision.previousRevisionId()))
            throw new IllegalStateException("DEBUG_CASE_VERSION_CONFLICT");
        int nextRevision = owner.currentRevisionId() == null ? 1 : findRevision(scope, owner.currentRevisionId()).orElseThrow().revisionNo() + 1;
        if (revision.revisionNo() != nextRevision) throw new IllegalArgumentException("debug revision must extend the current revision");
        jdbc.update("""
                insert into file_parse_debug_case_revision(id,tenant_id,source_app_id,case_id,revision_no,previous_revision_id,
                    source_request_id,source_selection,source_digest,expected_file_code,expected_digest,assertions,action_by,action_at)
                values(?,?,?,?,?,?,?,?::jsonb,?,?,?,?::jsonb,?,?)
                """, revision.revisionId(), scope.tenantId(), scope.sourceAppId(), revision.caseId(), revision.revisionNo(), revision.previousRevisionId(),
                revision.sourceRequestId(), json.writeValueAsString(revision.sourceSelection()), revision.sourceDigest(), revision.expectedFileCode(),
                revision.expectedDigest(), json.writeValueAsString(revision.assertions()), revision.actionBy(), ts(revision.actionAt()));
        jdbc.update("update file_parse_debug_case set current_revision_id=?,updated_by=?,updated_at=?,version_no=version_no+1 where id=? and tenant_id=? and source_app_id=?",
                revision.revisionId(), revision.actionBy(), ts(revision.actionAt()), revision.caseId(), scope.tenantId(), scope.sourceAppId());
    }
    @Override public Optional<Revision> findRevision(Scope scope, Long revisionId) {
        return jdbc.query("select * from file_parse_debug_case_revision where tenant_id=? and source_app_id=? and id=?", this::readRevision,
                scope.tenantId(), scope.sourceAppId(), revisionId).stream().findFirst();
    }
    @Override public boolean archiveCase(Scope scope, Long caseId, long expectedVersion, Long actor, Instant now) {
        transactionRequired(); requireActor(actor, null);
        int changed = jdbc.update("""
                update file_parse_debug_case set archived=true,updated_by=?,updated_at=?,version_no=version_no+1
                where tenant_id=? and source_app_id=? and id=? and version_no=? and not archived
                """, actor, ts(now), scope.tenantId(), scope.sourceAppId(), caseId, expectedVersion);
        if (changed == 1) action(scope, caseId, null, "ARCHIVE", expectedVersion, actor, now);
        return changed == 1;
    }
    @Override public List<Revision> caseRevisions(Scope scope, Long caseId) {
        return jdbc.query("select * from file_parse_debug_case_revision where tenant_id=? and source_app_id=? and case_id=? order by revision_no",
                this::readRevision, scope.tenantId(), scope.sourceAppId(), caseId);
    }
    @Override public boolean isRevisionRetired(Scope scope, Long revisionId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from file_parse_debug_case_action where tenant_id=? and source_app_id=?
                    and revision_id=? and action_type='RETIRE')
                """, Boolean.class, scope.tenantId(), scope.sourceAppId(), revisionId));
    }
    @Override public Optional<io.saasforge.fileparsing.core.debug.FileParseDebugRecords.RevisionLifecycle> revisionLifecycle(Scope scope, Long revisionId) {
        return jdbc.query("""
                select revision.id,revision.case_id,owner.version_no,owner.archived,owner.current_revision_id,
                    (select min(action.action_at) from file_parse_debug_case_action action
                        where action.tenant_id=revision.tenant_id and action.source_app_id=revision.source_app_id
                            and action.case_id=revision.case_id and action.revision_id=revision.id and action.action_type='RETIRE') retired_at
                from file_parse_debug_case_revision revision join file_parse_debug_case owner
                    on owner.tenant_id=revision.tenant_id and owner.source_app_id=revision.source_app_id and owner.id=revision.case_id
                where revision.tenant_id=? and revision.source_app_id=? and revision.id=?
                """, (rs,row) -> new io.saasforge.fileparsing.core.debug.FileParseDebugRecords.RevisionLifecycle(
                    rs.getLong("id"),rs.getLong("case_id"),time(rs,"retired_at")!=null,time(rs,"retired_at"),rs.getLong("version_no"),
                    rs.getBoolean("archived"),nullableLong(rs,"current_revision_id"),Objects.equals(rs.getLong("id"),nullableLong(rs,"current_revision_id"))),
                scope.tenantId(),scope.sourceAppId(),revisionId).stream().findFirst();
    }
    @Override public boolean retireRevision(Scope scope, Long caseId, Long revisionId, long expectedVersion, Long actor, Instant now) {
        transactionRequired(); requireActor(actor, null);
        var revision = findRevision(scope, revisionId).orElseThrow();
        if (!revision.caseId().equals(caseId) || isRevisionRetired(scope, revisionId)) return false;
        int changed = jdbc.update("""
                update file_parse_debug_case set updated_by=?,updated_at=?,version_no=version_no+1
                where tenant_id=? and source_app_id=? and id=? and version_no=? and not archived
                    and current_revision_id<>?
                """, actor, ts(now), scope.tenantId(), scope.sourceAppId(), caseId, expectedVersion, revisionId);
        if (changed == 1) action(scope, caseId, revisionId, "RETIRE", expectedVersion, actor, now);
        return changed == 1;
    }
    private void action(Scope scope, Long caseId, Long revisionId, String type, long version, Long actor, Instant now) {
        jdbc.update("""
                insert into file_parse_debug_case_action(id,tenant_id,source_app_id,case_id,revision_id,action_type,case_version,action_by,action_at)
                values(?,?,?,?,?,?,?,?,?)
                """, MybatisPlusIdGenerator.nextId(), scope.tenantId(), scope.sourceAppId(), caseId, revisionId, type, version, actor, ts(now));
    }
    @Override public void insertRun(Run run) {
        transactionRequired();
        validateResume(run);
        jdbc.update("""
                insert into file_parse_debug_run(id,tenant_id,source_app_id,mode,state,idempotency_key,frozen_digest,frozen_definition,
                    requested_by,async_job_id,execution_ref,resume_from_run_id,reuse_depth,generation,case_count,pass_count,fail_count,error_count,
                    cancelled_count,output_bytes,created_at,deadline,completed_at,cancelled_by,cancelled_at,retention_seconds)
                values(?,?,?,?,?,?,?,?::jsonb,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """, run.runId(), run.scope().tenantId(), run.scope().sourceAppId(), run.mode().name(), run.state().name(), run.idempotencyKey(),
                run.frozenDigest(), json.writeValueAsString(run.frozenDefinition()), run.requestedBy(), run.asyncJobId(), "async-job:" + run.asyncJobId(),
                run.resumeFromRunId(), run.reuseDepth(), run.generation(), run.caseCount(), run.passCount(), run.failCount(), run.errorCount(),
                run.cancelledCount(), run.outputBytes(), ts(run.createdAt()), ts(run.deadline()), ts(run.completedAt()), run.cancelledBy(), ts(run.cancelledAt()), io.saasforge.fileparsing.application.debug.FileParseDebugRetentionService.RUN_RETENTION.toSeconds());
    }
    @Override public List<io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile> technicalFiles(Scope scope,Long runId,Long runCaseId) {
        return jdbc.query("select * from file_parse_debug_technical_file where tenant_id=? and source_app_id=? and run_id=? and run_case_id=? order by id",
                (rs,n) -> readTechnicalFile(rs,scope,runId,runCaseId),scope.tenantId(),scope.sourceAppId(),runId,runCaseId);
    }
    @Override public Optional<io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile> findTechnicalFile(Scope scope,Long runId,Long runCaseId,Long id) {
        return jdbc.query("select * from file_parse_debug_technical_file where tenant_id=? and source_app_id=? and run_id=? and run_case_id=? and id=?",
                (rs,n) -> readTechnicalFile(rs,scope,runId,runCaseId),scope.tenantId(),scope.sourceAppId(),runId,runCaseId,id).stream().findFirst();
    }
    private io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile readTechnicalFile(ResultSet r,Scope scope,Long runId,Long runCaseId) throws SQLException {
        var geometry=r.getObject("source_width")==null ? null : new io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry(
                r.getInt("source_width"),r.getInt("source_height"),r.getInt("output_width"),r.getInt("output_height"),
                r.getDouble("affine_a"),r.getDouble("affine_b"),r.getDouble("affine_c"),r.getDouble("affine_d"),r.getDouble("affine_tx"),r.getDouble("affine_ty"));
        return new io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile(r.getLong("id"),scope,runId,runCaseId,
                io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Side.valueOf(r.getString("side")),r.getString("plan_digest"),r.getString("root_code"),
                r.getString("location"),r.getString("call_digest"),r.getString("logical_key"),r.getLong("source_request_id"),r.getLong("source_artifact_id"),
                r.getString("source_digest"),r.getString("input_digest"),io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role.valueOf(r.getString("role")),
                (Long)r.getObject("parent_technical_file_id"),r.getLong("file_id"),r.getString("file_code"),r.getString("digest"),r.getLong("size_bytes"),geometry,
                r.getString("execution_reference"),r.getTimestamp("completed_at").toInstant(),(Integer)r.getObject("page_index"),(Long)r.getObject("ai_invocation_id"),(Long)r.getObject("flow_attempt_id"),
                r.getString("media_snapshot")==null?null:JsonContractSupport.readContract(json.readTree(r.getString("media_snapshot")),io.saasforge.fileparsing.core.debug.FileParseDebugMedia.class));
    }
    @Override public void insertTechnicalFile(io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile v) {
        if (v.flowAttemptId()!=null) throw new IllegalArgumentException("DEBUG_FLOW_TECHNICAL_AUTHORITY_REQUIRED");
        transactionRequired();
        if (jdbc.update("update file_parse_debug_run set output_bytes=output_bytes+? where tenant_id=? and source_app_id=? and id=? and state='RUNNING' and output_bytes+?<=209715200",
                v.sizeBytes(),v.scope().tenantId(),v.scope().sourceAppId(),v.runId(),v.sizeBytes())!=1) throw new IllegalStateException("DEBUG_RUN_OUTPUT_BUDGET_EXCEEDED");
        if (jdbc.update("update file_parse_debug_run_case set output_bytes=output_bytes+? where tenant_id=? and source_app_id=? and run_id=? and id=? and state='RUNNING'",
                v.sizeBytes(),v.scope().tenantId(),v.scope().sourceAppId(),v.runId(),v.runCaseId())!=1) throw new IllegalStateException("DEBUG_TECHNICAL_CASE_INACTIVE");
        insertTechnicalRow(v);
    }
    @Override public void insertFlowTechnicalFile(io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowOwner current,
            io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile v) {
        transactionRequired();
        var owner=current.owner(); var lease=current.lease();
        if (v.flowAttemptId()==null || !v.scope().equals(current.debugRun().scope()) || !v.runId().equals(owner.runId())
                || !v.runCaseId().equals(owner.runCaseId()) || !v.side().name().equals(owner.side().name())
                || !v.rootCode().equals(owner.rootCode()) || !v.planDigest().equals(owner.sidePlanDigest())
                || !v.executionReference().equals(lease.executionRef())
                || jdbc.queryForObject("""
                    select count(*) from file_parse_flow_attempt a join file_parse_flow_node n on n.id=a.node_id
                    join async_job j on j.job_id=a.job_id
                    where a.tenant_id=? and a.source_app_id=? and a.id=? and a.flow_run_id=? and a.node_id=?
                        and a.lease_token=? and a.outcome='RUNNING' and n.state='RUNNING' and n.current_attempt=a.attempt_no
                        and j.tenant_id=a.tenant_id and j.source_app_id=a.source_app_id and j.status='RUNNING'
                        and j.cancellation_requested_at is null and j.execution_scope='APP' and j.attempts=a.job_attempt
                    """,Integer.class,v.scope().tenantId(),v.scope().sourceAppId(),lease.attemptId(),lease.node().run().runId(),
                        lease.node().nodeId(),lease.leaseToken())!=1)
            throw new IllegalStateException("DEBUG_FLOW_TECHNICAL_AUTHORITY_REQUIRED");
        if (jdbc.queryForObject("""
                select count(*) from file_parse_debug_staging where tenant_id=? and source_app_id=? and run_id=? and run_case_id=?
                    and file_id=? and file_code=? and digest=? and size_bytes=? and role=? and flow_attempt_id=? and state='PUBLISHED'
                """,Integer.class,v.scope().tenantId(),v.scope().sourceAppId(),v.runId(),v.runCaseId(),v.fileId(),v.fileCode(),
                    v.digest(),v.sizeBytes(),v.role().name(),v.flowAttemptId())!=1)
            throw new IllegalStateException("DEBUG_FLOW_TECHNICAL_NATIVE_FILE_REQUIRED");
        if (jdbc.update("""
                update file_parse_debug_run set output_bytes=output_bytes+? where tenant_id=? and source_app_id=? and id=?
                    and generation=? and state in ('RUNNING','WAITING_RESOURCE','WAITING_NODES','BLOCKED_UNKNOWN')
                    and output_bytes+?<=209715200
                """,v.sizeBytes(),v.scope().tenantId(),v.scope().sourceAppId(),v.runId(),current.debugRun().generation(),v.sizeBytes())!=1)
            throw new IllegalStateException("DEBUG_RUN_OUTPUT_BUDGET_EXCEEDED");
        if (jdbc.update("""
                update file_parse_debug_run_case set output_bytes=output_bytes+? where tenant_id=? and source_app_id=? and run_id=? and id=?
                    and attempt=? and state in ('RUNNING','WAITING_NODES','BLOCKED_UNKNOWN')
                """,v.sizeBytes(),v.scope().tenantId(),v.scope().sourceAppId(),v.runId(),v.runCaseId(),current.runCase().attempt())!=1)
            throw new IllegalStateException("DEBUG_TECHNICAL_CASE_INACTIVE");
        insertTechnicalRow(v);
    }
    private void insertTechnicalRow(io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile v) {
        var g=v.geometry();
        jdbc.update("""
            insert into file_parse_debug_technical_file(id,tenant_id,source_app_id,run_id,run_case_id,side,plan_digest,root_code,location,call_digest,logical_key,
                source_request_id,source_artifact_id,source_digest,input_digest,role,parent_technical_file_id,file_id,file_code,digest,size_bytes,
                source_width,source_height,output_width,output_height,affine_a,affine_b,affine_c,affine_d,affine_tx,affine_ty,execution_reference,completed_at,page_index,ai_invocation_id,flow_attempt_id,media_snapshot)
            values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?::jsonb)
            """,v.id(),v.scope().tenantId(),v.scope().sourceAppId(),v.runId(),v.runCaseId(),v.side().name(),v.planDigest(),v.rootCode(),v.location(),v.callDigest(),v.logicalKey(),
                v.sourceRequestId(),v.sourceArtifactId(),v.sourceDigest(),v.inputDigest(),v.role().name(),v.parentTechnicalFileId(),v.fileId(),v.fileCode(),v.digest(),v.sizeBytes(),
                g==null?null:g.sourceWidth(),g==null?null:g.sourceHeight(),g==null?null:g.outputWidth(),g==null?null:g.outputHeight(),
                g==null?null:g.a(),g==null?null:g.b(),g==null?null:g.c(),g==null?null:g.d(),g==null?null:g.tx(),g==null?null:g.ty(),v.executionReference(),ts(v.completedAt()),v.pageIndex(),v.aiInvocationId(),v.flowAttemptId(),json.writeValueAsString(v.media()));
    }
    @Override public void insertRunCase(RunCase value) {
        transactionRequired();
        var run = findRun(value.scope(), value.runId()).orElseThrow();
        if (run.state() != RunState.PENDING || value.caseOrder() >= run.caseCount()) throw new IllegalArgumentException("run cannot accept case");
        if (findRevision(value.scope(), value.revisionId()).isEmpty()) throw new IllegalArgumentException("debug revision is unavailable in this scope");
        validateReuse(run, value);
        jdbc.update("""
                insert into file_parse_debug_run_case(id,tenant_id,source_app_id,run_id,case_order,revision_id,state,attempt,
                    lease_token,lease_until,next_run_at,reused_from_run_case_id,output_file_code,output_digest,diff_file_code,output_bytes,diff_digest,error_code)
                values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """, value.runCaseId(), value.scope().tenantId(), value.scope().sourceAppId(), value.runId(), value.caseOrder(), value.revisionId(),
                value.state().name(), value.attempt(), value.leaseToken(), ts(value.leaseUntil()), ts(value.nextRunAt()), value.reusedFromRunCaseId(),
                value.outputFileCode(), value.outputDigest(), value.diffFileCode(), value.outputBytes(), value.diffDigest(), value.errorCode());
        if (value.outputBytes() != 0) {
            int changed = jdbc.update("""
                    update file_parse_debug_run set output_bytes=output_bytes+? where tenant_id=? and source_app_id=? and id=?
                        and output_bytes+?<=209715200
                    """, value.outputBytes(), value.scope().tenantId(), value.scope().sourceAppId(), value.runId(), value.outputBytes());
            if (changed != 1) throw new IllegalArgumentException("DEBUG_RUN_OUTPUT_BUDGET_EXCEEDED");
        }
    }
    @Override public boolean beginOcrCall(io.saasforge.fileparsing.core.debug.FileParseDebugOcrCall call) {
        transactionRequired();
        return jdbc.update("""
                insert into file_parse_debug_ocr_call(id,tenant_id,source_app_id,run_id,run_case_id,async_job_id,generation,case_attempt,native_job_attempt,logical_key,state,execution_reference,dispatched_at)
                values(?,?,?,?,?,?,?,?,?,?,'UNKNOWN',?,?) on conflict(tenant_id,source_app_id,run_id,run_case_id,logical_key) do nothing
                """,call.id(),call.scope().tenantId(),call.scope().sourceAppId(),call.runId(),call.runCaseId(),call.asyncJobId(),call.generation(),call.caseAttempt(),call.nativeJobAttempt(),call.logicalKey(),call.executionReference(),ts(call.dispatchedAt()))==1;
    }
    @Override public java.util.Optional<io.saasforge.fileparsing.core.debug.FileParseDebugOcrCall.Outcome> ocrCallOutcome(Scope scope,Long runId,Long runCaseId,String logicalKey) {
        return jdbc.query("select state from file_parse_debug_ocr_call where tenant_id=? and source_app_id=? and run_id=? and run_case_id=? and logical_key=?",
                (rs,row) -> io.saasforge.fileparsing.core.debug.FileParseDebugOcrCall.Outcome.valueOf(rs.getString(1)),scope.tenantId(),scope.sourceAppId(),runId,runCaseId,logicalKey).stream().findFirst();
    }
    @Override public void acknowledgeOcrCall(io.saasforge.fileparsing.core.debug.FileParseDebugOcrCall call,io.saasforge.fileparsing.core.debug.FileParseDebugOcrCall.Outcome outcome,Instant now) {
        transactionRequired();
        if(outcome!=io.saasforge.fileparsing.core.debug.FileParseDebugOcrCall.Outcome.RETURNED && outcome!=io.saasforge.fileparsing.core.debug.FileParseDebugOcrCall.Outcome.FAILED) throw new IllegalArgumentException("DEBUG_OCR_ACK_OUTCOME_INVALID");
        // An acknowledgement records the original dispatch's known result, even after cancellation/reclaim.
        // It grants no permission to execute another call or publish a File; those retain their active fences.
        int updated = jdbc.update("""
                update file_parse_debug_ocr_call set state=?,completed_at=? where id=? and tenant_id=? and source_app_id=? and run_id=? and run_case_id=?
                  and async_job_id=? and generation=? and case_attempt=? and native_job_attempt=? and logical_key=? and execution_reference=? and state='UNKNOWN'
                """,outcome.name(),ts(now),call.id(),call.scope().tenantId(),call.scope().sourceAppId(),call.runId(),call.runCaseId(),call.asyncJobId(),call.generation(),call.caseAttempt(),call.nativeJobAttempt(),call.logicalKey(),call.executionReference());
        if (updated == 1) return;
        // Managed native OCR can acknowledge RETURNED atomically with its recoverable result.
        if (outcome == io.saasforge.fileparsing.core.debug.FileParseDebugOcrCall.Outcome.RETURNED
                && Boolean.TRUE.equals(jdbc.queryForObject("""
                        select exists(select 1 from file_parse_debug_ocr_call where id=? and tenant_id=? and source_app_id=?
                            and run_id=? and run_case_id=? and async_job_id=? and generation=? and case_attempt=?
                            and native_job_attempt=? and logical_key=? and execution_reference=? and state='RETURNED')
                        """, Boolean.class, call.id(), call.scope().tenantId(), call.scope().sourceAppId(), call.runId(), call.runCaseId(),
                        call.asyncJobId(), call.generation(), call.caseAttempt(), call.nativeJobAttempt(), call.logicalKey(), call.executionReference()))) return;
        throw new IllegalStateException("DEBUG_OCR_ACK_ORIGIN_REJECTED");
    }
    @Override public void completeOcrCall(io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile raw,Instant now) {
        transactionRequired();
        if(raw.role()!=io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role.OCR_RAW || jdbc.update("""
                update file_parse_debug_ocr_call set state='SUCCEEDED',technical_file_id=?,completed_at=?
                where tenant_id=? and source_app_id=? and run_id=? and run_case_id=? and logical_key=? and state='RETURNED'
                """,raw.id(),ts(now),raw.scope().tenantId(),raw.scope().sourceAppId(),raw.runId(),raw.runCaseId(),raw.logicalKey())!=1)
            throw new IllegalStateException("DEBUG_OCR_CALL_PUBLICATION_REJECTED");
    }
    @Override public List<OcrCallFact> ocrCalls(Scope scope, Long runId, Long runCaseId, int limit) {
        if (limit < 1 || limit > 1000) throw new IllegalArgumentException("DEBUG_CALL_TIMELINE_LIMIT");
        return jdbc.query("""
                select id,logical_key,state,case_attempt,native_job_attempt,technical_file_id,dispatched_at,completed_at
                from file_parse_debug_ocr_call where tenant_id=? and source_app_id=? and run_id=? and run_case_id=?
                order by dispatched_at,id limit ?
                """, (rs,row) -> new OcrCallFact(rs.getLong("id"),rs.getString("logical_key"),rs.getString("state"),
                        rs.getInt("case_attempt"),rs.getInt("native_job_attempt"),(Long)rs.getObject("technical_file_id"),
                        rs.getTimestamp("dispatched_at").toInstant(),rs.getTimestamp("completed_at")==null?null:rs.getTimestamp("completed_at").toInstant()),
                scope.tenantId(),scope.sourceAppId(),runId,runCaseId,limit);
    }
    @Override public boolean hasUnknownOcrCall(Scope scope,Long runId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from file_parse_debug_ocr_call where tenant_id=? and source_app_id=? and run_id=? and state='UNKNOWN')",Boolean.class,scope.tenantId(),scope.sourceAppId(),runId));
    }
    @Override public boolean hasUnresolvedNativeCalls(Scope scope,Long runId) {
        if(hasUnknownOcrCall(scope,runId))return true;
        var probe = nativeRetention.get();
        if (probe != null) {
            long after = 0;
            for (int page = 0; page < 1000; page++) {
                var ids = jdbc.queryForList("""
                        select id from file_parse_flow_run where tenant_id=? and source_app_id=?
                            and owner_kind='DEBUG_CASE' and debug_run_id=? and id>? order by id limit 100
                        """, Long.class, scope.tenantId(), scope.sourceAppId(), runId, after);
                for (Long id : ids) {
                    if (probe.hasUnresolved(new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef(
                            new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(scope.tenantId(), scope.sourceAppId()), id))) return true;
                    after = id;
                }
                if (ids.size() < 100) return false;
            }
            return true;
        }
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from file_parse_flow_attempt a join file_parse_flow_run r
                    on r.tenant_id=a.tenant_id and r.source_app_id=a.source_app_id and r.id=a.flow_run_id
                    where r.tenant_id=? and r.source_app_id=? and r.owner_kind='DEBUG_CASE' and r.debug_run_id=?
                    and ((a.native_ref_id is not null and not exists(select 1 from file_parse_flow_decision p
                            where p.tenant_id=a.tenant_id and p.source_app_id=a.source_app_id and p.flow_run_id=a.flow_run_id
                                and p.node_id=a.node_id and p.attempt_id=a.id and p.decision_type='NATIVE_PREPARATION'))
                        or exists(select 1 from file_parse_flow_decision p where p.tenant_id=a.tenant_id and p.source_app_id=a.source_app_id
                            and p.flow_run_id=a.flow_run_id and p.node_id=a.node_id and p.attempt_id=a.id and p.decision_type='NATIVE_PREPARATION'
                            and not exists(select 1 from file_parse_flow_decision c
                                where c.tenant_id=p.tenant_id and c.source_app_id=p.source_app_id and c.flow_run_id=p.flow_run_id
                                    and c.node_id=p.node_id and c.attempt_id=p.attempt_id and c.decision_type='NATIVE_CONFIRMATION'
                                    and c.evidence->>'outcome' in ('KNOWN_RETURNED','KNOWN_FAILED')
                                    and c.evidence->'nativeReference'=p.evidence->'nativeReference'
                                    and c.evidence->>'callIdentity'=p.evidence->>'callIdentity'
                                    and c.evidence->>'nativePlanDigest' is not null
                                    and c.rule_digest=p.rule_digest and c.input_digest=p.input_digest
                                    and exists(select 1 from file_parse_flow_dependency d
                                        where d.tenant_id=p.tenant_id and d.source_app_id=p.source_app_id and d.flow_run_id=p.flow_run_id
                                            and d.attempt_id=p.attempt_id and d.reference_role='NATIVE_CALL'
                                            and d.reference_kind=p.evidence->'nativeReference'->>'kind'
                                            and d.reference_id::text=p.evidence->'nativeReference'->>'id'
                                            and d.content_digest=c.evidence->>'nativePlanDigest')))))
                """,Boolean.class,scope.tenantId(),scope.sourceAppId(),runId));
    }
    @Override public List<PendingRun> pendingConvergence(Long afterRunId, int limit) {
        if (afterRunId==null || afterRunId<0 || limit<1 || limit>500) throw new IllegalArgumentException("DEBUG_RECONCILE_LIMIT");
        return jdbc.query("select id,tenant_id,source_app_id,async_job_id from file_parse_debug_run where id>? and state in ('PENDING','RUNNING','WAITING_RESOURCE','WAITING_NODES','BLOCKED_UNKNOWN') order by id limit ?",
                (rs,row) -> new PendingRun(new Scope(rs.getLong("tenant_id"),rs.getLong("source_app_id")),rs.getLong("id"),rs.getLong("async_job_id")),afterRunId,limit);
    }
    @Override public List<Run> pageRuns(Scope scope, int offset, int limit) {
        if (offset < 0 || limit < 1 || limit > 100) throw new IllegalArgumentException("DEBUG_PAGE_LIMIT");
        return jdbc.query("select * from file_parse_debug_run where tenant_id=? and source_app_id=? order by created_at desc,id desc limit ? offset ?",
                this::readRun, scope.tenantId(), scope.sourceAppId(), limit, offset);
    }
    @Override public boolean failRun(Scope scope, Long runId, long generation, Long asyncJobId, String errorCode, Instant now) {
        if (asyncJobId == null || asyncJobId < 1 || errorCode == null || !errorCode.matches("[A-Z][A-Z0-9_]{0,127}"))
            throw new IllegalArgumentException("DEBUG_SYSTEM_FAILURE_ORIGIN_REQUIRED");
        return transactions.execute(status -> {
            var run = selectRun(scope,runId,true).orElseThrow();
            if (terminal(run.state()) || run.generation()!=generation || !run.asyncJobId().equals(asyncJobId)) return false;
            jdbc.update("""
                    update file_parse_debug_run_case set state='ERROR',pending_flow_nodes=false,error_code=?,completed_at=?,lease_token=null,lease_until=null,next_run_at=null
                    where tenant_id=? and source_app_id=? and run_id=? and state in ('PENDING','RUNNING','WAITING_RESOURCE','WAITING_NODES','BLOCKED_UNKNOWN')
                    """,errorCode,ts(now),scope.tenantId(),scope.sourceAppId(),runId);
            var cases=pageRunCases(scope,runId,0,100);
            jdbc.update("""
                    update file_parse_debug_run set state='ERROR',pending_flow_nodes=false,generation=generation+1,completed_at=?,
                    retention_expires_at=?::timestamptz+retention_seconds*interval '1 second',failure_job_id=?,failure_code=?,
                    pass_count=?,fail_count=?,error_count=?,cancelled_count=? where tenant_id=? and source_app_id=? and id=?
                    """,ts(now),ts(now),asyncJobId,errorCode,count(cases,CaseState.PASS),count(cases,CaseState.FAIL),count(cases,CaseState.ERROR),
                    count(cases,CaseState.CANCELLED),scope.tenantId(),scope.sourceAppId(),runId);
            return true;
        });
    }
    @Override public Optional<Run> findRun(Scope scope, Long runId) { return selectRun(scope, runId, false); }
    @Override public Optional<Run> lockRun(Scope scope, Long runId) { transactionRequired(); return selectRun(scope, runId, true); }
    private Optional<Run> selectRun(Scope scope, Long runId, boolean lock) {
        return jdbc.query("select * from file_parse_debug_run where tenant_id=? and source_app_id=? and id=?" + (lock ? " for update" : ""),
                this::readRun, scope.tenantId(), scope.sourceAppId(), runId).stream().findFirst();
    }
    @Override public Optional<Run> findByIdempotencyKey(Scope scope, String key) {
        return jdbc.query("select * from file_parse_debug_run where tenant_id=? and source_app_id=? and idempotency_key=?",
                this::readRun, scope.tenantId(), scope.sourceAppId(), key).stream().findFirst();
    }
    @Override public List<RunCase> pageRunCases(Scope scope, Long runId, int offset, int limit) {
        page(offset, limit);
        return jdbc.query("select * from file_parse_debug_run_case where tenant_id=? and source_app_id=? and run_id=? order by case_order limit ? offset ?",
                this::readRunCase, scope.tenantId(), scope.sourceAppId(), runId, limit, offset);
    }
    @Override public Optional<Lease> claimCase(Scope scope, Long runId, Long caseId, long generation, Instant now, Instant leaseUntil) {
        return claimCase(scope,runId,caseId,generation,now,leaseUntil,1);
    }
    @Override public Optional<Lease> claimCase(Scope scope, Long runId, Long caseId, long generation, Instant now, Instant leaseUntil, int nativeJobAttempt) {
        if (!leaseUntil.isAfter(now) || nativeJobAttempt < 1) throw new IllegalArgumentException("future case lease and native claim required");
        return transactions.execute(status -> {
            var run = selectRun(scope, runId, true).orElseThrow();
            if (!active(run, generation, now)) return Optional.empty();
            Instant boundedLease = leaseUntil.isAfter(run.deadline()) ? run.deadline() : leaseUntil;
            var rows = jdbc.query("""
                    update file_parse_debug_run_case set state='RUNNING',attempt=attempt+1,lease_token=?,lease_until=?,native_job_attempt=?,next_run_at=null
                    where tenant_id=? and source_app_id=? and run_id=? and id=? and flow_execution_window_no is null and
                        (state='PENDING' or (state='WAITING_RESOURCE' and next_run_at<=?) or (state='RUNNING' and (lease_until<=? or native_job_attempt<?))) returning *
                    """, this::readRunCase, UUID.randomUUID().toString(), ts(boundedLease), nativeJobAttempt, scope.tenantId(), scope.sourceAppId(), runId, caseId, ts(now), ts(now), nativeJobAttempt);
            if (rows.isEmpty()) return Optional.empty();
            jdbc.update("update file_parse_debug_run set state='RUNNING' where tenant_id=? and source_app_id=? and id=?", scope.tenantId(), scope.sourceAppId(), runId);
            return Optional.of(new Lease(rows.getFirst(), generation));
        });
    }
    @Override public DebugFlowSupervision suspendCaseForFlow(Lease lease,
            List<io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef> refs, Instant now) {
        return transactions.execute(status -> {
            var item = lease.runCase(); var scope = item.scope();
            var run = selectRun(scope, item.runId(), true).orElseThrow();
            if (!active(run, lease.generation(), now) || refs == null || refs.isEmpty() || refs.size() > MAXIMUM_FLOW_SLOTS
                    || refs.stream().distinct().count() != refs.size()) throw new IllegalStateException("DEBUG_FLOW_SUSPEND_REJECTED");
            Integer window = null; Instant deadline = null;
            for (var ref : refs) {
                if (!ref.scope().equals(new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(scope.tenantId(), scope.sourceAppId())))
                    throw new IllegalStateException("DEBUG_FLOW_SCOPE_MISMATCH");
                var facts = jdbc.query("""
                        select execution_window_no,deadline from file_parse_flow_run where tenant_id=? and source_app_id=? and id=?
                        and owner_kind='DEBUG_CASE' and debug_run_id=? and run_case_id=? and owner_generation=? and parent_job_id=?
                        and definition_kind='DEBUG_SNAPSHOT' and debug_snapshot_digest=?
                        and (plan_snapshot->'initialSupervision'->>'generation')::bigint=?
                        and (plan_snapshot->'initialSupervision'->>'attempt')::integer=?
                        """, (rs, row) -> new Object[]{rs.getInt(1),rs.getTimestamp(2).toInstant()}, scope.tenantId(),scope.sourceAppId(),ref.runId(),
                        run.runId(),item.runCaseId(),lease.generation(),run.asyncJobId(),run.frozenDigest(),lease.generation(),lease.attempt());
                if (facts.size()!=1) throw new IllegalStateException("DEBUG_FLOW_RUN_OWNER_MISMATCH");
                int candidate = (Integer) facts.getFirst()[0]; var expiry = (Instant) facts.getFirst()[1];
                if (window != null && (window != candidate || !deadline.equals(expiry)) || expiry.isAfter(run.deadline()) || !expiry.isAfter(now))
                    throw new IllegalStateException("DEBUG_FLOW_WINDOW_MISMATCH");
                window = candidate; deadline = expiry;
            }
            var supervision = new DebugFlowSupervision(scope,run.runId(),item.runCaseId(),lease.generation(),lease.attempt(),window,deadline,refs);
            if (jdbc.update("""
                    update file_parse_debug_run_case set state='WAITING_NODES',pending_flow_nodes=true,
                        flow_supervision_generation=?,flow_supervision_attempt=?,flow_execution_window_no=?,flow_deadline=?,
                        lease_token=null,lease_until=null,next_run_at=? where tenant_id=? and source_app_id=? and run_id=? and id=?
                        and state='RUNNING' and attempt=? and lease_token=? and lease_until>?
                    """,lease.generation(),lease.attempt(),window,ts(deadline),ts(now.plusSeconds(1)),scope.tenantId(),scope.sourceAppId(),
                    run.runId(),item.runCaseId(),lease.attempt(),item.leaseToken(),ts(now))!=1)
                throw new IllegalStateException("DEBUG_FLOW_SUSPEND_FENCE_CHANGED");
            jdbc.update("""
                    update file_parse_debug_run set state='WAITING_NODES',pending_flow_nodes=true,
                        flow_execution_window_no=greatest(flow_execution_window_no,?),flow_deadline=?
                    where tenant_id=? and source_app_id=? and id=?
                    """,window,ts(deadline),scope.tenantId(),scope.sourceAppId(),run.runId());
            if (!flowSupervision(scope,run.runId(),item.runCaseId()).orElseThrow().equals(supervision))
                throw new IllegalStateException("DEBUG_FLOW_SUPERVISION_CLOSURE_MISMATCH");
            return supervision;
        });
    }
    @Override public Optional<DebugFlowSupervision> flowSupervision(Scope scope, Long runId, Long runCaseId) {
        return jdbc.query("""
                select flow_supervision_generation,flow_supervision_attempt,flow_execution_window_no,flow_deadline
                from file_parse_debug_run_case where tenant_id=? and source_app_id=? and run_id=? and id=?
                and flow_execution_window_no is not null and ((state in ('WAITING_NODES','BLOCKED_UNKNOWN') and pending_flow_nodes)
                    or state in ('RUNNING','WAITING_RESOURCE'))
                """, (rs,row) -> {
                    int window = rs.getInt(3);
                    var refs = jdbc.query("""
                            select id from file_parse_flow_run where tenant_id=? and source_app_id=? and debug_run_id=? and run_case_id=?
                            and owner_kind='DEBUG_CASE' and execution_window_no=? order by id limit 50001
                            """, (r,n) -> new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef(
                            new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(scope.tenantId(),scope.sourceAppId()),r.getLong(1)),
                            scope.tenantId(),scope.sourceAppId(),runId,runCaseId,window);
                    return new DebugFlowSupervision(scope,runId,runCaseId,rs.getLong(1),rs.getInt(2),window,rs.getTimestamp(4).toInstant(),refs);
                },scope.tenantId(),scope.sourceAppId(),runId,runCaseId).stream().findFirst();
    }
    @Override public boolean flowDrained(DebugFlowSupervision supervision) {
        var scope=supervision.scope();
        if (flowSupervision(scope,supervision.runId(),supervision.runCaseId()).filter(supervision::equals).isEmpty())
            throw new IllegalStateException("DEBUG_FLOW_SUPERVISION_CLOSURE_MISMATCH");
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select count(*)=? and count(*) filter (where state not in ('SUCCEEDED','FAILED','CANCELLED'))=0
                from file_parse_flow_run where tenant_id=? and source_app_id=? and owner_kind='DEBUG_CASE'
                    and debug_run_id=? and run_case_id=? and execution_window_no=?
                """,Boolean.class,supervision.flowRefs().size(),scope.tenantId(),scope.sourceAppId(),supervision.runId(),
                    supervision.runCaseId(),supervision.executionWindowNo()));
    }
    @Override public CaseFinalizeLease resumeCaseFlow(DebugFlowSupervision supervision,
            io.saasforge.asynctask.core.AsyncJob parent, Instant now) {
        return transactions.execute(status -> {
            var scope = supervision.scope(); var run = selectRun(scope,supervision.runId(),true).orElseThrow();
            if (!active(run,supervision.generation(),now) || !supervision.deadline().isAfter(now)
                    || !flowSupervision(scope,run.runId(),supervision.runCaseId()).filter(supervision::equals).isPresent()
                    || !run.asyncJobId().equals(parent.jobId()) || !scope.tenantId().equals(parent.tenantId())
                    || !scope.sourceAppId().equals(parent.sourceAppId())
                    || !io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner.JOB_TYPE.equals(parent.jobType())
                    || !io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner.BIZ_TYPE.equals(parent.bizType())
                    || !run.runId().toString().equals(parent.bizId()) || parent.status()!=io.saasforge.asynctask.core.AsyncJobStatus.RUNNING
                    || !run.frozenDigest().equals(parent.payload().get("frozenDigest")))
                throw new IllegalStateException("DEBUG_FLOW_FINALIZE_OWNER_CHANGED");
            var job = jdbc.query("""
                    select timeout_at from async_job where tenant_id=? and source_app_id=? and job_id=? and status='RUNNING'
                    and attempts=? and cancellation_requested_at is null and (timeout_at is null or timeout_at>?) for update
                    """, (rs,row) -> time(rs,"timeout_at"),scope.tenantId(),scope.sourceAppId(),parent.jobId(),parent.attempts(),ts(now));
            if (job.size()!=1) throw new IllegalStateException("DEBUG_FLOW_FINALIZE_PARENT_CHANGED");
            Instant caseDeadline=supervision.deadline();
            if(job.getFirst()!=null && job.getFirst().isBefore(caseDeadline))caseDeadline=job.getFirst();
            if (!flowDrained(supervision)) throw new IllegalStateException("DEBUG_FLOW_NOT_DRAINED");
            var rows = jdbc.query("""
                    update file_parse_debug_run_case set state='RUNNING',pending_flow_nodes=false,lease_token=?,lease_until=?,
                        native_job_attempt=?,next_run_at=null where tenant_id=? and source_app_id=? and run_id=? and id=?
                        and attempt=? and ((state in ('WAITING_NODES','BLOCKED_UNKNOWN') and pending_flow_nodes)
                            or (state='RUNNING' and native_job_attempt<?)
                            or (state='WAITING_RESOURCE' and next_run_at<=? and native_job_attempt<?)) returning *
                    """,this::readRunCase,UUID.randomUUID().toString(),ts(caseDeadline),parent.attempts(),scope.tenantId(),scope.sourceAppId(),
                    run.runId(),supervision.runCaseId(),supervision.caseAttempt(),parent.attempts(),ts(now),parent.attempts());
            if (rows.size()!=1) throw new IllegalStateException("DEBUG_FLOW_FINALIZE_FENCE_CHANGED");
            jdbc.update("""
                    update file_parse_debug_run set state='RUNNING',pending_flow_nodes=exists(
                        select 1 from file_parse_debug_run_case where tenant_id=? and source_app_id=? and run_id=? and pending_flow_nodes)
                    where tenant_id=? and source_app_id=? and id=?
                    """,scope.tenantId(),scope.sourceAppId(),run.runId(),scope.tenantId(),scope.sourceAppId(),run.runId());
            return new CaseFinalizeLease(new Lease(rows.getFirst(),run.generation()),parent.attempts());
        });
    }
    @Override public boolean markWaiting(Scope scope, Long runId, long generation, Instant now) {
        return transactions.execute(status -> {
            var run=selectRun(scope,runId,true).orElseThrow();
            if (!active(run,generation,now)) return false;
            var items=pageRunCases(scope,runId,0,100);
            if (items.stream().anyMatch(item -> item.state()==CaseState.PENDING || item.state()==CaseState.RUNNING)
                    || items.stream().noneMatch(item -> item.state()==CaseState.WAITING_RESOURCE)) return false;
            jdbc.update("update file_parse_debug_run set state='WAITING_RESOURCE' where tenant_id=? and source_app_id=? and id=?",
                    scope.tenantId(),scope.sourceAppId(),runId); return true;
        });
    }
    @Override public boolean completeCase(Lease lease, CaseState state, String outputFile, String outputDigest,
            String diffFile, String diffDigest, long outputBytes, String errorCode, Instant now) {
        if (!List.of(CaseState.PASS, CaseState.FAIL, CaseState.ERROR).contains(state)) throw new IllegalArgumentException("terminal debug result required");
        var value = lease.runCase();
        // Construct the terminal value before entering SQL so malformed result facts cannot spend the run budget.
        new RunCase(value.runCaseId(), value.scope(), value.runId(), value.caseOrder(), value.revisionId(), state,
                value.attempt(), null, null, null, null, outputFile, outputDigest, diffFile, outputBytes, diffDigest, errorCode);
        return transactions.execute(status -> {
            var run = selectRun(value.scope(), value.runId(), true).orElseThrow();
            if (!active(run, lease.generation(), now) || !value.leaseUntil().isAfter(now)) return false;
            if (run.outputBytes() + outputBytes > FileParseDebugRecords.MAXIMUM_RUN_BYTES) throw new IllegalStateException("DEBUG_RUN_OUTPUT_BUDGET_EXCEEDED");
            int changed = jdbc.update("""
                    update file_parse_debug_run_case set state=?,output_file_code=?,output_digest=?,diff_file_code=?,diff_digest=?,output_bytes=output_bytes+?,
                        error_code=?,completed_at=?,lease_token=null,lease_until=null where tenant_id=? and source_app_id=? and run_id=? and id=?
                        and state='RUNNING' and attempt=? and lease_token=? and lease_until>?
                    """, state.name(), outputFile, outputDigest, diffFile, diffDigest, outputBytes, errorCode, ts(now), value.scope().tenantId(),
                    value.scope().sourceAppId(), value.runId(), value.runCaseId(), value.attempt(), value.leaseToken(), ts(now));
            if (changed == 0) return false;
            jdbc.update("update file_parse_debug_run set output_bytes=output_bytes+? where tenant_id=? and source_app_id=? and id=?",
                    outputBytes, value.scope().tenantId(), value.scope().sourceAppId(), value.runId());
            return true;
        });
    }
    @Override public boolean deferCase(Lease lease, Instant nextRunAt, Instant now) {
        var value = lease.runCase();
        return transactions.execute(status -> {
            var run = selectRun(value.scope(), value.runId(), true).orElseThrow();
            if (!active(run, lease.generation(), now) || !value.leaseUntil().isAfter(now)) return false;
            if (!nextRunAt.isAfter(now) || !nextRunAt.isBefore(run.deadline())) throw new IllegalStateException("DEBUG_RESOURCE_WAIT_EXPIRED");
            int changed = jdbc.update("""
                    update file_parse_debug_run_case set state='WAITING_RESOURCE',next_run_at=?,lease_token=null,lease_until=null
                    where tenant_id=? and source_app_id=? and run_id=? and id=? and state='RUNNING' and attempt=? and lease_token=?
                    """, ts(nextRunAt), value.scope().tenantId(), value.scope().sourceAppId(), value.runId(), value.runCaseId(), value.attempt(), value.leaseToken());
            if (changed == 0) return false;
            jdbc.update("update file_parse_debug_run set state='WAITING_RESOURCE' where tenant_id=? and source_app_id=? and id=?",
                    value.scope().tenantId(), value.scope().sourceAppId(), value.runId());
            return true;
        });
    }
    @Override public boolean cancel(Scope scope, Long runId, Long actor, Instant now) {
        requireActor(actor, null);
        return transactions.execute(status -> {
            var run = selectRun(scope, runId, true).orElseThrow();
            if (terminal(run.state())) return false;
            jdbc.update("""
                    update file_parse_debug_run_case set state='CANCELLED',pending_flow_nodes=false,completed_at=?,lease_token=null,lease_until=null,next_run_at=null
                    where tenant_id=? and source_app_id=? and run_id=? and state in ('PENDING','RUNNING','WAITING_RESOURCE','WAITING_NODES','BLOCKED_UNKNOWN')
                    """, ts(now), scope.tenantId(), scope.sourceAppId(), runId);
            var cases = pageRunCases(scope, runId, 0, 100);
            jdbc.update("""
                    update file_parse_debug_run set state='CANCELLED',pending_flow_nodes=false,generation=generation+1,retention_expires_at=?::timestamptz+retention_seconds*interval '1 second',completed_at=?,cancelled_at=?,cancelled_by=?,
                    pass_count=?,fail_count=?,error_count=?,cancelled_count=? where tenant_id=? and source_app_id=? and id=?
                    """, ts(now), ts(now), ts(now), actor, count(cases, CaseState.PASS), count(cases, CaseState.FAIL), count(cases, CaseState.ERROR),
                    count(cases, CaseState.CANCELLED), scope.tenantId(), scope.sourceAppId(), runId);
            return true;
        });
    }
    @Override public boolean finish(Scope scope, Long runId, long generation, Instant now) {
        return transactions.execute(status -> {
            var run = selectRun(scope, runId, true).orElseThrow();
            if (!active(run, generation, now)) return false;
            var cases = pageRunCases(scope, runId, 0, 100);
            if (cases.size() != run.caseCount() || cases.stream().anyMatch(c -> List.of(CaseState.PENDING, CaseState.RUNNING, CaseState.WAITING_RESOURCE, CaseState.WAITING_NODES, CaseState.BLOCKED_UNKNOWN).contains(c.state()))) return false;
            jdbc.update("""
                    update file_parse_debug_run set state='COMPLETED',retention_expires_at=?::timestamptz+retention_seconds*interval '1 second',completed_at=?,pass_count=?,fail_count=?,error_count=?,cancelled_count=?
                    where tenant_id=? and source_app_id=? and id=?
                    """, ts(now), ts(now), count(cases, CaseState.PASS), count(cases, CaseState.FAIL), count(cases, CaseState.ERROR), count(cases, CaseState.CANCELLED),
                    scope.tenantId(), scope.sourceAppId(), runId);
            return true;
        });
    }
    @Override public void lockSourceRequests(Scope scope, List<Long> ids) {
        transactionRequired();
        for (Long id : ids.stream().distinct().sorted().toList()) {
            var present = jdbc.queryForList("select id from file_parse_request where tenant_id=? and source_app_id=? and id=? for update",
                    Long.class, scope.tenantId(), scope.sourceAppId(), id);
            if (present.size() != 1) throw new IllegalArgumentException("DEBUG_SOURCE_UNAVAILABLE");
        }
    }
    @Override public void bindPins(Scope scope, OwnerType ownerType, Long ownerId, String closureDigest,
            List<Dependency> dependencies, Long actor, String executionReference, Instant now) {
        transactionRequired(); requireActor(actor, executionReference); FileParseDebugRecords.digest(closureDigest);
        if (dependencies.isEmpty()) throw new IllegalArgumentException("debug pin needs complete dependencies");
        lockSourceRequests(scope, dependencies.stream().map(Dependency::sourceRequestId).toList());
        if (ownerType == OwnerType.RUN) selectRun(scope, ownerId, true).orElseThrow();
        else if (findRevision(scope, ownerId).isEmpty()) throw new IllegalArgumentException("debug revision owner missing");
        for (var dependency : dependencies) {
            jdbc.update("""
                    insert into file_parse_debug_source_pin(id,tenant_id,source_app_id,owner_type,owner_id,source_request_id,group_id,root_code,
                        dependency_kind,dependency_id,dependency_digest,closure_digest,file_code,page_index,bound_by_type,bound_by_id,bound_execution_ref,bound_at)
                    values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """, MybatisPlusIdGenerator.nextId(), scope.tenantId(), scope.sourceAppId(), ownerType.name(), ownerId, dependency.sourceRequestId(),
                    dependency.groupId(), dependency.rootCode(), dependency.kind().name(), dependency.dependencyId(), dependency.digest(), closureDigest,
                    dependency.fileCode(), dependency.pageIndex(), actor == null ? "SYSTEM" : "SYS_USER", actor, executionReference, ts(now));
            if (ownerType == OwnerType.RUN) jdbc.update("""
                    insert into file_parse_debug_run_source(id,tenant_id,source_app_id,run_id,source_request_id,group_id,root_code,
                        dependency_kind,dependency_id,dependency_digest,file_code,page_index) values(?,?,?,?,?,?,?,?,?,?,?,?)
                    """, MybatisPlusIdGenerator.nextId(), scope.tenantId(), scope.sourceAppId(), ownerId, dependency.sourceRequestId(), dependency.groupId(),
                    dependency.rootCode(), dependency.kind().name(), dependency.dependencyId(), dependency.digest(), dependency.fileCode(), dependency.pageIndex());
        }
    }
    @Override public int releasePins(Scope scope, OwnerType ownerType, Long ownerId, Long actor, String executionReference, Instant now) {
        transactionRequired(); requireActor(actor, executionReference);
        var dependencies = pinnedDependencies(scope, ownerType, ownerId);
        lockSourceRequests(scope, dependencies.stream().map(Dependency::sourceRequestId).toList());
        if (ownerType == OwnerType.RUN && !terminal(selectRun(scope, ownerId, true).orElseThrow().state()))
            throw new IllegalStateException("DEBUG_ACTIVE_RUN_PIN_REQUIRED");
        return jdbc.update("""
                update file_parse_debug_source_pin set unbound_by_type=?,unbound_by_id=?,unbound_execution_ref=?,unbound_at=?,version_no=version_no+1
                where tenant_id=? and source_app_id=? and owner_type=? and owner_id=? and unbound_at is null
                """, actor == null ? "SYSTEM" : "SYS_USER", actor, executionReference, ts(now), scope.tenantId(), scope.sourceAppId(), ownerType.name(), ownerId);
    }
    @Override public List<Dependency> pinnedDependencies(Scope scope, OwnerType type, Long ownerId) {
        return jdbc.query("""
                select * from file_parse_debug_source_pin where tenant_id=? and source_app_id=? and owner_type=? and owner_id=? and unbound_at is null
                order by source_request_id,dependency_kind,dependency_id
                """, (rs, row) -> new Dependency(rs.getLong("source_request_id"), nullableLong(rs, "group_id"), rs.getString("root_code"),
                DependencyKind.valueOf(rs.getString("dependency_kind")), rs.getLong("dependency_id"), rs.getString("dependency_digest"), rs.getString("file_code"),
                rs.getObject("page_index", Integer.class)), scope.tenantId(), scope.sourceAppId(), type.name(), ownerId);
    }
    @Override public boolean hasRequestPins(Scope scope, Long requestId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from file_parse_debug_source_pin where tenant_id=? and source_app_id=? and source_request_id=? and unbound_at is null)",
                Boolean.class, scope.tenantId(), scope.sourceAppId(), requestId));
    }
    @Override public boolean hasRequiredBindingPins(Scope scope,String fileCode,String bizType,String bizId,String bizRole) {
        if ("FILE_PARSE_REQUEST".equals(bizType)) return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from file_parse_debug_source_pin p
                    left join file_parse_artifact a on a.tenant_id=p.tenant_id and a.source_app_id=p.source_app_id
                        and a.artifact_id=p.dependency_id and a.request_id=p.source_request_id
                    where p.tenant_id=? and p.source_app_id=? and p.file_code=? and p.unbound_at is null
                        and p.source_request_id::text=? and p.dependency_kind='ARTIFACT'
                        and (a.artifact_id is null or a.artifact_role=?))
                """,Boolean.class,scope.tenantId(),scope.sourceAppId(),fileCode,bizId,bizRole));
        if ("FILE_PARSE_DEBUG_RUN".equals(bizType)) return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from file_parse_debug_run_case c
                    where c.tenant_id=? and c.source_app_id=? and c.run_id::text=?
                        and ((('CASE_'||c.id::text||'_OUTPUT')=? and c.output_file_code=?)
                            or (('CASE_'||c.id::text||'_DIFF')=? and c.diff_file_code=?)
                            or exists(select 1 from file_parse_debug_technical_file t where t.tenant_id=c.tenant_id and t.source_app_id=c.source_app_id
                                and t.run_id=c.run_id and t.run_case_id=c.id and ('CASE_'||c.id::text||'_'||t.role)=? and t.file_code=?))
                        and exists(select 1 from file_parse_debug_source_pin p
                            where p.tenant_id=c.tenant_id and p.source_app_id=c.source_app_id
                                and p.file_code=? and p.dependency_kind='FILE' and p.unbound_at is null))
                """,Boolean.class,scope.tenantId(),scope.sourceAppId(),bizId,bizRole,fileCode,bizRole,fileCode,bizRole,fileCode,fileCode));
        if ("FILE_PARSE_DEBUG_GOLDEN".equals(bizType)) return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from file_parse_debug_case_revision r
                    where r.tenant_id=? and r.source_app_id=? and r.case_id::text=? and ('REVISION_'||r.id::text)=?
                        and r.expected_file_code=? and exists(select 1 from file_parse_debug_source_pin p
                            where p.tenant_id=r.tenant_id and p.source_app_id=r.source_app_id
                                and p.file_code=r.expected_file_code and p.dependency_kind='FILE' and p.unbound_at is null))
                """,Boolean.class,scope.tenantId(),scope.sourceAppId(),bizId,bizRole,fileCode));
        return false;
    }
    @Override public boolean hasFilePins(Scope scope, String fileCode) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from file_parse_debug_source_pin where tenant_id=? and source_app_id=? and file_code=? and unbound_at is null)",
                Boolean.class, scope.tenantId(), scope.sourceAppId(), fileCode));
    }
    @Override public boolean hasRunRetentionBlockers(Scope scope,Long runId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from file_parse_debug_run r where r.tenant_id=? and r.source_app_id=? and r.resume_from_run_id=?)
                    or exists(select 1 from file_parse_debug_source_pin p join file_parse_debug_run_case c
                        on c.tenant_id=p.tenant_id and c.source_app_id=p.source_app_id and c.id=p.dependency_id
                        where p.tenant_id=? and p.source_app_id=? and c.run_id=? and p.dependency_kind='REUSED_RUN_CASE' and p.unbound_at is null)
                    or exists(select 1 from file_parse_debug_staging s where s.tenant_id=? and s.source_app_id=? and s.run_id=? and s.state<>'PUBLISHED')
                """,Boolean.class,scope.tenantId(),scope.sourceAppId(),runId,scope.tenantId(),scope.sourceAppId(),runId,
                scope.tenantId(),scope.sourceAppId(),runId));
    }
    @Override public boolean hasCaseRetentionBlockers(Scope scope,Long caseId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from file_parse_debug_run_case c join file_parse_debug_case_revision r
                    on r.tenant_id=c.tenant_id and r.source_app_id=c.source_app_id and r.id=c.revision_id
                    where c.tenant_id=? and c.source_app_id=? and r.case_id=?)
                    or exists(select 1 from file_parse_debug_source_pin p join file_parse_debug_case_revision r
                        on r.tenant_id=p.tenant_id and r.source_app_id=p.source_app_id and r.id=p.owner_id
                        where p.tenant_id=? and p.source_app_id=? and p.owner_type='REVISION' and p.unbound_at is null and r.case_id=?)
                    or exists(select 1 from file_parse_debug_staging s where s.tenant_id=? and s.source_app_id=? and s.case_id=? and s.state<>'PUBLISHED')
                """,Boolean.class,scope.tenantId(),scope.sourceAppId(),caseId,scope.tenantId(),scope.sourceAppId(),caseId,
                scope.tenantId(),scope.sourceAppId(),caseId));
    }
    private void validateResume(Run run) {
        if (run.state() != RunState.PENDING || run.generation() != 0 || run.outputBytes() != 0)
            throw new IllegalArgumentException("new run must start pending with a new generation and output budget");
        if (run.resumeFromRunId() == null) {
            if (run.reuseDepth() != 0) throw new IllegalArgumentException("ordinary run has no reuse depth");
            return;
        }
        var visited = new java.util.HashSet<Long>();
        visited.add(run.runId());
        Run parent = findRun(run.scope(), run.resumeFromRunId()).orElseThrow(() -> new IllegalArgumentException("resume source unavailable"));
        if (!terminal(parent.state()) || parent.reuseDepth() + 1 != run.reuseDepth() || run.mode() != parent.mode()
                || run.caseCount() != parent.caseCount() || !run.frozenDigest().equals(parent.frozenDigest())
                || !io.saasforge.fileparsing.core.crypto.CanonicalJson.toCanonicalString(run.frozenDefinition())
                    .equals(io.saasforge.fileparsing.core.crypto.CanonicalJson.toCanonicalString(parent.frozenDefinition())))
            throw new IllegalArgumentException("DEBUG_RESUME_SNAPSHOT_MISMATCH");
        int depth = 0;
        while (parent != null) {
            if (!visited.add(parent.runId()) || ++depth > 8) throw new IllegalArgumentException("DEBUG_REUSE_CHAIN_INVALID");
            parent = parent.resumeFromRunId() == null ? null : findRun(run.scope(), parent.resumeFromRunId())
                    .orElseThrow(() -> new IllegalArgumentException("resume ancestor unavailable"));
        }
        if (depth != run.reuseDepth()) throw new IllegalArgumentException("DEBUG_REUSE_CHAIN_INVALID");
    }
    private void validateReuse(Run run, RunCase value) {
        if (value.attempt() != 0) throw new IllegalArgumentException("new case cannot inherit attempt or lease");
        if (value.reusedFromRunCaseId() == null) {
            if (value.state() != CaseState.PENDING || value.outputFileCode()!=null || value.outputDigest()!=null || value.diffFileCode()!=null || value.diffDigest()!=null)
                throw new IllegalArgumentException("new case requires execution or an explicit reuse reference");
            if(value.outputBytes()!=0) {
                if(run.resumeFromRunId()==null)throw new IllegalArgumentException("partial File retention requires explicit resume");
                var parent=findRun(run.scope(),run.resumeFromRunId()).orElseThrow();
                var source=pageRunCases(run.scope(),parent.runId(),0,100).stream().filter(item -> item.caseOrder()==value.caseOrder()
                        && item.revisionId().equals(value.revisionId())).findFirst().orElseThrow();
                var retained=io.saasforge.fileparsing.application.debug.FileParseDebugResumeFiles.read(this,parent,source);
                if(value.outputBytes()!=io.saasforge.fileparsing.application.debug.FileParseDebugResumeFiles.bytes(retained)
                        || !pinnedDependencies(run.scope(),OwnerType.RUN,run.runId()).containsAll(
                            io.saasforge.fileparsing.application.debug.FileParseDebugResumeFiles.dependencies(retained,source)))
                    throw new IllegalArgumentException("DEBUG_REUSE_TECHNICAL_CLOSURE_CHANGED");
            }
            return;
        }
        if (run.resumeFromRunId() == null) throw new IllegalArgumentException("reuse requires explicit resume");
        var source = jdbc.query("select * from file_parse_debug_run_case where tenant_id=? and source_app_id=? and run_id=? and id=?",
                this::readRunCase, value.scope().tenantId(), value.scope().sourceAppId(), run.resumeFromRunId(), value.reusedFromRunCaseId())
                .stream().findFirst().orElseThrow(() -> new IllegalArgumentException("reused case unavailable"));
        if (!List.of(CaseState.PASS, CaseState.FAIL).contains(source.state()) || source.state() != value.state()
                || source.caseOrder() != value.caseOrder() || !source.revisionId().equals(value.revisionId())
                || !Objects.equals(source.outputFileCode(), value.outputFileCode()) || !Objects.equals(source.outputDigest(), value.outputDigest())
                || !Objects.equals(source.diffFileCode(), value.diffFileCode()) || !Objects.equals(source.diffDigest(), value.diffDigest())
                || source.outputBytes() != value.outputBytes() || value.errorCode() != null)
            throw new IllegalArgumentException("DEBUG_REUSE_FACT_MISMATCH");
    }
    private CaseRecord readCase(ResultSet rs, int row) throws SQLException {
        return new CaseRecord(rs.getLong("id"), scope(rs), rs.getString("code"), rs.getString("description"),
                json.readValue(rs.getString("tags"), new TypeReference<List<String>>() { }), nullableLong(rs, "current_revision_id"), rs.getBoolean("archived"),
                rs.getLong("created_by"), rs.getLong("updated_by"), rs.getLong("version_no"), time(rs,"created_at"), time(rs,"updated_at"));
    }
    private Revision readRevision(ResultSet rs, int row) throws SQLException {
        return new Revision(rs.getLong("id"), scope(rs), rs.getLong("case_id"), rs.getInt("revision_no"), nullableLong(rs,"previous_revision_id"),
                rs.getLong("source_request_id"), json.readTree(rs.getString("source_selection")), rs.getString("source_digest"), rs.getString("expected_file_code"),
                rs.getString("expected_digest"), json.readValue(rs.getString("assertions"), FileParseGoldenAssertions.class), rs.getLong("action_by"), time(rs,"action_at"));
    }
    private Run readRun(ResultSet rs, int row) throws SQLException {
        return new Run(rs.getLong("id"), scope(rs), Mode.valueOf(rs.getString("mode")), RunState.valueOf(rs.getString("state")), rs.getString("idempotency_key"),
                rs.getString("frozen_digest"), json.readTree(rs.getString("frozen_definition")), rs.getLong("requested_by"), rs.getLong("async_job_id"),
                nullableLong(rs,"resume_from_run_id"), rs.getInt("reuse_depth"), rs.getLong("generation"), rs.getInt("case_count"), rs.getInt("pass_count"),
                rs.getInt("fail_count"), rs.getInt("error_count"), rs.getInt("cancelled_count"), rs.getLong("output_bytes"), time(rs,"created_at"), time(rs,"deadline"),
                time(rs,"completed_at"), nullableLong(rs,"cancelled_by"), time(rs,"cancelled_at"));
    }
    private RunCase readRunCase(ResultSet rs, int row) throws SQLException {
        return new RunCase(rs.getLong("id"), scope(rs), rs.getLong("run_id"), rs.getInt("case_order"), rs.getLong("revision_id"), CaseState.valueOf(rs.getString("state")),
                rs.getInt("attempt"), rs.getString("lease_token"), time(rs,"lease_until"), time(rs,"next_run_at"), nullableLong(rs,"reused_from_run_case_id"),
                rs.getString("output_file_code"), rs.getString("output_digest"), rs.getString("diff_file_code"), rs.getLong("output_bytes"), rs.getString("diff_digest"), rs.getString("error_code"));
    }
    private static boolean active(Run run, long generation, Instant now) { return !terminal(run.state()) && run.generation() == generation && run.deadline().isAfter(now); }
    private static boolean terminal(RunState state) { return List.of(RunState.COMPLETED, RunState.CANCELLED, RunState.ERROR).contains(state); }
    private static int count(List<RunCase> cases, CaseState state) { return (int) cases.stream().filter(item -> item.state() == state).count(); }
    private static Scope scope(ResultSet rs) throws SQLException { return new Scope(rs.getLong("tenant_id"), rs.getLong("source_app_id")); }
    private static Long nullableLong(ResultSet rs, String column) throws SQLException { return rs.getObject(column, Long.class); }
    private static Instant time(ResultSet rs, String column) throws SQLException { var value = rs.getTimestamp(column); return value == null ? null : value.toInstant(); }
    private static Timestamp ts(Instant instant) { return instant == null ? null : Timestamp.from(instant); }
    private static void transactionRequired() { if (!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("debug mutation requires an application transaction"); }
    private static void page(int offset, int limit) { if (offset < 0 || limit < 1 || limit > 100) throw new IllegalArgumentException("invalid debug page"); }
    private static void requireActor(Long actor, String ref) {
        if (actor == null ? ref == null || ref.isBlank() : actor < 1 || ref != null) throw new IllegalArgumentException("real actor or explicit SYSTEM execution required");
    }
}

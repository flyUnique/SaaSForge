package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.fileparsing.adapter.retention.FileParseRetentionCandidateRow;
import io.saasforge.fileparsing.port.FileParseDispatchScope;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

@Mapper
public interface FileParseStageReceiptMapper extends BaseMapper<FileParseStageReceiptEntity> {

    @Update("""
            update file_parse_stage_receipt receipt
            set output_payload = cast(#{payload} as jsonb),
                output_payload_digest = #{payloadDigest},
                output_schema_version = #{schemaVersion},
                output_safe_context = cast(#{safeContextJson} as jsonb)
            where receipt.tenant_id = #{tenantId}
              and receipt.source_app_id = #{sourceAppId}
              and receipt.id = #{receiptId}
              and receipt.version_no = #{expectedVersionNo}
              and receipt.request_generation = #{requestGeneration}
              and receipt.stage_attempt = #{stageAttempt}
              and receipt.status in ('PREPARED', 'WAITING_CALLBACK')
              and receipt.output_payload is null
              and exists (
                  select 1
                  from file_parse_request request
                  where request.id = receipt.request_id
                    and request.tenant_id = receipt.tenant_id
                    and request.source_app_id = receipt.source_app_id
                    and request.version_no = receipt.request_generation
                    and request.status in ('CREATED', 'PROCESSING', 'WAITING_CALLBACK')
              )
            """)
    int saveStageOutput(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("receiptId") Long receiptId,
            @Param("expectedVersionNo") long expectedVersionNo,
            @Param("requestGeneration") long requestGeneration,
            @Param("stageAttempt") int stageAttempt,
            @Param("payload") String payload,
            @Param("payloadDigest") String payloadDigest,
            @Param("schemaVersion") String schemaVersion,
            @Param("safeContextJson") String safeContextJson
    );

    @Select("""
            select tenant_id,
                   source_app_id
            from file_parse_stage_receipt
            where status = 'DISPATCH_PENDING'
            group by tenant_id, source_app_id
            order by min(created_at), tenant_id, source_app_id
            limit #{limit}
            """)
    @ConstructorArgs({
            @Arg(column = "tenant_id", javaType = Long.class),
            @Arg(column = "source_app_id", javaType = Long.class)
    })
    List<FileParseDispatchScope> findDispatchPendingScopes(@Param("limit") int limit);

    @Select("""
            select * from file_parse_stage_receipt
            where tenant_id = #{tenantId}
              and source_app_id = #{sourceAppId}
              and status = 'DISPATCH_PENDING'
            order by created_at, id
            limit #{limit}
            for update skip locked
            """)
    List<FileParseStageReceiptEntity> claimDispatchPending(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("limit") int limit
    );

    @Select("""
            select * from file_parse_stage_receipt
            where tenant_id = #{tenantId}
              and source_app_id = #{sourceAppId}
              and id = #{receiptId}
              and status = 'DISPATCH_PENDING'
            limit 1
            for update skip locked
            """)
    FileParseStageReceiptEntity claimDispatchPendingById(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("receiptId") Long receiptId
    );

    @Select("""
            select * from file_parse_stage_receipt
            where tenant_id = #{tenantId}
              and source_app_id = #{sourceAppId}
              and id = #{receiptId}
            limit 1
            """)
    FileParseStageReceiptEntity selectReceiptById(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("receiptId") Long receiptId
    );

    @Select("""
            select * from file_parse_stage_receipt
            where tenant_id = #{tenantId} and source_app_id = #{sourceAppId}
              and request_id = #{requestId} and id = #{receiptId} and status = 'PREPARED'
            for update
            """)
    FileParseStageReceiptEntity selectPreparedByIdForUpdate(@Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId, @Param("requestId") Long requestId, @Param("receiptId") Long receiptId);

    @Select("""
            select * from file_parse_stage_receipt
            where tenant_id = #{tenantId}
              and source_app_id = #{sourceAppId}
              and request_id = #{requestId}
            order by stage_order desc, id desc
            limit 1
            """)
    FileParseStageReceiptEntity selectLatestByRequestId(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("requestId") Long requestId
    );

    @Select("""
            <script>
            SELECT DISTINCT ON (request_id) *
            FROM file_parse_stage_receipt
            WHERE tenant_id = #{tenantId}
              AND source_app_id = #{sourceAppId}
              AND request_id IN
              <foreach collection="requestIds" item="requestId" open="(" separator="," close=")">
                  #{requestId}
              </foreach>
            ORDER BY request_id, stage_order DESC, stage_attempt DESC, id DESC
            </script>
            """)
    List<FileParseStageReceiptEntity> selectLatestByRequestIds(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("requestIds") List<Long> requestIds
    );

    @Select("""
            select * from file_parse_stage_receipt
            where tenant_id = #{tenantId}
              and source_app_id = #{sourceAppId}
              and request_id = #{requestId}
              and stage_code = #{stageCode}
              and stage_attempt = #{stageAttempt}
            limit 1
            """)
    FileParseStageReceiptEntity selectByStageAttempt(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("requestId") Long requestId,
            @Param("stageCode") String stageCode,
            @Param("stageAttempt") int stageAttempt
    );

    @Select("""
            select * from file_parse_stage_receipt
            where tenant_id = #{tenantId} and source_app_id = #{sourceAppId} and id = #{receiptId}
              and status = 'WAITING_CALLBACK'
            for update skip locked
            """)
    FileParseStageReceiptEntity trySelectWaitingCallbackByIdForUpdate(@Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId, @Param("receiptId") Long receiptId);

    @Select("""
            select * from file_parse_stage_receipt
            where tenant_id = #{tenantId}
              and invocation_code = #{invocationCode}
            limit 1
            for update
            """)
    FileParseStageReceiptEntity selectByInvocationCodeForUpdate(
            @Param("tenantId") Long tenantId,
            @Param("invocationCode") String invocationCode
    );

    @Update("""
            update file_parse_stage_receipt
            set status = #{nextStatus},
                safe_metrics = cast(#{safeMetricsJson} as jsonb),
                error_code = #{errorCode},
                retryable = #{retryable},
                dispatched_at = #{dispatchedAt},
                completed_at = case when #{nextStatus} in ('FAILED', 'CANCELLED') then #{dispatchedAt} else completed_at end,
                version_no = version_no + 1
            where tenant_id = #{tenantId}
              and id = #{receiptId}
              and version_no = #{expectedVersionNo}
              and status = 'DISPATCH_PENDING'
            """)
    int transitionDispatchPending(
            @Param("tenantId") Long tenantId,
            @Param("receiptId") Long receiptId,
            @Param("expectedVersionNo") long expectedVersionNo,
            @Param("nextStatus") String nextStatus,
            @Param("dispatchedAt") Instant dispatchedAt,
            @Param("errorCode") String errorCode,
            @Param("retryable") boolean retryable,
            @Param("safeMetricsJson") String safeMetricsJson
    );

    @Update("""
            update file_parse_stage_receipt
            set status = 'WAITING_CALLBACK',
                safe_metrics = safe_metrics || jsonb_build_object(
                    'dispatchReference', cast(#{dispatchReference} as text),
                    'dispatchJobId', cast(#{dispatchJobId} as text),
                    'dispatchAttempt', #{dispatchAttempt},
                    'acceptanceUnknown', true,
                    'errorCode', 'ACCEPTANCE_UNKNOWN'),
                dispatched_at = #{dispatchedAt}, version_no = version_no + 1
            where tenant_id = #{tenantId} and source_app_id = #{sourceAppId} and id = #{receiptId}
              and version_no = #{expectedVersionNo} and status = 'DISPATCH_PENDING' and dispatched_at is null
            """)
    int claimRemoteDispatchPublication(@Param("tenantId") Long tenantId, @Param("sourceAppId") Long sourceAppId,
            @Param("receiptId") Long receiptId, @Param("expectedVersionNo") long expectedVersionNo,
            @Param("dispatchedAt") Instant dispatchedAt, @Param("dispatchReference") String dispatchReference,
            @Param("dispatchJobId") Long dispatchJobId, @Param("dispatchAttempt") int dispatchAttempt);

    @Update("""
            update file_parse_stage_receipt
            set safe_metrics = (safe_metrics - 'errorCode') || jsonb_strip_nulls(jsonb_build_object(
                    'acceptanceUnknown', #{acceptanceUnknown},
                    'providerRequestId', cast(#{providerRequestId,jdbcType=VARCHAR} as text),
                    'errorCode', case when #{acceptanceUnknown} then 'ACCEPTANCE_UNKNOWN' end)),
                version_no = version_no + 1
            where tenant_id = #{tenantId} and source_app_id = #{sourceAppId} and id = #{receiptId}
              and version_no = #{expectedVersionNo} and status = 'WAITING_CALLBACK'
              and safe_metrics->>'dispatchReference' is not null
            """)
    int recordRemoteDispatchOutcome(@Param("tenantId") Long tenantId, @Param("sourceAppId") Long sourceAppId,
            @Param("receiptId") Long receiptId, @Param("expectedVersionNo") long expectedVersionNo,
            @Param("acceptanceUnknown") boolean acceptanceUnknown, @Param("providerRequestId") String providerRequestId);

    @Update("""
            update file_parse_stage_receipt
            set status = #{nextStatus},
                output_digest = #{outputDigest},
                output_artifact_refs = cast(#{outputArtifactRefsJson} as jsonb),
                safe_metrics = case when safe_metrics->>'dispatchReference' is null then cast(#{safeMetricsJson} as jsonb)
                    else cast(#{safeMetricsJson} as jsonb) || jsonb_build_object('dispatchReference', safe_metrics->'dispatchReference',
                        'dispatchJobId', safe_metrics->'dispatchJobId', 'dispatchAttempt', safe_metrics->'dispatchAttempt') end,
                error_code = #{errorCode},
                retryable = #{retryable},
                completed_at = #{completedAt},
                version_no = version_no + 1
            where tenant_id = #{tenantId}
              and id = #{receiptId}
              and version_no = #{expectedVersionNo}
              and status = 'WAITING_CALLBACK'
            """)
    int transitionWaitingCallback(
            @Param("tenantId") Long tenantId,
            @Param("receiptId") Long receiptId,
            @Param("expectedVersionNo") long expectedVersionNo,
            @Param("nextStatus") String nextStatus,
            @Param("outputDigest") String outputDigest,
            @Param("outputArtifactRefsJson") String outputArtifactRefsJson,
            @Param("safeMetricsJson") String safeMetricsJson,
            @Param("errorCode") String errorCode,
            @Param("retryable") boolean retryable,
            @Param("completedAt") Instant completedAt
    );

    @Update("""
            update file_parse_stage_receipt
            set status = #{nextStatus},
                output_digest = #{outputDigest},
                output_artifact_refs = cast(#{outputArtifactRefsJson} as jsonb),
                safe_metrics = cast(#{safeMetricsJson} as jsonb),
                error_code = #{errorCode},
                retryable = #{retryable},
                completed_at = #{completedAt},
                version_no = #{expectedVersionNo} + 1
            where tenant_id = #{tenantId}
              and source_app_id = #{sourceAppId}
              and id = #{receiptId}
              and version_no = #{expectedVersionNo}
              and status = 'PREPARED'
            """)
    int completePrepared(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("receiptId") Long receiptId,
            @Param("expectedVersionNo") long expectedVersionNo,
            @Param("nextStatus") String nextStatus,
            @Param("outputDigest") String outputDigest,
            @Param("outputArtifactRefsJson") String outputArtifactRefsJson,
            @Param("safeMetricsJson") String safeMetricsJson,
            @Param("errorCode") String errorCode,
            @Param("retryable") boolean retryable,
            @Param("completedAt") Instant completedAt
    );

    @Update("""
            update file_parse_stage_receipt
            set status = #{nextStatus},
                retryable = false,
                completed_at = #{completedAt},
                version_no = version_no + 1
            where tenant_id = #{tenantId}
              and source_app_id = #{sourceAppId}
              and request_id = #{requestId}
              and async_job_id = #{asyncJobId}
              and stage_code = #{stageCode}
              and stage_order = #{stageOrder}
              and stage_attempt = #{stageAttempt}
              and status = 'WAITING_CONFIRMATION'
            """)
    int resolveWaitingConfirmation(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("requestId") Long requestId,
            @Param("asyncJobId") Long asyncJobId,
            @Param("stageCode") String stageCode,
            @Param("stageOrder") int stageOrder,
            @Param("stageAttempt") int stageAttempt,
            @Param("nextStatus") String nextStatus,
            @Param("completedAt") Instant completedAt
    );

    @Update("""
            update file_parse_stage_receipt
            set status = 'CANCELLED',
                completed_at = #{now},
                version_no = version_no + 1
            where tenant_id = #{tenantId}
              and source_app_id = #{sourceAppId}
              and async_job_id = #{asyncJobId}
              and job_attempt = #{jobAttempt}
              and status = 'DISPATCH_PENDING'
            """)
    int cancelDispatchPendingByJob(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("asyncJobId") Long asyncJobId,
            @Param("jobAttempt") int jobAttempt,
            @Param("now") Instant now
    );

    @Update("""
            update file_parse_stage_receipt
            set status = 'CANCELLED',
                completed_at = #{now},
                version_no = version_no + 1
            where tenant_id = #{tenantId}
              and source_app_id = #{sourceAppId}
              and request_id = #{requestId}
              and status in ('PREPARED', 'DISPATCH_PENDING', 'WAITING_CALLBACK', 'WAITING_CONFIRMATION')
            """)
    int cancelActiveByRequest(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("requestId") Long requestId,
            @Param("now") Instant now
    );

    @Select("""
            <script>
            SELECT request.id AS request_id,
                   request.terminal_at AS terminal_at
            FROM file_parse_request request
            WHERE request.tenant_id = #{tenantId}
              AND request.source_app_id = #{sourceAppId}
              AND request.terminal_at IS NOT NULL
              """ + FileParseRetentionSql.ARTIFACT_ELIGIBLE + """
              AND EXISTS (
                  SELECT 1
                  FROM file_parse_stage_receipt receipt
                  WHERE receipt.tenant_id = request.tenant_id
                    AND receipt.source_app_id = request.source_app_id
                    AND receipt.request_id = request.id
                    AND (receipt.output_artifact_refs != '{}'::jsonb OR EXISTS (
                        SELECT 1 FROM file_parse_artifact diagnostic
                        WHERE diagnostic.tenant_id=request.tenant_id AND diagnostic.source_app_id=request.source_app_id
                            AND diagnostic.request_id=request.id AND diagnostic.artifact_role='EVIDENCE'
                            AND diagnostic.safe_summary->>'schema'='layout-diagnostics-v2' ))
              )
              <if test="cursorAt != null">
              AND (request.terminal_at, request.id) &gt; (#{cursorAt}, #{cursorId})
              </if>
            ORDER BY request.terminal_at ASC, request.id ASC
            LIMIT #{limit}
            </script>
            """)
    @ConstructorArgs({
            @Arg(column = "request_id", javaType = Long.class, id = true),
            @Arg(column = "terminal_at", javaType = Instant.class)
    })
    List<FileParseRetentionCandidateRow> findArtifactRetentionCandidates(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("cutoff") Instant cutoff,
            @Param("cursorAt") Instant cursorAt,
            @Param("cursorId") Long cursorId,
            @Param("limit") int limit
    );

    @Select("""
            <script>
            SELECT request.id FROM file_parse_request request
            WHERE request.tenant_id = #{tenantId}
              AND request.source_app_id = #{sourceAppId}
              AND request.terminal_at IS NOT NULL
              AND request.id IN
              <foreach collection="requestIds" item="requestId" open="(" separator="," close=")">
                  #{requestId}
              </foreach>
            """ + FileParseRetentionSql.ARTIFACT_ELIGIBLE + """
              AND EXISTS (
                  SELECT 1 FROM file_parse_stage_receipt receipt
                  WHERE receipt.tenant_id = request.tenant_id
                    AND receipt.source_app_id = request.source_app_id
                    AND receipt.request_id = request.id
                    AND (receipt.output_artifact_refs != '{}'::jsonb OR EXISTS (
                        SELECT 1 FROM file_parse_artifact diagnostic
                        WHERE diagnostic.tenant_id=request.tenant_id AND diagnostic.source_app_id=request.source_app_id
                            AND diagnostic.request_id=request.id AND diagnostic.artifact_role='EVIDENCE'
                            AND diagnostic.safe_summary->>'schema'='layout-diagnostics-v2' ))
              )
            ORDER BY request.id
            FOR UPDATE OF request
            </script>
            """)
    List<Long> lockArtifactRetentionRequests(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("cutoff") Instant cutoff,
            @Param("requestIds") List<Long> requestIds
    );

    @Update("""
            <script>
            UPDATE file_parse_stage_receipt receipt
            SET output_artifact_refs = '{}'::jsonb
            WHERE receipt.tenant_id = #{tenantId}
              AND receipt.source_app_id = #{sourceAppId}
              AND receipt.output_artifact_refs != '{}'::jsonb
              AND receipt.request_id IN
              <foreach collection="requestIds" item="requestId" open="(" separator="," close=")">
                  #{requestId}
              </foreach>
              AND EXISTS (
                  SELECT 1
                  FROM file_parse_request request
                  WHERE request.tenant_id = receipt.tenant_id
                    AND request.source_app_id = receipt.source_app_id
                    AND request.id = receipt.request_id
                    AND request.terminal_at IS NOT NULL
                    """ + FileParseRetentionSql.ARTIFACT_ELIGIBLE + """
              )
            </script>
            """)
    int clearOutputArtifactRefs(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("cutoff") Instant cutoff,
            @Param("requestIds") List<Long> requestIds
    );
    @org.apache.ibatis.annotations.Delete("""
            <script>
            DELETE FROM file_parse_failed_diagnostic_evidence
            WHERE tenant_id=#{tenantId} AND source_app_id=#{sourceAppId} AND request_id IN
            <foreach collection="requestIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int clearFailedDiagnosticRefs(@Param("tenantId") Long tenantId, @Param("sourceAppId") Long sourceAppId,
            @Param("requestIds") List<Long> requestIds);

    @org.apache.ibatis.annotations.Delete("""
            <script>
            DELETE FROM file_parse_artifact_relation relation WHERE relation.tenant_id=#{tenantId} AND relation.source_app_id=#{sourceAppId}
                AND relation.request_id IN <foreach collection="requestIds" item="id" open="(" separator="," close=")">#{id}</foreach>
                AND EXISTS (SELECT 1 FROM file_parse_artifact artifact WHERE artifact.tenant_id=relation.tenant_id
                    AND artifact.source_app_id=relation.source_app_id AND artifact.request_id=relation.request_id
                    AND artifact.artifact_role='EVIDENCE' AND artifact.safe_summary->>'schema'='layout-diagnostics-v2'
                    AND (artifact.artifact_id=relation.child_artifact_id OR artifact.artifact_id=relation.parent_artifact_id))
            </script>
            """)
    int clearDiagnosticRelations(@Param("tenantId") Long tenantId,@Param("sourceAppId") Long sourceAppId,@Param("requestIds") List<Long> requestIds);
    @org.apache.ibatis.annotations.Delete("""
            <script>
            DELETE FROM file_parse_artifact WHERE tenant_id=#{tenantId} AND source_app_id=#{sourceAppId}
                AND request_id IN <foreach collection="requestIds" item="id" open="(" separator="," close=")">#{id}</foreach>
                AND artifact_role='EVIDENCE' AND safe_summary->>'schema'='layout-diagnostics-v2'
            </script>
            """)
    int clearDiagnosticArtifacts(@Param("tenantId") Long tenantId,@Param("sourceAppId") Long sourceAppId,@Param("requestIds") List<Long> requestIds);

    /** Must be called in a fresh statement after the original request row lock is acquired. */
    @Select("""
            select count(*) from file_parse_debug_source_pin
            where tenant_id=#{tenantId} and source_app_id=#{sourceAppId}
                and source_request_id=#{requestId} and unbound_at is null
            """)
    int countActiveDebugPins(@Param("tenantId") Long tenantId, @Param("sourceAppId") Long sourceAppId,
            @Param("requestId") Long requestId);

    String FLOW_RECEIPT_FENCE = """
            where r.tenant_id=#{f.receipt.tenantId} and r.source_app_id=#{f.receipt.sourceAppId} and r.id=#{f.receipt.receiptId}
                and r.request_id=#{f.receipt.requestId} and r.async_job_id=#{f.receipt.asyncJobId} and r.request_generation=#{f.receipt.requestGeneration}
                and r.stage_code=#{f.receipt.stageCode} and r.processor_code=#{f.receipt.processorCode} and r.processor_version=#{f.receipt.processorVersion}
                and r.version_no=#{f.receipt.versionNo} and r.execution_target='IN_PROCESS' and r.status in ('PREPARED','WAITING_NODES')
                and exists(select 1 from file_parse_request p join async_job j on j.job_id=p.async_job_id and j.tenant_id=p.tenant_id and j.source_app_id=p.source_app_id
                    where p.tenant_id=r.tenant_id and p.source_app_id=r.source_app_id and p.id=r.request_id and p.version_no=r.request_generation
                        and p.current_stage_code=r.stage_code and p.status='PROCESSING' and j.job_id=r.async_job_id and j.status='RUNNING'
                        and j.attempts=#{f.coordinatingJobAttempt} and j.cancellation_requested_at is null and j.timeout_at&gt;#{now})
            """;

    @Select("""
            select r.* from file_parse_stage_receipt r
            join file_parse_request p on p.tenant_id=r.tenant_id and p.source_app_id=r.source_app_id and p.id=r.request_id
            where r.tenant_id=#{tenant} and r.source_app_id=#{app} and r.request_id=#{request} and r.async_job_id=#{job}
                and r.stage_code=#{stage} and r.execution_target='IN_PROCESS' and r.status in ('PREPARED','WAITING_NODES')
                and p.status='PROCESSING' and p.current_stage_code=r.stage_code and p.version_no=r.request_generation and p.async_job_id=r.async_job_id
                and (r.pending_flow_nodes or exists(select 1 from file_parse_flow_run f where f.tenant_id=r.tenant_id and f.source_app_id=r.source_app_id
                    and f.production_request_id=r.request_id and f.active_receipt_id=r.id and f.owner_generation=r.request_generation and f.parent_job_id=r.async_job_id))
            order by r.stage_attempt desc,r.id desc limit 1
            """)
    FileParseStageReceiptEntity findOpenFlow(@Param("tenant") Long tenant,@Param("app") Long app,@Param("request") Long request,@Param("job") Long job,@Param("stage") String stage);

    @Select("""
            select id from file_parse_flow_run where tenant_id=#{tenant} and source_app_id=#{app} and production_request_id=#{request}
                and active_receipt_id=#{receipt} and parent_job_id=#{job} and owner_generation=#{generation} order by id
            """)
    List<Long> flowRunIds(@Param("tenant") Long tenant,@Param("app") Long app,@Param("request") Long request,@Param("receipt") Long receipt,@Param("job") Long job,@Param("generation") long generation);

    @Update("<script>update file_parse_stage_receipt r set status='WAITING_NODES',pending_flow_nodes=true,flow_run_id=#{representative},safe_metrics=#{metrics}::jsonb,error_code='FLOW_WAITING_NODES',retryable=false,completed_at=null,version_no=version_no+1 "
            + FLOW_RECEIPT_FENCE + " and (select count(*) from file_parse_flow_run g where g.tenant_id=r.tenant_id and g.source_app_id=r.source_app_id and g.production_request_id=r.request_id and g.active_receipt_id=r.id and g.parent_job_id=r.async_job_id and g.owner_generation=r.request_generation and g.owning_stage_code=r.stage_code and g.deadline&gt;#{now} and g.id in "
            + "<foreach collection='flowIds' item='flowId' open='(' separator=',' close=')'>#{flowId}</foreach>)=#{flowCount}</script>")
    int deferFlowNodes(@Param("f") io.saasforge.fileparsing.port.FileParseFlowReceiptFence fence,@Param("flowIds") List<Long> flowIds,@Param("flowCount") int flowCount,
            @Param("representative") Long representative,@Param("metrics") String metrics,@Param("now") Instant now);

    @Update("<script>update file_parse_stage_receipt r set status=#{nextStatus},pending_flow_nodes=false,output_digest=#{digest},output_artifact_refs=#{refs}::jsonb,safe_metrics=#{metrics}::jsonb,error_code=#{error},retryable=#{retryable},completed_at=#{now},version_no=version_no+1 "
            + FLOW_RECEIPT_FENCE + " and exists(select 1 from file_parse_flow_run g where g.tenant_id=r.tenant_id and g.source_app_id=r.source_app_id and g.production_request_id=r.request_id and g.active_receipt_id=r.id and g.owner_generation=r.request_generation and g.parent_job_id=r.async_job_id)</script>")
    int completeFlowNodes(@Param("f") io.saasforge.fileparsing.port.FileParseFlowReceiptFence fence,@Param("nextStatus") String nextStatus,@Param("digest") String digest,@Param("refs") String refs,
            @Param("metrics") String metrics,@Param("error") String error,@Param("retryable") boolean retryable,@Param("now") Instant now);

    @Update("<script>update file_parse_stage_receipt r set output_payload=#{output.payload}::jsonb,output_payload_digest=#{output.payloadDigest},output_schema_version=#{output.schemaVersion},output_safe_context=#{safe}::jsonb "
            + FLOW_RECEIPT_FENCE + " and r.output_payload is null and r.stage_attempt=#{output.stageAttempt} and r.request_generation=#{output.requestGeneration} and exists(select 1 from file_parse_flow_run g where g.tenant_id=r.tenant_id and g.source_app_id=r.source_app_id and g.production_request_id=r.request_id and g.active_receipt_id=r.id and g.owner_generation=r.request_generation and g.parent_job_id=r.async_job_id)</script>")
    int saveFlowStageOutput(@Param("f") io.saasforge.fileparsing.port.FileParseFlowReceiptFence fence,@Param("output") io.saasforge.fileparsing.port.FileParseStageOutput output,@Param("safe") String safe,@Param("now") Instant now);

}

package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import java.time.Instant;

@Mapper
public interface FileParseExecutionUnitMapper extends BaseMapper<FileParseExecutionUnitEntity> {
    String FLOW_SUPERVISION_SELECT = """
                case when f.generation=1 then (f.plan_snapshot->'initialSupervision'->>'generation')::bigint
                    else (select (d.evidence->'supervision'->>'generation')::bigint from file_parse_flow_decision d
                        where d.tenant_id=f.tenant_id and d.source_app_id=f.source_app_id and d.flow_run_id=f.id
                            and d.flow_generation=f.generation and d.decision_type='EXECUTION_WINDOW' limit 1) end as supervision_generation,
                case when f.generation=1 then (f.plan_snapshot->'initialSupervision'->>'attempt')::integer
                    else (select (d.evidence->'supervision'->>'attempt')::integer from file_parse_flow_decision d
                        where d.tenant_id=f.tenant_id and d.source_app_id=f.source_app_id and d.flow_run_id=f.id
                            and d.flow_generation=f.generation and d.decision_type='EXECUTION_WINDOW' limit 1) end as supervision_attempt,
            """;
    record FlowWindow(Long flowRunId, long ownerGeneration, long flowGeneration, Long parentJobId,
            int executionWindowNo, Instant deadline, String inputDigest, String planDigest,
            long supervisionGeneration, int supervisionAttempt, String state) { }

    @org.apache.ibatis.annotations.Options(flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            select f.id as flow_run_id,f.owner_generation,f.generation as flow_generation,f.parent_job_id,
                f.execution_window_no,f.deadline,f.input_digest,f.plan_digest,
            """ + FLOW_SUPERVISION_SELECT + """
                f.state from file_parse_flow_run f where f.tenant_id=#{scope.tenantId} and f.source_app_id=#{scope.sourceAppId}
                and f.production_request_id=#{scope.requestId} and f.unit_id=#{unit} and f.owner_kind='PRODUCTION_UNIT' and f.id=#{flow}
            """)
    FlowWindow flowSnapshot(@Param("scope") FileParseExecutionScope scope,@Param("unit") Long unit,@Param("flow") Long flow);

    @Select("""
            select id from file_parse_flow_run where tenant_id=#{scope.tenantId} and source_app_id=#{scope.sourceAppId}
                and production_request_id=#{scope.requestId} and unit_id=#{unit} and owner_kind='PRODUCTION_UNIT'
                and owner_generation=#{generation} order by id limit 2
            """)
    java.util.List<Long> ownedFlows(@Param("scope") FileParseExecutionScope scope,@Param("unit") Long unit,@Param("generation") long generation);

    @org.apache.ibatis.annotations.Options(flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            select f.id as flow_run_id,f.owner_generation,f.generation as flow_generation,f.parent_job_id,
                f.execution_window_no,f.deadline,f.input_digest,f.plan_digest,
            """ + FLOW_SUPERVISION_SELECT + """
                f.state
            from file_parse_flow_run f
            join file_parse_execution_unit u on u.tenant_id=f.tenant_id and u.source_app_id=f.source_app_id and u.id=f.unit_id and u.request_id=f.production_request_id
            join file_parse_request r on r.tenant_id=u.tenant_id and r.source_app_id=u.source_app_id and r.id=u.request_id
            join file_parse_stage_receipt s on s.tenant_id=r.tenant_id and s.source_app_id=r.source_app_id and s.request_id=r.id and s.id=f.active_receipt_id
            join async_job j on j.tenant_id=r.tenant_id and j.source_app_id=r.source_app_id and j.job_id=r.async_job_id
            where f.tenant_id=#{scope.tenantId} and f.source_app_id=#{scope.sourceAppId} and f.production_request_id=#{scope.requestId}
                and f.id=#{flow} and f.unit_id=#{unit} and f.owner_kind='PRODUCTION_UNIT'
                and f.owner_generation=r.version_no and u.generation=r.version_no and f.parent_job_id=r.async_job_id
                and r.status='PROCESSING' and r.current_stage_code=f.owning_stage_code
                and f.tool_stage_code='EXTRACT' and s.stage_code=f.owning_stage_code and s.request_generation=r.version_no
                and s.async_job_id=f.parent_job_id and s.execution_target='IN_PROCESS' and s.status in ('PREPARED','WAITING_NODES')
                and ((u.attempt_kind='ROOT' and f.purpose='INITIAL_EXTRACT' and f.original_root_unit_id=u.id and f.profile_version_id=u.profile_version_id)
                    or (u.attempt_kind='REPAIR' and f.purpose='REPAIR' and f.repair_source_digest is not null))
                and j.execution_scope='APP' and j.status in ('RUNNING','PENDING','WAITING_RETRY') and j.cancellation_requested_at is null
                and j.timeout_at=f.deadline and f.deadline>#{now}
            for update of f
            """)
    FlowWindow flowWindow(@Param("scope") FileParseExecutionScope scope,@Param("unit") Long unit,
            @Param("flow") Long flow,@Param("now") Instant now);

    @Select("""
            select exists(select 1 from async_job where tenant_id=#{scope.tenantId} and source_app_id=#{scope.sourceAppId}
                and job_id=#{job} and execution_scope='APP' and status='RUNNING' and attempts=#{attempt}
                and cancellation_requested_at is null and timeout_at=#{deadline} and timeout_at>#{now})
            """)
    boolean flowCoordinatorCurrent(@Param("scope") FileParseExecutionScope scope,@Param("job") Long job,
            @Param("attempt") int attempt,@Param("deadline") Instant deadline,@Param("now") Instant now);

    @Update("""
            update file_parse_execution_unit set state='WAITING_NODES',lease_until=null,next_run_at=#{next},
                flow_run_id=#{flow.flowRunId},flow_supervision_generation=#{flow.supervisionGeneration},
                flow_supervision_attempt=#{flow.supervisionAttempt},flow_execution_window_no=#{flow.executionWindowNo},
                flow_deadline=#{flow.deadline},error_code=null,retryable=false,updated_at=#{now}
            where tenant_id=#{scope.tenantId} and source_app_id=#{scope.sourceAppId} and request_id=#{scope.requestId}
                and id=#{unit} and generation=#{generation} and attempt=#{attempt} and state='RUNNING' and lease_until>#{now}
            """)
    int suspendForFlow(@Param("scope") FileParseExecutionScope scope,@Param("unit") Long unit,
            @Param("generation") long generation,@Param("attempt") int attempt,@Param("flow") FlowWindow flow,
            @Param("next") Instant next,@Param("now") Instant now);

    @Update("""
            update file_parse_execution_unit set state='RUNNING',lease_until=#{until},next_run_at=null,updated_at=#{now}
            where tenant_id=#{scope.tenantId} and source_app_id=#{scope.sourceAppId} and request_id=#{scope.requestId}
                and id=#{unit} and generation=#{generation} and attempt=#{attempt} and state='WAITING_NODES'
                and flow_run_id=#{flow.flowRunId} and flow_supervision_generation=#{flow.supervisionGeneration}
                and flow_supervision_attempt=#{flow.supervisionAttempt} and flow_execution_window_no=#{flow.executionWindowNo}
                and flow_deadline=#{flow.deadline}
            """)
    int resumeFlow(@Param("scope") FileParseExecutionScope scope,@Param("unit") Long unit,
            @Param("generation") long generation,@Param("attempt") int attempt,@Param("flow") FlowWindow flow,
            @Param("until") Instant until,@Param("now") Instant now);
    @Select("""
            select artifact_id,stage_receipt_id,artifact_role,checksum_sha256,restricted,safe_summary::text as safe_summary,
                   produced_by_type,produced_by_id from file_parse_artifact
            where tenant_id=#{scope.tenantId} and source_app_id=#{scope.sourceAppId} and request_id=#{scope.requestId} and artifact_id=#{id}
            """)
    FileParseArtifactEntity diagnosticArtifact(@Param("scope") FileParseExecutionScope scope,@Param("id") Long id);
    @Select("""
            select exists(select 1 from file_parse_stage_receipt receipt
                join file_parse_request request on request.tenant_id=receipt.tenant_id and request.source_app_id=receipt.source_app_id and request.id=receipt.request_id
                where receipt.tenant_id=#{scope.tenantId} and receipt.source_app_id=#{scope.sourceAppId} and receipt.request_id=#{scope.requestId}
                    and receipt.id=#{id} and receipt.stage_code='EXTRACT' and receipt.status in ('PREPARED','DEFERRED')
                    and receipt.request_generation=#{generation} and request.version_no=#{generation} and request.status='PROCESSING'
                    and receipt.async_job_id=request.async_job_id)
            """)
    boolean diagnosticReceipt(@Param("scope") FileParseExecutionScope scope,@Param("id") Long id,@Param("generation") long generation);
    @Select("""
            select exists(select 1 from file_parse_stage_receipt where tenant_id=#{scope.tenantId} and source_app_id=#{scope.sourceAppId}
                and request_id=#{scope.requestId} and id=#{id} and stage_code='EXTRACT' and async_job_id is not null
                and request_generation<=#{generation})
            """)
    boolean diagnosticRawReceipt(@Param("scope") FileParseExecutionScope scope,@Param("id") Long id,@Param("generation") long generation);
    @Select("""
            select exists(select 1 from file_parse_artifact_relation where tenant_id=#{scope.tenantId} and source_app_id=#{scope.sourceAppId}
                and request_id=#{scope.requestId} and parent_artifact_id=#{parent} and child_artifact_id=#{child} and relation_type='OCR_EXTRACTED_TO')
            """)
    boolean diagnosticRelation(@Param("scope") FileParseExecutionScope scope,@Param("parent") Long parent,@Param("child") Long child);
    @org.apache.ibatis.annotations.Insert("""
            insert into file_parse_failed_diagnostic_evidence(id,tenant_id,source_app_id,request_id,unit_id,root_unit_code,generation,attempt,
                plan_digest,stage_receipt_id,raw_stage_receipt_id,source_artifact_id,raw_artifact_id,evidence_artifact_id,source_digest,raw_digest,evidence_digest,
                failed_at,error_code,retryable,failure_kind,execution_reference)
            values(#{value.id},#{value.tenantId},#{value.sourceAppId},#{value.requestId},#{value.unitId},#{value.rootUnitCode},#{value.generation},#{value.attempt},
                #{value.planDigest},#{value.stageReceiptId},#{value.rawStageReceiptId},#{value.sourceArtifactId},#{value.rawArtifactId},#{value.evidenceArtifactId},
                #{value.sourceDigest},#{value.rawDigest},#{value.evidenceDigest},#{value.failedAt},#{value.errorCode},#{value.retryable},#{value.failureKind},#{value.executionReference})
            """)
    int insertDiagnostic(@Param("value") io.saasforge.fileparsing.core.flow.FileParseFailedDiagnosticEvidence value);
    @Select("""
            select * from file_parse_failed_diagnostic_evidence where tenant_id=#{scope.tenantId} and source_app_id=#{scope.sourceAppId}
                and request_id=#{scope.requestId} and evidence_artifact_id=#{id}
            """)
    io.saasforge.fileparsing.core.flow.FileParseFailedDiagnosticEvidence diagnostic(@Param("scope") FileParseExecutionScope scope,@Param("id") Long id);
    @Select("""
            select * from file_parse_failed_diagnostic_evidence where tenant_id=#{scope.tenantId} and source_app_id=#{scope.sourceAppId}
                and request_id=#{scope.requestId} and root_unit_code=#{root} and id>#{after} order by id limit #{limit}
            """)
    java.util.List<io.saasforge.fileparsing.core.flow.FileParseFailedDiagnosticEvidence> diagnosticHistory(@Param("scope") FileParseExecutionScope scope,
            @Param("root") String root,@Param("after") long after,@Param("limit") int limit);

    @Select("""
            select id, status, version_no, requested_by_type, requested_by_id, async_job_id
            from file_parse_request
            where tenant_id = #{scope.tenantId} and source_app_id = #{scope.sourceAppId} and id = #{scope.requestId}
            for update
            """)
    FileParseRequestEntity lockRequest(@Param("scope") FileParseExecutionScope scope);

    @Select("""
            select exists (select 1 from file_parse_group
                where tenant_id = #{scope.tenantId} and source_app_id = #{scope.sourceAppId}
                  and request_id = #{scope.requestId} and group_id = #{groupId})
            """)
    boolean groupExists(@Param("scope") FileParseExecutionScope scope, @Param("groupId") Long groupId);

    @Select("""
            select exists (select 1 from file_parse_artifact a
                join file_parse_group_item i on i.tenant_id = a.tenant_id and i.source_app_id = a.source_app_id
                    and i.request_id = a.request_id and i.artifact_id = a.artifact_id
                where a.tenant_id = #{scope.tenantId} and a.source_app_id = #{scope.sourceAppId}
                  and a.request_id = #{scope.requestId} and a.artifact_id = #{artifactId} and i.group_id = #{groupId})
            """)
    boolean sourceInGroup(@Param("scope") FileParseExecutionScope scope, @Param("groupId") Long groupId,
            @Param("artifactId") Long artifactId);

    @Select("""
            select exists (select 1 from file_parse_artifact
                where tenant_id = #{scope.tenantId} and source_app_id = #{scope.sourceAppId}
                  and request_id = #{scope.requestId} and artifact_id = #{artifactId})
            """)
    boolean artifactExists(@Param("scope") FileParseExecutionScope scope, @Param("artifactId") Long artifactId);

    @Select("""
            select exists (select 1 from file_parse_profile_version
                where app_id = #{scope.sourceAppId} and id = #{profileVersionId}
                  and status = 'PUBLISHED' and business_handler_code = #{handlerCode})
            """)
    boolean publishedProfileExists(@Param("scope") FileParseExecutionScope scope,
            @Param("profileVersionId") Long profileVersionId, @Param("handlerCode") String handlerCode);

    @Update("""
            update file_parse_execution_unit
            set state = 'RUNNING', generation = #{generation}, attempt = attempt + 1,
                lease_until = #{leaseUntil}, next_run_at = null, parent_attempt = #{parentAttempt}, result_payload = null, result_digest = null,
                created_artifact_ids = '[]'::jsonb, error_code = null, retryable = false, updated_at = #{now}
                , failure_kind = null, failure_evidence = null, failure_digest = null
                , flow_run_id=null,flow_supervision_generation=null,flow_supervision_attempt=null,flow_execution_window_no=null,flow_deadline=null
            where tenant_id = #{scope.tenantId} and source_app_id = #{scope.sourceAppId}
              and request_id = #{scope.requestId} and unit_code = #{unitCode}
              and (state = 'PENDING' or (state = 'WAITING_RESOURCE' and next_run_at <= #{now}) or (state = 'FAILED' and retryable)
                or (state = 'RUNNING' and (generation <> #{generation} or lease_until <= #{now}
                    or parent_attempt is distinct from #{parentAttempt})))
            """)
    int claim(@Param("scope") FileParseExecutionScope scope, @Param("unitCode") String unitCode,
            @Param("generation") long generation, @Param("now") Instant now, @Param("leaseUntil") Instant leaseUntil,
            @Param("parentAttempt") Integer parentAttempt);

    @Update("""
            update file_parse_execution_unit
            set state = 'SUCCEEDED', result_payload = cast(#{result} as jsonb), result_digest = #{digest},
                created_artifact_ids = cast(#{artifactIds} as jsonb), lease_until = null,
                error_code = null, retryable = false, updated_at = #{now}
                , flow_run_id=null,flow_supervision_generation=null,flow_supervision_attempt=null,flow_execution_window_no=null,flow_deadline=null
            where tenant_id = #{scope.tenantId} and source_app_id = #{scope.sourceAppId}
              and request_id = #{scope.requestId} and id = #{id} and unit_code = #{unitCode}
              and generation = #{generation} and attempt = #{attempt} and state = 'RUNNING'
              and lease_until > #{now}
            """)
    int complete(@Param("scope") FileParseExecutionScope scope, @Param("id") Long id,
            @Param("unitCode") String unitCode, @Param("generation") long generation, @Param("attempt") int attempt,
            @Param("result") String result, @Param("digest") String digest, @Param("artifactIds") String artifactIds,
            @Param("now") Instant now);

    @Update("""
            update file_parse_execution_unit
            set state = 'FAILED', lease_until = null, error_code = #{errorCode}, retryable = #{retryable}, updated_at = #{now},
                failure_kind = #{failureKind}, failure_evidence = cast(#{failureEvidence} as jsonb), failure_digest = #{failureDigest}
                , flow_run_id=null,flow_supervision_generation=null,flow_supervision_attempt=null,flow_execution_window_no=null,flow_deadline=null
            where tenant_id = #{scope.tenantId} and source_app_id = #{scope.sourceAppId}
              and request_id = #{scope.requestId} and id = #{id} and unit_code = #{unitCode}
              and generation = #{generation} and attempt = #{attempt} and state = 'RUNNING'
              and lease_until > #{now}
            """)
    int fail(@Param("scope") FileParseExecutionScope scope, @Param("id") Long id,
            @Param("unitCode") String unitCode, @Param("generation") long generation, @Param("attempt") int attempt,
            @Param("errorCode") String errorCode, @Param("retryable") boolean retryable, @Param("failureKind") String failureKind,
            @Param("failureEvidence") String failureEvidence, @Param("failureDigest") String failureDigest, @Param("now") Instant now);
    @Update("""
            update file_parse_execution_unit set state='WAITING_RESOURCE', lease_until=null, next_run_at=#{nextRunAt},
                error_code='FILE_PARSE_RESOURCE_WAIT', retryable=false, updated_at=#{now}
            where tenant_id=#{scope.tenantId} and source_app_id=#{scope.sourceAppId} and request_id=#{scope.requestId}
                and id=#{id} and generation=#{generation} and attempt=#{attempt} and state='RUNNING' and lease_until>#{now}
            """)
    int defer(@Param("scope") FileParseExecutionScope scope, @Param("id") Long id,
            @Param("generation") long generation, @Param("attempt") int attempt,
            @Param("nextRunAt") Instant nextRunAt, @Param("now") Instant now);
}

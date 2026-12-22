package io.saasforge.reporting.adapter.persistence.mybatis.mapper;

import io.saasforge.reporting.adapter.persistence.mybatis.entity.ReportExecutionEntity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

@Mapper
public interface ReportExecutionMapper {

    @Insert("""
            insert into report_execution (id, source_app_id, tenant_id, report_definition_id, report_version_id, requested_by,
                execution_principal_id, async_job_id, idempotency_key, trigger_type, parameter_json, parameter_digest,
                data_scope_digest, security_context_digest, compiled_plan_digest, status, started_at, finished_at, error_code,
                error_message, created_at, updated_at, version_no, route_binding_id)
            values (#{id}, #{sourceAppId}, #{tenantId}, #{reportDefinitionId}, #{reportVersionId}, #{requestedBy},
                #{executionPrincipalId}, #{asyncJobId}, #{idempotencyKey}, #{triggerType}, cast(#{parameterJson} as jsonb),
                #{parameterDigest}, #{dataScopeDigest}, #{securityContextDigest}, #{compiledPlanDigest}, #{status}, #{startedAt},
                #{finishedAt}, #{errorCode}, #{errorMessage}, #{createdAt}, #{updatedAt}, #{versionNo}, #{routeBindingId})
            """)
    int insert(ReportExecutionEntity entity);

    @Select("""
            select e.id, e.source_app_id as sourceAppId, e.tenant_id as tenantId,
                e.report_definition_id as reportDefinitionId, e.report_version_id as reportVersionId, e.requested_by as requestedBy,
                e.execution_principal_id as executionPrincipalId, e.async_job_id as asyncJobId, e.idempotency_key as idempotencyKey,
                e.trigger_type as triggerType, e.parameter_json::text as parameterJson, e.parameter_digest as parameterDigest,
                e.data_scope_digest as dataScopeDigest, e.security_context_digest as securityContextDigest,
                e.compiled_plan_digest as compiledPlanDigest, e.status, e.started_at as startedAt, e.finished_at as finishedAt,
                e.error_code as errorCode, e.error_message as errorMessage, e.created_at as createdAt, e.updated_at as updatedAt,
                e.version_no as versionNo, e.route_binding_id as routeBindingId, s.id as snapshotId
            from report_execution e
            left join report_result_snapshot s on s.source_app_id = e.source_app_id and s.tenant_id = e.tenant_id
                and s.execution_id = e.id
            where e.source_app_id = #{sourceAppId} and e.tenant_id = #{tenantId} and e.id = #{id}
            """)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    ReportExecutionEntity findById(@Param("sourceAppId") Long sourceAppId, @Param("tenantId") Long tenantId,
                                   @Param("id") Long id);

    @Select("""
            select e.id, e.source_app_id as sourceAppId, e.tenant_id as tenantId,
                e.report_definition_id as reportDefinitionId, e.report_version_id as reportVersionId, e.requested_by as requestedBy,
                e.execution_principal_id as executionPrincipalId, e.async_job_id as asyncJobId, e.idempotency_key as idempotencyKey,
                e.trigger_type as triggerType, e.parameter_json::text as parameterJson, e.parameter_digest as parameterDigest,
                e.data_scope_digest as dataScopeDigest, e.security_context_digest as securityContextDigest,
                e.compiled_plan_digest as compiledPlanDigest, e.status, e.started_at as startedAt, e.finished_at as finishedAt,
                e.error_code as errorCode, e.error_message as errorMessage, e.created_at as createdAt, e.updated_at as updatedAt,
                e.version_no as versionNo, e.route_binding_id as routeBindingId, s.id as snapshotId
            from report_execution e
            left join report_result_snapshot s on s.source_app_id = e.source_app_id and s.tenant_id = e.tenant_id
                and s.execution_id = e.id
            where e.source_app_id = #{sourceAppId} and e.tenant_id = #{tenantId} and e.id = #{id}
            for update of e
            """)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    ReportExecutionEntity findByIdForUpdate(@Param("sourceAppId") Long sourceAppId, @Param("tenantId") Long tenantId,
                                            @Param("id") Long id);

    @Select("""
            select e.id, e.source_app_id as sourceAppId, e.tenant_id as tenantId,
                e.report_definition_id as reportDefinitionId, e.report_version_id as reportVersionId, e.requested_by as requestedBy,
                e.execution_principal_id as executionPrincipalId, e.async_job_id as asyncJobId, e.idempotency_key as idempotencyKey,
                e.trigger_type as triggerType, e.parameter_json::text as parameterJson, e.parameter_digest as parameterDigest,
                e.data_scope_digest as dataScopeDigest, e.security_context_digest as securityContextDigest,
                e.compiled_plan_digest as compiledPlanDigest, e.status, e.started_at as startedAt, e.finished_at as finishedAt,
                e.error_code as errorCode, e.error_message as errorMessage, e.created_at as createdAt, e.updated_at as updatedAt,
                e.version_no as versionNo, e.route_binding_id as routeBindingId, s.id as snapshotId
            from report_execution e
            left join report_result_snapshot s on s.source_app_id = e.source_app_id and s.tenant_id = e.tenant_id
                and s.execution_id = e.id
            where e.source_app_id = #{sourceAppId} and e.tenant_id = #{tenantId} and e.id = #{id}
                and e.status in ('SUCCEEDED', 'FAILED', 'CANCELLED') and e.finished_at <= #{cutoff}
                and not exists (select 1 from report_runtime_reference r where r.source_app_id=e.source_app_id
                    and r.tenant_id=e.tenant_id and r.execution_id=e.id)
                and not exists (select 1 from report_result_snapshot rs join report_export x
                    on x.source_app_id=rs.source_app_id and x.tenant_id=rs.tenant_id and x.snapshot_id=rs.id
                    where rs.source_app_id=e.source_app_id and rs.tenant_id=e.tenant_id and rs.execution_id=e.id)
            for update of e
            """)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    ReportExecutionEntity findRetentionCandidateForUpdate(@Param("sourceAppId") Long sourceAppId, @Param("tenantId") Long tenantId,
                                            @Param("id") Long id, @Param("cutoff") Instant cutoff);

    @Select("""
            select e.id, e.source_app_id as sourceAppId, e.tenant_id as tenantId,
                e.report_definition_id as reportDefinitionId, e.report_version_id as reportVersionId, e.requested_by as requestedBy,
                e.execution_principal_id as executionPrincipalId, e.async_job_id as asyncJobId, e.idempotency_key as idempotencyKey,
                e.trigger_type as triggerType, e.parameter_json::text as parameterJson, e.parameter_digest as parameterDigest,
                e.data_scope_digest as dataScopeDigest, e.security_context_digest as securityContextDigest,
                e.compiled_plan_digest as compiledPlanDigest, e.status, e.started_at as startedAt, e.finished_at as finishedAt,
                e.error_code as errorCode, e.error_message as errorMessage, e.created_at as createdAt, e.updated_at as updatedAt,
                e.version_no as versionNo, e.route_binding_id as routeBindingId, s.id as snapshotId
            from report_execution e
            left join report_result_snapshot s on s.source_app_id = e.source_app_id and s.tenant_id = e.tenant_id
                and s.execution_id = e.id
            where e.source_app_id = #{sourceAppId} and e.tenant_id = #{tenantId}
                and e.report_version_id = #{reportVersionId} and e.idempotency_key = #{idempotencyKey}
            """)
    ReportExecutionEntity findByIdempotency(@Param("sourceAppId") Long sourceAppId, @Param("tenantId") Long tenantId,
                                            @Param("reportVersionId") Long reportVersionId,
                                            @Param("idempotencyKey") String idempotencyKey);

    @Select("select pg_advisory_xact_lock(#{lockKey})")
    String lockTenantSubmission(@Param("lockKey") long lockKey);

    @Select("""
            select count(*) from report_execution
            where source_app_id = #{sourceAppId} and tenant_id = #{tenantId} and status in ('QUEUED', 'RUNNING')
            """)
    long countActive(@Param("sourceAppId") Long sourceAppId, @Param("tenantId") Long tenantId);

    @Select("""
            select count(*) from report_execution
            where source_app_id = #{sourceAppId} and tenant_id = #{tenantId} and created_at >= #{since}
            """)
    long countSubmittedSince(@Param("sourceAppId") Long sourceAppId, @Param("tenantId") Long tenantId,
                             @Param("since") Instant since);

    @Update("""
            update report_execution set status = #{next.status}, started_at = #{next.startedAt}, finished_at = #{next.finishedAt},
                error_code = #{next.errorCode}, error_message = #{next.errorMessage}, updated_at = #{next.updatedAt},
                version_no = version_no + 1
            where source_app_id = #{next.sourceAppId} and tenant_id = #{next.tenantId} and id = #{next.id}
                and status = #{expectedStatus} and version_no = #{expectedVersionNo}
            """)
    int transition(@Param("next") ReportExecutionEntity next, @Param("expectedStatus") String expectedStatus,
                   @Param("expectedVersionNo") long expectedVersionNo);

    @Select("""
            <script>
            select e.id, e.source_app_id as sourceAppId, e.tenant_id as tenantId,
                e.report_definition_id as reportDefinitionId, e.report_version_id as reportVersionId, e.requested_by as requestedBy,
                e.execution_principal_id as executionPrincipalId, e.async_job_id as asyncJobId, e.idempotency_key as idempotencyKey,
                e.trigger_type as triggerType, e.parameter_json::text as parameterJson, e.parameter_digest as parameterDigest,
                e.data_scope_digest as dataScopeDigest, e.security_context_digest as securityContextDigest,
                e.compiled_plan_digest as compiledPlanDigest, e.status, e.started_at as startedAt, e.finished_at as finishedAt,
                e.error_code as errorCode, e.error_message as errorMessage, e.created_at as createdAt, e.updated_at as updatedAt,
                e.version_no as versionNo, e.route_binding_id as routeBindingId, s.id as snapshotId
            from report_execution e
            left join report_result_snapshot s on s.source_app_id = e.source_app_id and s.tenant_id = e.tenant_id
                and s.execution_id = e.id
            where e.source_app_id = #{sourceAppId} and e.tenant_id = #{tenantId}
                and e.status in ('SUCCEEDED', 'FAILED', 'CANCELLED')
                and not exists (select 1 from report_runtime_reference r where r.source_app_id=e.source_app_id and r.tenant_id=e.tenant_id and r.execution_id=e.id)
                and not exists (select 1 from report_result_snapshot rs join report_export x on x.source_app_id=rs.source_app_id and x.tenant_id=rs.tenant_id and x.snapshot_id=rs.id
                    where rs.source_app_id=e.source_app_id and rs.tenant_id=e.tenant_id and rs.execution_id=e.id) and e.finished_at &lt;= #{cutoff}
            <if test="cursorAt != null and cursorId != null">
                and (e.finished_at, e.id) &gt; (#{cursorAt}, #{cursorId})
            </if>
            order by e.finished_at, e.id limit #{limit}
            </script>
            """)
    List<ReportExecutionEntity> findRetentionCandidates(@Param("sourceAppId") Long sourceAppId, @Param("tenantId") Long tenantId,
                                                         @Param("cutoff") Instant cutoff, @Param("cursorAt") Instant cursorAt,
                                                         @Param("cursorId") Long cursorId, @Param("limit") int limit);

    @Update("""
            <script>
            delete from report_execution e
            where e.source_app_id = #{sourceAppId} and e.tenant_id = #{tenantId}
                and e.status in ('SUCCEEDED', 'FAILED', 'CANCELLED')
                and not exists (select 1 from report_runtime_reference r where r.source_app_id=e.source_app_id and r.tenant_id=e.tenant_id and r.execution_id=e.id)
                and not exists (select 1 from report_result_snapshot rs join report_export x on x.source_app_id=rs.source_app_id and x.tenant_id=rs.tenant_id and x.snapshot_id=rs.id
                    where rs.source_app_id=e.source_app_id and rs.tenant_id=e.tenant_id and rs.execution_id=e.id) and e.finished_at &lt;= #{cutoff}
                and not exists (select 1 from report_result_snapshot s
                    where s.source_app_id = e.source_app_id and s.tenant_id = e.tenant_id and s.execution_id = e.id)
                and e.id in
                <foreach collection="executionIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int deleteTerminalWithoutSnapshot(@Param("sourceAppId") Long sourceAppId, @Param("tenantId") Long tenantId,
                                      @Param("executionIds") List<Long> executionIds, @Param("cutoff") Instant cutoff);
}

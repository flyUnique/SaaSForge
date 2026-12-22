package io.saasforge.reporting.adapter.persistence.mybatis.mapper;

import io.saasforge.reporting.adapter.persistence.mybatis.entity.ReportResultSnapshotEntity;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;
import java.util.List;

@Mapper
public interface ReportResultSnapshotMapper {

    @Insert("""
            insert into report_result_snapshot (id, source_app_id, tenant_id, execution_id, report_definition_id, report_version_id,
                compiled_plan_digest, data_scope_digest, security_context_digest, manifest_json, result_payload_json, payload_digest,
                payload_storage_type, created_at)
            values (#{id}, #{sourceAppId}, #{tenantId}, #{executionId}, #{reportDefinitionId}, #{reportVersionId},
                #{compiledPlanDigest}, #{dataScopeDigest}, #{securityContextDigest}, cast(#{manifestJson} as jsonb),
                cast(#{resultPayloadJson} as jsonb), #{payloadDigest}, #{payloadStorageType}, #{createdAt})
            """)
    int insert(ReportResultSnapshotEntity entity);

    @Select("""
            select id, source_app_id as sourceAppId, tenant_id as tenantId, execution_id as executionId,
                report_definition_id as reportDefinitionId, report_version_id as reportVersionId,
                compiled_plan_digest as compiledPlanDigest, data_scope_digest as dataScopeDigest,
                security_context_digest as securityContextDigest, manifest_json::text as manifestJson,
                result_payload_json::text as resultPayloadJson, payload_digest as payloadDigest,
                payload_storage_type as payloadStorageType, created_at as createdAt
            from report_result_snapshot
            where source_app_id = #{sourceAppId} and tenant_id = #{tenantId} and id = #{id}
            """)
    ReportResultSnapshotEntity findById(@Param("sourceAppId") Long sourceAppId, @Param("tenantId") Long tenantId,
                                        @Param("id") Long id);

    @Select("""
            select id, source_app_id as sourceAppId, tenant_id as tenantId, execution_id as executionId,
                report_definition_id as reportDefinitionId, report_version_id as reportVersionId,
                compiled_plan_digest as compiledPlanDigest, data_scope_digest as dataScopeDigest,
                security_context_digest as securityContextDigest, manifest_json::text as manifestJson,
                result_payload_json::text as resultPayloadJson, payload_digest as payloadDigest,
                payload_storage_type as payloadStorageType, created_at as createdAt
            from report_result_snapshot
            where source_app_id = #{sourceAppId} and tenant_id = #{tenantId} and execution_id = #{executionId}
            """)
    ReportResultSnapshotEntity findByExecution(@Param("sourceAppId") Long sourceAppId, @Param("tenantId") Long tenantId,
                                               @Param("executionId") Long executionId);

    @Select("""
            select id, source_app_id as sourceAppId, tenant_id as tenantId, execution_id as executionId,
                report_definition_id as reportDefinitionId, report_version_id as reportVersionId,
                compiled_plan_digest as compiledPlanDigest, data_scope_digest as dataScopeDigest,
                security_context_digest as securityContextDigest, manifest_json::text as manifestJson,
                result_payload_json::text as resultPayloadJson, payload_digest as payloadDigest,
                payload_storage_type as payloadStorageType, created_at as createdAt
            from report_result_snapshot
            where source_app_id = #{sourceAppId} and tenant_id = #{tenantId} and execution_id = #{executionId} for update
            """)
    ReportResultSnapshotEntity findByExecutionForUpdate(@Param("sourceAppId") Long sourceAppId, @Param("tenantId") Long tenantId,
                                               @Param("executionId") Long executionId);

    @Select("""
            <script>
            select id, source_app_id as sourceAppId, tenant_id as tenantId, execution_id as executionId,
                report_definition_id as reportDefinitionId, report_version_id as reportVersionId,
                compiled_plan_digest as compiledPlanDigest, data_scope_digest as dataScopeDigest,
                security_context_digest as securityContextDigest, manifest_json::text as manifestJson,
                result_payload_json::text as resultPayloadJson, payload_digest as payloadDigest,
                payload_storage_type as payloadStorageType, created_at as createdAt
            from report_result_snapshot
            where source_app_id = #{sourceAppId} and tenant_id = #{tenantId} and created_at &lt;= #{cutoff}
            <if test="cursorAt != null and cursorId != null">
                and (created_at, id) &gt; (#{cursorAt}, #{cursorId})
            </if>
            order by created_at, id limit #{limit}
            </script>
            """)
    List<ReportResultSnapshotEntity> findRetentionCandidates(@Param("sourceAppId") Long sourceAppId,
                                                              @Param("tenantId") Long tenantId, @Param("cutoff") Instant cutoff,
                                                              @Param("cursorAt") Instant cursorAt, @Param("cursorId") Long cursorId,
                                                              @Param("limit") int limit);

    @Delete("""
            <script>
            delete from report_result_snapshot s using report_execution e
            where s.execution_id = e.id and s.source_app_id = e.source_app_id and s.tenant_id = e.tenant_id
                and s.source_app_id = #{sourceAppId} and s.tenant_id = #{tenantId}
                and e.status in ('SUCCEEDED', 'FAILED', 'CANCELLED')
                and not exists (select 1 from report_runtime_reference r where r.source_app_id=s.source_app_id and r.tenant_id=s.tenant_id and r.execution_id=s.execution_id)
                and not exists (select 1 from report_export x where x.source_app_id=s.source_app_id and x.tenant_id=s.tenant_id and x.snapshot_id=s.id)
                and e.finished_at &lt;= #{cutoff} and s.created_at &lt;= #{cutoff} and s.id in
                <foreach collection="snapshotIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int deleteByIds(@Param("sourceAppId") Long sourceAppId, @Param("tenantId") Long tenantId,
                    @Param("snapshotIds") List<Long> snapshotIds, @Param("cutoff") Instant cutoff);

    @Delete("""
            <script>
            delete from report_result_snapshot s using report_execution e
            where s.execution_id = e.id and s.source_app_id = e.source_app_id and s.tenant_id = e.tenant_id
                and s.source_app_id = #{sourceAppId} and s.tenant_id = #{tenantId}
                and s.payload_storage_type = 'INLINE' and e.status in ('SUCCEEDED', 'FAILED', 'CANCELLED')
                and not exists (select 1 from report_runtime_reference r where r.source_app_id=s.source_app_id and r.tenant_id=s.tenant_id and r.execution_id=s.execution_id)
                and not exists (select 1 from report_export x where x.source_app_id=s.source_app_id and x.tenant_id=s.tenant_id and x.snapshot_id=s.id)
                and e.finished_at &lt;= #{cutoff} and s.execution_id in
                <foreach collection="executionIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int deleteInlineByExecutionIds(@Param("sourceAppId") Long sourceAppId, @Param("tenantId") Long tenantId,
                                   @Param("executionIds") List<Long> executionIds, @Param("cutoff") Instant cutoff);
}

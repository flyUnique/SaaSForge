package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface SandboxOperationResultMapper {

    @Insert("""
            insert into sandbox_operation_result (
              id, tenant_id, source_app_id, sandbox_id, operation_id, process_id,
              operation_type, payload_kind, payload_digest, payload_json, created_at
            ) values (
              #{id}, #{tenantId}, #{sourceAppId}, #{sandboxId}, #{operationId}, #{processId},
              #{operationType}, #{payloadKind}, #{payloadDigest}, #{payloadJson}::jsonb, #{createdAt}
            )
            on conflict (tenant_id, source_app_id, operation_id) do nothing
            """)
    int insertIfAbsent(SandboxOperationResultEntity entity);

    @Select("""
            select
              id, tenant_id, source_app_id, sandbox_id, operation_id, process_id,
              operation_type, payload_kind, payload_digest, payload_json::text as payload_json, created_at
            from sandbox_operation_result
            where tenant_id = #{tenantId}
              and source_app_id = #{sourceAppId}
              and operation_id = #{operationId}
            """)
    SandboxOperationResultEntity findByOperationId(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("operationId") Long operationId
    );

    @Delete("""
            <script>
            delete from sandbox_operation_result
            where tenant_id = #{tenantId}
              and source_app_id = #{sourceAppId}
              and sandbox_id in
              <foreach collection="sandboxIds" item="sandboxId" open="(" separator="," close=")">
                #{sandboxId}
              </foreach>
            </script>
            """)
    int deleteBySandboxIds(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("sandboxIds") List<Long> sandboxIds
    );
}

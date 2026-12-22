package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Param;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxInstanceRepository.SandboxCreationIdentity;

@Mapper
public interface SandboxInstanceMapper extends BaseMapper<SandboxInstanceEntity> {

    record PlatformInstanceCount(io.saasforge.sandbox.core.runtime.SandboxInstanceStatus status, long instanceCount) {
    }

    @Select("select status, count(*) as instance_count from sandbox_instance where provider_code = #{providerCode} group by status")
    java.util.List<PlatformInstanceCount> countPlatformInstances(@Param("providerCode") String providerCode);

    @Insert("""
            insert into sandbox_creation_request (tenant_id, source_app_id, idempotency_key, request_digest,
                sandbox_id, requested_by_type, requested_by_id, execution_reference, requested_at)
            values (#{r.scope.tenantId}, #{r.scope.sourceAppId}, #{r.idempotencyKey}, #{r.requestDigest},
                #{r.sandboxId}, #{r.requestedByType}, #{r.requestedById}, #{r.executionReference}, #{r.requestedAt})
            on conflict (tenant_id, source_app_id, idempotency_key) do nothing
            """)
    int reserveCreation(@Param("r") SandboxCreationIdentity request);

    @Select("""
            select * from sandbox_creation_request
            where tenant_id = #{scope.tenantId} and source_app_id = #{scope.sourceAppId}
                and idempotency_key = #{key}
            """)
    SandboxCreationIdentityEntity findCreation(@Param("scope") SandboxRuntimeScope scope, @Param("key") String key);
}

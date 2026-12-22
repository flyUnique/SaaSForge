package io.saasforge.ai.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;

@Mapper
public interface AiInvocationAttemptMapper extends BaseMapper<AiInvocationAttemptEntity> {

    @Update("""
            UPDATE ai_invocation_attempt
            SET status = #{status},
                provider_request_id = #{providerRequestId},
                safe_error_code = #{safeErrorCode},
                summary_payload = CAST(#{summaryPayload} AS jsonb),
                finished_at = #{finishedAt},
                duration_millis = GREATEST(0, CAST(EXTRACT(EPOCH FROM (#{finishedAt} - started_at)) * 1000 AS bigint))
            WHERE source_app_id = #{sourceAppId}
              AND tenant_id = #{tenantId}
              AND invocation_id = #{invocationId}
              AND attempt_no = #{attemptNo}
              AND status = 'RUNNING'
            """)
    int finish(
            @Param("sourceAppId") Long sourceAppId,
            @Param("tenantId") Long tenantId,
            @Param("invocationId") Long invocationId,
            @Param("attemptNo") int attemptNo,
            @Param("status") String status,
            @Param("providerRequestId") String providerRequestId,
            @Param("safeErrorCode") String safeErrorCode,
            @Param("summaryPayload") String summaryPayload,
            @Param("finishedAt") Instant finishedAt
    );
}

package io.saasforge.verification.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;
import java.util.Set;

@Mapper
public interface VerificationChallengeMapper extends BaseMapper<VerificationChallengeEntity> {

    @Select("""
            select * from verification_challenge
            where tenant_id = #{tenantId}
              and id = #{challengeId}
            for update
            """)
    VerificationChallengeEntity selectByTenantAndIdForUpdate(
            @Param("tenantId") Long tenantId,
            @Param("challengeId") Long challengeId
    );

    @Select("""
            SELECT resource_id, tenant_id, source_app_id FROM (
                SELECT id AS resource_id, tenant_id, source_app_id,
                    COALESCE(used_at, revoked_at, expires_at, updated_at) AS eligible_at
                FROM verification_grant
                WHERE grant_code_hash IS NOT NULL
                    AND (status IN ('USED', 'EXPIRED', 'REVOKED') OR (status = 'ACTIVE' AND expires_at <= #{now}))
                UNION ALL
                SELECT id AS resource_id, tenant_id, source_app_id,
                    CASE WHEN status IN ('PENDING', 'VERIFIED') THEN expires_at
                        ELSE COALESCE(consumed_at, locked_at, updated_at, expires_at) END AS eligible_at
                FROM verification_challenge
                WHERE (code_hash IS NOT NULL OR recipient_address IS NOT NULL)
                    AND (status IN ('CONSUMED', 'EXPIRED', 'LOCKED', 'CANCELLED')
                        OR (status IN ('PENDING', 'VERIFIED') AND expires_at <= #{now}))
            ) candidates
            ORDER BY eligible_at, resource_id, tenant_id, source_app_id
            LIMIT #{limit}
            """)
    @ConstructorArgs({
            @Arg(column = "resource_id", javaType = Long.class, id = true),
            @Arg(column = "tenant_id", javaType = Long.class),
            @Arg(column = "source_app_id", javaType = Long.class)
    })
    List<VerificationSecretCandidateRow> findPlatformDueSecrets(@Param("now") Instant now, @Param("limit") int limit);

    @Update("""
            <script>
            UPDATE verification_challenge
            SET status = CASE WHEN status IN ('PENDING', 'VERIFIED') AND expires_at &lt;= #{now} THEN 'EXPIRED' ELSE status END,
                version_no = version_no + 1,
                code_hash = NULL,
                recipient_address = NULL,
                updated_at = #{now}
            WHERE tenant_id = #{tenantId}
                  AND source_app_id = #{sourceAppId}
              AND (status IN
              <foreach collection="statuses" item="status" open="(" separator="," close=")">
                  #{status}
              </foreach>
              OR (status IN ('PENDING', 'VERIFIED') AND expires_at &lt;= #{now}))
              AND (code_hash IS NOT NULL OR recipient_address IS NOT NULL)
              AND id IN
              <foreach collection="resourceIds" item="resourceId" open="(" separator="," close=")">
                  #{resourceId}
              </foreach>
            </script>
            """)
    int clearTerminalSecrets(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("statuses") Set<String> statuses,
            @Param("now") Instant now,
            @Param("resourceIds") List<Long> resourceIds
    );
}

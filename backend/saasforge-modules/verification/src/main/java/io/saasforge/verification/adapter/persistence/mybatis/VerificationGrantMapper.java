package io.saasforge.verification.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;
import java.util.Set;

@Mapper
public interface VerificationGrantMapper extends BaseMapper<VerificationGrantEntity> {

    @Select("SELECT count(*) FROM (SELECT pg_advisory_xact_lock(hashtext(#{lockKey}))) lock_result")
    int acquireSmsChallengeDecisionLock(@Param("lockKey") String lockKey);

    @Update("""
            <script>
            UPDATE verification_grant
            SET status = CASE WHEN status = 'ACTIVE' AND expires_at &lt;= #{now} THEN 'EXPIRED' ELSE status END,
                version_no = version_no + 1,
                grant_code_hash = NULL,
                updated_at = #{now}
            WHERE tenant_id = #{tenantId}
                  AND source_app_id = #{sourceAppId}
              AND (status IN
                  <foreach collection="statuses" item="status" open="(" separator="," close=")">
                      #{status}
                  </foreach>
                  OR (status = 'ACTIVE' AND expires_at &lt;= #{now}))
              AND grant_code_hash IS NOT NULL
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

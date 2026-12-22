package io.saasforge.externalautomation.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.externalautomation.adapter.retention.ExternalAuthChallengeRetentionRow;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;
import java.util.List;
import java.util.Set;

@Mapper
public interface ExternalAuthChallengeMapper extends BaseMapper<ExternalAuthChallengeEntity> {

    @Select("""
            UPDATE external_auth_challenge AS challenge
            SET status = 'EXPIRED',
                checkpoint_ciphertext = NULL,
                checkpoint_key_version = NULL,
                response_ciphertext = NULL,
                response_key_version = NULL,
                version_no = challenge.version_no + 1,
                updated_at = #{now}
            WHERE challenge.challenge_id IN (
                SELECT challenge_id FROM external_auth_challenge
                WHERE status IN ('PENDING', 'ANSWERED') AND expires_at <= #{now}
                ORDER BY expires_at ASC, challenge_id ASC
                LIMIT #{limit} FOR UPDATE SKIP LOCKED
            )
            RETURNING challenge.challenge_id,
                      challenge.tenant_id,
                      challenge.source_app_id,
                      challenge.owner_type,
                      challenge.owner_id,
                      challenge.external_site_account_id,
                      challenge.job_id,
                      challenge.biz_type,
                      challenge.biz_id,
                      challenge.challenge_type,
                      challenge.status,
                      challenge.expires_at,
                      challenge.checkpoint_ciphertext,
                      challenge.checkpoint_key_version,
                      challenge.response_ciphertext,
                      challenge.response_key_version,
                      challenge.attempt_count,
                      challenge.answered_by,
                      challenge.answered_by_type,
                      challenge.version_no,
                      challenge.created_at,
                      challenge.updated_at
            """)
    @Results(id = "externalAuthChallengeClaimMap", value = {
            @Result(column = "challenge_id", property = "challengeId"),
            @Result(column = "tenant_id", property = "tenantId"),
            @Result(column = "source_app_id", property = "sourceAppId"),
            @Result(column = "owner_type", property = "ownerType"),
            @Result(column = "owner_id", property = "ownerId"),
            @Result(column = "external_site_account_id", property = "externalSiteAccountId"),
            @Result(column = "job_id", property = "jobId"),
            @Result(column = "biz_type", property = "bizType"),
            @Result(column = "biz_id", property = "bizId"),
            @Result(column = "challenge_type", property = "challengeType"),
            @Result(column = "status", property = "status"),
            @Result(column = "expires_at", property = "expiresAt"),
            @Result(column = "checkpoint_ciphertext", property = "checkpointCiphertext"),
            @Result(column = "response_ciphertext", property = "responseCiphertext"),
            @Result(column = "checkpoint_key_version", property = "checkpointKeyVersion"),
            @Result(column = "response_key_version", property = "responseKeyVersion"),
            @Result(column = "attempt_count", property = "attemptCount"),
            @Result(column = "answered_by", property = "answeredBy"),
            @Result(column = "answered_by_type", property = "answeredByType"),
            @Result(column = "version_no", property = "versionNo"),
            @Result(column = "created_at", property = "createdAt"),
            @Result(column = "updated_at", property = "updatedAt")
    })
    List<ExternalAuthChallengeEntity> claimExpiredActive(@Param("now") Instant now, @Param("limit") int limit);

    @Select("""
            <script>
            SELECT challenge_id AS resource_id, source_app_id, updated_at AS eligible_at
            FROM external_auth_challenge
            WHERE tenant_id = #{tenantId}
              AND source_app_id = #{sourceAppId}
              AND status IN
              <foreach collection="statuses" item="status" open="(" separator="," close=")">
                  #{status}
              </foreach>
              AND updated_at &lt;= #{cutoff}
              <if test="cursorAt != null">
              AND (updated_at, challenge_id) &gt; (#{cursorAt}, #{cursorId})
              </if>
            ORDER BY updated_at ASC, challenge_id ASC
            LIMIT #{limit}
            </script>
            """)
    @ConstructorArgs({
            @Arg(column = "resource_id", javaType = Long.class, id = true),
            @Arg(column = "source_app_id", javaType = Long.class),
            @Arg(column = "eligible_at", javaType = Instant.class)
    })
    List<ExternalAuthChallengeRetentionRow> findRetentionCandidates(
            @Param("sourceAppId") Long sourceAppId,
            @Param("tenantId") Long tenantId,
            @Param("statuses") Set<String> statuses,
            @Param("cutoff") Instant cutoff,
            @Param("cursorAt") Instant cursorAt,
            @Param("cursorId") Long cursorId,
            @Param("limit") int limit
    );

    @Delete("""
            <script>
            DELETE FROM external_auth_challenge
            WHERE tenant_id = #{tenantId}
              AND source_app_id = #{sourceAppId}
              AND status IN
              <foreach collection="statuses" item="status" open="(" separator="," close=")">
                  #{status}
              </foreach>
              AND updated_at &lt;= #{cutoff}
              AND challenge_id IN
              <foreach collection="resourceIds" item="resourceId" open="(" separator="," close=")">
                  #{resourceId}
              </foreach>
            </script>
            """)
    int deleteTerminalBefore(
            @Param("sourceAppId") Long sourceAppId,
            @Param("tenantId") Long tenantId,
            @Param("statuses") Set<String> statuses,
            @Param("cutoff") Instant cutoff,
            @Param("resourceIds") List<Long> resourceIds
    );
}

package io.saasforge.authsession.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.authsession.adapter.retention.AuthRetentionCandidateRow;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;
import java.util.List;

@Mapper
public interface AuthRefreshSessionMapper extends BaseMapper<AuthRefreshSessionEntity> {

    @Select("""
            <script>
            SELECT session.id AS resource_id,
                   CASE WHEN session.status = 'ACTIVE'
                        THEN LEAST(session.absolute_expires_at, session.idle_expires_at)
                        ELSE COALESCE(session.revoked_at, session.updated_at,
                                      LEAST(session.absolute_expires_at, session.idle_expires_at)) END AS eligible_at
            FROM auth_refresh_session session
            WHERE session.tenant_id = #{tenantId}
              AND session.app_id = #{sourceAppId}
              AND ((session.status IN ('REVOKED', 'EXPIRED')
                    AND COALESCE(session.revoked_at, session.updated_at,
                                 LEAST(session.absolute_expires_at, session.idle_expires_at)) &lt;= #{cutoff})
                   OR (session.status = 'ACTIVE'
                       AND LEAST(session.absolute_expires_at, session.idle_expires_at) &lt;= #{cutoff}))
              AND NOT EXISTS (SELECT 1 FROM auth_refresh_token token WHERE token.session_id = session.id)
              <if test="cursorAt != null">
              AND
                   (CASE WHEN session.status = 'ACTIVE'
                         THEN LEAST(session.absolute_expires_at, session.idle_expires_at)
                         ELSE COALESCE(session.revoked_at, session.updated_at,
                                       LEAST(session.absolute_expires_at, session.idle_expires_at)) END, session.id)
                   &gt; (#{cursorAt}, #{cursorId})
              </if>
            ORDER BY eligible_at ASC, session.id ASC
            LIMIT #{limit}
            </script>
            """)
    @ConstructorArgs({
            @Arg(column = "resource_id", javaType = Long.class, id = true),
            @Arg(column = "eligible_at", javaType = Instant.class)
    })
    List<AuthRetentionCandidateRow> findRetentionCandidates(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("cutoff") Instant cutoff,
            @Param("cursorAt") Instant cursorAt,
            @Param("cursorId") Long cursorId,
            @Param("limit") int limit
    );

    @Delete("""
            <script>
            DELETE FROM auth_refresh_session session
            WHERE session.tenant_id = #{tenantId}
              AND session.app_id = #{sourceAppId}
              AND ((session.status IN ('REVOKED', 'EXPIRED')
                    AND COALESCE(session.revoked_at, session.updated_at,
                                 LEAST(session.absolute_expires_at, session.idle_expires_at)) &lt;= #{cutoff})
                   OR (session.status = 'ACTIVE'
                       AND LEAST(session.absolute_expires_at, session.idle_expires_at) &lt;= #{cutoff}))
              AND NOT EXISTS (SELECT 1 FROM auth_refresh_token token WHERE token.session_id = session.id)
              AND session.id IN
              <foreach collection="resourceIds" item="resourceId" open="(" separator="," close=")">
                  #{resourceId}
              </foreach>
            </script>
            """)
    int deleteExpiredWithoutTokens(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("cutoff") Instant cutoff,
            @Param("resourceIds") List<Long> resourceIds
    );
}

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
public interface AuthRefreshTokenMapper extends BaseMapper<AuthRefreshTokenEntity> {

    @Select("""
            <script>
            SELECT token.id AS resource_id,
                   CASE WHEN token.status = 'ACTIVE' THEN token.expires_at
                        ELSE COALESCE(token.used_at, token.updated_at, token.expires_at) END AS eligible_at
            FROM auth_refresh_token token
            JOIN auth_refresh_session session ON session.id = token.session_id
            WHERE session.tenant_id = #{tenantId}
              AND session.app_id = #{sourceAppId}
              AND ((token.status IN ('ROTATED', 'REVOKED', 'EXPIRED', 'REUSED')
                    AND COALESCE(token.used_at, token.updated_at, token.expires_at) &lt;= #{cutoff})
                   OR (token.status = 'ACTIVE' AND token.expires_at &lt;= #{cutoff}))
              <if test="cursorAt != null">
              AND
                   (CASE WHEN token.status = 'ACTIVE' THEN token.expires_at
                         ELSE COALESCE(token.used_at, token.updated_at, token.expires_at) END, token.id)
                   &gt; (#{cursorAt}, #{cursorId})
              </if>
            ORDER BY eligible_at ASC, token.id ASC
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
            DELETE FROM auth_refresh_token token
            USING auth_refresh_session session
            WHERE session.id = token.session_id
              AND session.tenant_id = #{tenantId}
              AND session.app_id = #{sourceAppId}
              AND ((token.status IN ('ROTATED', 'REVOKED', 'EXPIRED', 'REUSED')
                    AND COALESCE(token.used_at, token.updated_at, token.expires_at) &lt;= #{cutoff})
                   OR (token.status = 'ACTIVE' AND token.expires_at &lt;= #{cutoff}))
              AND token.id IN
              <foreach collection="resourceIds" item="resourceId" open="(" separator="," close=")">
                  #{resourceId}
              </foreach>
            </script>
            """)
    int deleteTerminalBefore(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("cutoff") Instant cutoff,
            @Param("resourceIds") List<Long> resourceIds
    );
}

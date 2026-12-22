package io.saasforge.file.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.file.application.TemporaryFileBindingCandidate;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;
import java.util.List;
import java.util.Set;

@Mapper
public interface FileBindingMapper extends BaseMapper<FileBindingEntity> {

    @Select("""
            select 1 from pg_advisory_xact_lock(hashtextextended(cast(jsonb_build_array(
                'FILE_ACTIVE_ROLE', cast(#{tenantId} as bigint), cast(#{sourceAppId} as bigint),
                cast(#{bizType} as text), cast(#{bizId} as text), cast(#{bizRole} as text)) as text), 0))
            """)
    int lockActiveRole(@Param("tenantId") Long tenantId, @Param("sourceAppId") Long sourceAppId,
            @Param("bizType") String bizType, @Param("bizId") String bizId, @Param("bizRole") String bizRole);

    @Select("""
            SELECT b.* FROM file_binding b JOIN file_asset a ON a.id=b.file_id AND a.tenant_id=b.tenant_id
            WHERE b.source_app_id=#{sourceAppId} AND b.biz_type=#{bizType} AND b.biz_id=#{bizId} AND b.biz_role=#{bizRole}
                AND b.unbound_at IS NULL AND a.deleted_at IS NULL AND a.file_code=#{fileCode}
            ORDER BY b.id LIMIT 2
            """)
    List<FileBindingEntity> findOwnedMetadataBindings(@Param("sourceAppId") Long sourceAppId, @Param("fileCode") String fileCode,
            @Param("bizType") String bizType, @Param("bizId") String bizId, @Param("bizRole") String bizRole);

    @Select("""
            SELECT b.* FROM file_binding b JOIN file_asset a ON a.id=b.file_id AND a.tenant_id=b.tenant_id
            WHERE b.source_app_id=#{sourceAppId} AND b.file_id=#{fileId}
                AND b.biz_type=#{bizType} AND b.biz_id=#{bizId} AND b.biz_role=#{bizRole}
                AND b.unbound_at IS NULL AND a.deleted_at IS NULL
            ORDER BY b.id LIMIT 2
            """)
    List<FileBindingEntity> findOwnedMetadataBindingsByFileId(@Param("sourceAppId") Long sourceAppId, @Param("fileId") Long fileId,
            @Param("bizType") String bizType, @Param("bizId") String bizId, @Param("bizRole") String bizRole);

    @Select("""
            SELECT *
            FROM file_binding
            WHERE tenant_id = #{tenantId}
              AND source_app_id = #{sourceAppId}
              AND file_id = #{fileId}
              AND biz_type = #{bizType}
              AND biz_id = #{bizId}
              AND biz_role = #{bizRole}
              AND unbound_at IS NULL
            LIMIT 1
            """)
    FileBindingEntity findActiveBinding(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("fileId") Long fileId,
            @Param("bizType") String bizType,
            @Param("bizId") String bizId,
            @Param("bizRole") String bizRole
    );

    @Select("""
            <script>
            SELECT DISTINCT CAST(biz_id AS bigint)
            FROM file_binding
            WHERE tenant_id = #{tenantId}
              AND biz_type = 'async_job'
              AND unbound_at IS NULL
              AND biz_id IN
              <foreach collection="jobIds" item="jobId" open="(" separator="," close=")">
                  CAST(#{jobId} AS varchar)
              </foreach>
            </script>
            """)
    List<Long> findActiveAsyncJobIds(
            @Param("tenantId") Long tenantId,
            @Param("jobIds") Set<Long> jobIds
    );

    @Select("""
            <script>
            SELECT *
            FROM file_binding
            WHERE tenant_id = #{tenantId}
              AND source_app_id = #{sourceAppId}
              AND biz_type = #{bizType}
              AND unbound_at IS NULL
              AND bound_at &lt;= #{cutoff}
            <if test="afterBindingId != null">
              AND id &gt; #{afterBindingId}
            </if>
            ORDER BY id ASC
            LIMIT #{limit}
            </script>
            """)
    List<FileBindingEntity> findActiveByBizTypeBefore(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("bizType") String bizType,
            @Param("cutoff") Instant cutoff,
            @Param("afterBindingId") Long afterBindingId,
            @Param("limit") int limit
    );

    @Select("""
            <script>
            SELECT id AS binding_id, bound_at
            FROM file_binding
            WHERE tenant_id = #{tenantId}
              AND source_app_id = #{sourceAppId}
              AND biz_type = #{bizType}
              AND biz_role = #{bizRole}
              AND unbound_at IS NULL
              AND bound_at &lt;= #{cutoff}
            <if test="cursorBoundAt != null and cursorBindingId != null">
              AND (bound_at, id) &gt; (#{cursorBoundAt}, #{cursorBindingId})
            </if>
            ORDER BY bound_at ASC, id ASC
            LIMIT #{limit}
            </script>
            """)
    List<TemporaryFileBindingCandidate> findExpiredActiveBindings(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("bizType") String bizType,
            @Param("bizRole") String bizRole,
            @Param("cutoff") Instant cutoff,
            @Param("cursorBoundAt") Instant cursorBoundAt,
            @Param("cursorBindingId") Long cursorBindingId,
            @Param("limit") int limit
    );
}

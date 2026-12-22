package io.saasforge.retention.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface DataRetentionHoldMapper extends BaseMapper<DataRetentionHoldEntity> {

    @Select("select set_config('statement_timeout', #{timeout}, true)")
    String configureStatementTimeout(@Param("timeout") String timeout);

    @Select("select pg_try_advisory_xact_lock(hashtextextended(#{lockKey}, 0))")
    boolean tryLock(@Param("lockKey") String lockKey);

    @Select("select pg_advisory_xact_lock(hashtextextended(#{lockKey}, 0))")
    Object lock(@Param("lockKey") String lockKey);

    @Select("""
            select *
            from data_retention_hold
            where app_id = #{appId}
              and tenant_id = #{tenantId}
              and id = #{holdId}
            """)
    DataRetentionHoldEntity findScopedById(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("holdId") Long holdId
    );

    @Select("""
            select *
            from data_retention_hold
            where app_id = #{appId}
              and id = #{holdId}
            """)
    DataRetentionHoldEntity findByAppIdAndId(
            @Param("appId") Long appId,
            @Param("holdId") Long holdId
    );

    @Select("""
            <script>
            select *
            from data_retention_hold
            where app_id = #{appId}
            <if test="tenantId != null">
              and tenant_id = #{tenantId}
            </if>
            <if test="targetCode != null">
              and target_code = #{targetCode}
            </if>
            <if test="status != null">
              and status = #{status}
            </if>
            order by id desc
            limit #{limit}
            offset #{offset}
            </script>
            """)
    List<DataRetentionHoldEntity> findPage(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("targetCode") String targetCode,
            @Param("status") String status,
            @Param("offset") long offset,
            @Param("limit") int limit
    );

    @Select("""
            <script>
            select count(*)
            from data_retention_hold
            where app_id = #{appId}
            <if test="tenantId != null">
              and tenant_id = #{tenantId}
            </if>
            <if test="targetCode != null">
              and target_code = #{targetCode}
            </if>
            <if test="status != null">
              and status = #{status}
            </if>
            </script>
            """)
    long countPage(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("targetCode") String targetCode,
            @Param("status") String status
    );

    @Update("""
            update data_retention_hold
            set status = 'RELEASED',
                released_by = #{releasedBy},
                released_at = #{releasedAt},
                version_no = version_no + 1
            where app_id = #{appId}
              and tenant_id = #{tenantId}
              and id = #{holdId}
              and status = 'ACTIVE'
            """)
    int release(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("holdId") Long holdId,
            @Param("releasedBy") Long releasedBy,
            @Param("releasedAt") Instant releasedAt
    );

    @Select("""
            <script>
            select *
            from data_retention_hold
            where tenant_id = #{tenantId}
              <if test="appId != null">
              and app_id = #{appId}
              </if>
              and target_code = #{targetCode}
              and status = 'ACTIVE'
              and (hold_until is null or hold_until &gt; #{now})
              and (
                    resource_id is null
                    or resource_id in
                    <foreach collection="resourceIds" item="resourceId" open="(" separator="," close=")">
                        #{resourceId}
                    </foreach>
              )
            </script>
            """)
    List<DataRetentionHoldEntity> findActiveHolds(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("targetCode") String targetCode,
            @Param("resourceIds") Set<Long> resourceIds,
            @Param("now") Instant now
    );
}

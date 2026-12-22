package io.saasforge.dataexchange.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

public interface DataSourceMapper extends BaseMapper<DataSourceEntity> {
    @Select("""
            select p.* from exchange_data_source p
            where p.app_id = #{appId} and p.data_source_code = #{resourceCode}
              and ((#{ownerTenantId,jdbcType=BIGINT} is null and p.metadata_scope = 'APP' and p.tenant_id is null)
                   or (p.metadata_scope = 'TENANT' and p.tenant_id = #{ownerTenantId,jdbcType=BIGINT}))
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    DataSourceEntity selectOwnedByCode(@Param("appId") Long appId, @Param("ownerTenantId") Long ownerTenantId,
            @Param("resourceCode") String resourceCode);


    @Select("""
            select s.id
            from exchange_data_source_version v
            join exchange_data_source s on s.id=v.data_source_id
            where s.app_id=#{appId} and s.id=#{dataSourceId} and v.id=#{versionId}
              and ((#{appShared} and s.metadata_scope='APP' and s.tenant_id is null)
                or (not #{appShared} and s.metadata_scope='TENANT' and s.tenant_id=#{tenantId}))
            for update of v,s
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    Long lockExecutionSource(@Param("appId") Long appId, @Param("tenantId") Long tenantId,
            @Param("dataSourceId") Long dataSourceId, @Param("versionId") Long versionId, @Param("appShared") boolean appShared);

    @Select("""
            select exists (
                select 1
                from exchange_data_source d
                where d.id = #{dataSourceId}
                  and d.app_id = #{appId}
            )
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    boolean existsByApp(@Param("appId") Long appId, @Param("dataSourceId") Long dataSourceId);

    @Select("""
            select d.*
            from exchange_data_source d
            where d.id = #{dataSourceId}
              and d.app_id = #{appId}
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    DataSourceEntity selectForAcquisition(@Param("appId") Long appId, @Param("dataSourceId") Long dataSourceId);

    @Select("""
            select d.*
            from exchange_data_source d
            where d.app_id = #{appId}
              and d.metadata_scope = 'APP'
              and d.data_source_code = #{dataSourceCode}
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    DataSourceEntity selectPlatformByCode(@Param("appId") Long appId, @Param("dataSourceCode") String dataSourceCode);

    @Select("""
            select d.*
            from exchange_data_source d
            where d.id = #{dataSourceId}
              and d.app_id = #{appId}
              and d.metadata_scope = 'APP'
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    DataSourceEntity selectPlatform(@Param("appId") Long appId, @Param("dataSourceId") Long dataSourceId);

    @Select("""
            select d.*
            from exchange_data_source d
            where d.id = #{dataSourceId}
              and d.app_id = #{appId}
              and d.metadata_scope = 'TENANT'
              and d.tenant_id = #{tenantId}
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    DataSourceEntity selectForManagement(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("dataSourceId") Long dataSourceId
    );

    @Update("""
            update exchange_data_source
            set current_published_version_id = #{newVersionId,jdbcType=BIGINT},
                updated_at = #{updatedAt}, state_version = state_version + 1
            where id = #{dataSourceId}
              and app_id = #{appId}
              and metadata_scope = 'TENANT'
              and tenant_id = #{tenantId}
              and (
                (#{expectedVersionId,jdbcType=BIGINT} is null and current_published_version_id is null)
                or current_published_version_id = #{expectedVersionId,jdbcType=BIGINT}
              )
            """)
    int compareAndSetCurrentPublishedVersion(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("dataSourceId") Long dataSourceId,
            @Param("expectedVersionId") Long expectedVersionId,
            @Param("newVersionId") Long newVersionId,
            @Param("updatedAt") java.time.Instant updatedAt
    );

    @Update("""
            update exchange_data_source
            set current_published_version_id = #{newVersionId,jdbcType=BIGINT},
                updated_at = #{updatedAt}, state_version = state_version + 1
            where id = #{dataSourceId}
              and app_id = #{appId}
              and metadata_scope = 'APP'
              and (
                (#{expectedVersionId,jdbcType=BIGINT} is null and current_published_version_id is null)
                or current_published_version_id = #{expectedVersionId,jdbcType=BIGINT}
              )
            """)
    int compareAndSetAppSharedCurrentPublishedVersion(
            @Param("appId") Long appId,
            @Param("dataSourceId") Long dataSourceId,
            @Param("expectedVersionId") Long expectedVersionId,
            @Param("newVersionId") Long newVersionId,
            @Param("updatedAt") java.time.Instant updatedAt
    );

    @Update("""
            update exchange_data_source
            set enabled = #{enabled}, updated_at = #{updatedAt}, state_version = state_version + 1
            where id = #{dataSourceId}
              and app_id = #{appId}
              and metadata_scope = 'TENANT'
              and tenant_id = #{tenantId}
            """)
    int updateEnabled(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("dataSourceId") Long dataSourceId,
            @Param("enabled") boolean enabled,
            @Param("updatedAt") java.time.Instant updatedAt
    );

    @Update("""
            update exchange_data_source
            set enabled = #{enabled}, updated_at = #{updatedAt}, state_version = state_version + 1
            where id = #{dataSourceId}
              and app_id = #{appId}
              and metadata_scope = 'APP'
            """)
    int updateAppSharedEnabled(
            @Param("appId") Long appId,
            @Param("dataSourceId") Long dataSourceId,
            @Param("enabled") boolean enabled,
            @Param("updatedAt") java.time.Instant updatedAt
    );

    @Select("""
            select d.*
            from exchange_data_source d
            where d.app_id = #{appId}
              and d.data_source_code = #{dataSourceCode}
              and (
                (d.metadata_scope = 'TENANT' and d.tenant_id = #{tenantId})
                or (
                    d.metadata_scope = 'APP'
                    and not exists (
                        select 1
                        from exchange_data_source tenant_d
                        where tenant_d.metadata_scope = 'TENANT'
                          and tenant_d.app_id = d.app_id
                          and tenant_d.tenant_id = #{tenantId}
                          and tenant_d.data_source_code = d.data_source_code
                    )
                    and exists (
                        select 1
                        from exchange_data_source_tenant_grant g
                        where g.data_source_id = d.id
                          and g.tenant_id = #{tenantId}
                    )
                )
              )
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    DataSourceEntity selectVisibleByCode(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("dataSourceCode") String dataSourceCode
    );

    @Select("""
            <script>
            select d.*
            from exchange_data_source d
            where d.app_id = #{appId}
              and (
                (d.metadata_scope = 'TENANT' and d.tenant_id = #{tenantId})
                or (
                    d.metadata_scope = 'APP'
                    and (
                        #{includePlatformForManagement} = true
                        or (
                            not exists (
                                select 1
                                from exchange_data_source tenant_d
                                where tenant_d.metadata_scope = 'TENANT'
                                  and tenant_d.app_id = d.app_id
                                  and tenant_d.tenant_id = #{tenantId}
                                  and tenant_d.data_source_code = d.data_source_code
                            )
                            and exists (
                                select 1
                                from exchange_data_source_tenant_grant g
                                where g.data_source_id = d.id
                                  and g.tenant_id = #{tenantId}
                            )
                        )
                    )
                )
            )
            <if test="keyword != null">
              and d.data_source_code ilike concat('%', #{keyword}, '%')
            </if>
            <if test="enabled != null">
              and d.enabled = #{enabled}
            </if>
            order by d.created_at desc, d.id desc
            offset #{offset} limit #{limit}
            </script>
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    List<DataSourceEntity> selectVisiblePage(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("keyword") String keyword,
            @Param("enabled") Boolean enabled,
            @Param("offset") long offset,
            @Param("limit") int limit,
            @Param("includePlatformForManagement") boolean includePlatformForManagement
    );

    @Select("""
            <script>
            select count(*)
            from exchange_data_source d
            where d.app_id = #{appId}
              and (
                (d.metadata_scope = 'TENANT' and d.tenant_id = #{tenantId})
                or (
                    d.metadata_scope = 'APP'
                    and (
                        #{includePlatformForManagement} = true
                        or (
                            not exists (
                                select 1
                                from exchange_data_source tenant_d
                                where tenant_d.metadata_scope = 'TENANT'
                                  and tenant_d.app_id = d.app_id
                                  and tenant_d.tenant_id = #{tenantId}
                                  and tenant_d.data_source_code = d.data_source_code
                            )
                            and exists (
                                select 1
                                from exchange_data_source_tenant_grant g
                                where g.data_source_id = d.id
                                  and g.tenant_id = #{tenantId}
                            )
                        )
                    )
                )
            )
            <if test="keyword != null">
              and d.data_source_code ilike concat('%', #{keyword}, '%')
            </if>
            <if test="enabled != null">
              and d.enabled = #{enabled}
            </if>
            </script>
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    long countVisible(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("keyword") String keyword,
            @Param("enabled") Boolean enabled,
            @Param("includePlatformForManagement") boolean includePlatformForManagement
    );
}

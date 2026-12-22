package io.saasforge.dataexchange.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

public interface QueryMapper extends BaseMapper<QueryEntity> {
    @Select("""
            select p.* from exchange_query p
            where p.app_id = #{appId} and p.query_code = #{resourceCode}
              and ((#{ownerTenantId,jdbcType=BIGINT} is null and p.metadata_scope = 'APP' and p.tenant_id is null)
                   or (p.metadata_scope = 'TENANT' and p.tenant_id = #{ownerTenantId,jdbcType=BIGINT}))
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    QueryEntity selectOwnedByCode(@Param("appId") Long appId, @Param("ownerTenantId") Long ownerTenantId,
            @Param("resourceCode") String resourceCode);


    @Select("""
            select q.* from exchange_query q
            where q.app_id = #{appId} and q.id = #{queryId} and q.metadata_scope = 'APP'
            for update
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    QueryEntity lockPlatform(@Param("appId") Long appId, @Param("queryId") Long queryId);

    @Select("""
            select q.id from exchange_query q
            join exchange_query_version v on v.query_id=q.id
            where q.app_id=#{appId} and v.id=#{versionId}
                and (q.metadata_scope='APP' or (q.metadata_scope='TENANT' and q.tenant_id=#{tenantId}))
            for update of q
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    Long lockExecutionParent(@Param("appId") Long appId, @Param("tenantId") Long tenantId, @Param("versionId") Long versionId);

    @Select("""
            select v.id from exchange_query_version v join exchange_query q on q.id=v.query_id
            where q.app_id=#{appId} and q.id=#{queryId} and v.id=#{versionId}
            for update of v
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    Long lockExecutionVersion(@Param("appId") Long appId, @Param("queryId") Long queryId, @Param("versionId") Long versionId);

    @Select("""
            select q.id from exchange_query q where q.app_id = #{appId} and q.id = #{queryId} for update
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    Long lockParent(@Param("appId") Long appId, @Param("queryId") Long queryId);

    @Select("""
            select coalesce(string_agg(v.id::text || ':' || v.content_digest || ':' || v.status, ',' order by v.id), '')
            from exchange_query_version v join exchange_query q on q.id = v.query_id
            where q.app_id = #{appId} and q.id = #{queryId} and v.status in ('DRAFT', 'PENDING_REVIEW')
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    String openVersionsState(@Param("appId") Long appId, @Param("queryId") Long queryId);

    @Select("""
            select exists (
                select 1
                from exchange_query q
                where q.id = #{queryId}
                  and q.app_id = #{appId}
            )
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    boolean existsByApp(@Param("appId") Long appId, @Param("queryId") Long queryId);

    @Select("""
            select q.*
            from exchange_query q
            where q.app_id = #{appId}
              and q.metadata_scope = 'APP'
              and q.query_code = #{queryCode}
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    QueryEntity selectPlatformByCode(@Param("appId") Long appId, @Param("queryCode") String queryCode);

    @Select("""
            select q.* from exchange_query q
            where q.id = #{queryId}
              and q.app_id = #{appId}
              and q.metadata_scope = 'APP'
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    QueryEntity selectPlatform(@Param("appId") Long appId, @Param("queryId") Long queryId);

    @Select("""
            select q.*
            from exchange_query q
            join exchange_query_version qv
              on qv.id = q.current_published_version_id
             and qv.query_id = q.id
            join exchange_data_source ds
              on ds.id = qv.data_source_id
             and ds.app_id = q.app_id
             and ds.metadata_scope = 'APP'
            join exchange_data_source_tenant_grant g
              on g.data_source_id = ds.id
             and g.tenant_id = #{tenantId}
            where q.app_id = #{appId}
              and q.metadata_scope = 'APP'
            order by q.query_code, q.id
            limit #{limit}
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    List<QueryEntity> selectPlatformPublishedForTenant(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("limit") int limit
    );

    @Select("""
            select q.*
            from exchange_query q
            where q.id = #{queryId}
              and q.app_id = #{appId}
              and q.metadata_scope = 'TENANT'
              and q.tenant_id = #{tenantId}
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    QueryEntity selectForManagement(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("queryId") Long queryId
    );

    @Update("""
            update exchange_query
            set current_published_version_id = #{newVersionId,jdbcType=BIGINT},
                updated_at = #{updatedAt}, state_version = state_version + 1
            where id = #{queryId}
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
            @Param("queryId") Long queryId,
            @Param("expectedVersionId") Long expectedVersionId,
            @Param("newVersionId") Long newVersionId,
            @Param("updatedAt") java.time.Instant updatedAt
    );

    @Update("""
            update exchange_query
            set current_published_version_id = #{newVersionId,jdbcType=BIGINT},
                updated_at = #{updatedAt}, state_version = state_version + 1
            where id = #{queryId}
              and app_id = #{appId}
              and metadata_scope = 'APP'
              and (
                (#{expectedVersionId,jdbcType=BIGINT} is null and current_published_version_id is null)
                or current_published_version_id = #{expectedVersionId,jdbcType=BIGINT}
              )
            """)
    int compareAndSetAppSharedCurrentPublishedVersion(
            @Param("appId") Long appId,
            @Param("queryId") Long queryId,
            @Param("expectedVersionId") Long expectedVersionId,
            @Param("newVersionId") Long newVersionId,
            @Param("updatedAt") java.time.Instant updatedAt
    );

    @Update("""
            update exchange_query
            set enabled = #{enabled}, updated_at = #{updatedAt}, state_version = state_version + 1
            where id = #{queryId} and metadata_scope = 'TENANT' and tenant_id = #{tenantId}
              and app_id = #{appId}
            """)
    int updateEnabled(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("queryId") Long queryId,
            @Param("enabled") boolean enabled,
            @Param("updatedAt") java.time.Instant updatedAt
    );

    @Update("""
            update exchange_query
            set enabled = #{enabled}, updated_at = #{updatedAt}, state_version = state_version + 1
            where id = #{queryId} and metadata_scope = 'APP'
              and app_id = #{appId}
            """)
    int updateAppSharedEnabled(
            @Param("appId") Long appId,
            @Param("queryId") Long queryId,
            @Param("enabled") boolean enabled,
            @Param("updatedAt") java.time.Instant updatedAt
    );

    @Select("""
            select q.*
            from exchange_query q
            where q.app_id = #{appId}
              and q.query_code = #{queryCode}
              and (
                (q.metadata_scope = 'TENANT' and q.tenant_id = #{tenantId})
                or (
                    q.metadata_scope = 'APP'
                    and not exists (
                        select 1
                        from exchange_query tenant_q
                        where tenant_q.metadata_scope = 'TENANT'
                          and tenant_q.app_id = q.app_id
                          and tenant_q.tenant_id = #{tenantId}
                          and tenant_q.query_code = q.query_code
                    )
                    and exists (
                        select 1
                        from exchange_query_version qv
                        join exchange_data_source_version dsv
                          on dsv.id = qv.data_source_version_id
                        join exchange_data_source ds
                          on ds.id = dsv.data_source_id
                         and ds.metadata_scope = 'APP'
                         and ds.app_id = q.app_id
                        join exchange_data_source_tenant_grant g
                          on g.data_source_id = dsv.data_source_id
                        where qv.id = q.current_published_version_id
                          and g.tenant_id = #{tenantId}
                    )
                )
              )
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    QueryEntity selectVisibleByCode(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("queryCode") String queryCode
    );

    @Select("""
            <script>
            select q.*
            from exchange_query q
            where q.app_id = #{appId}
              and (
                (q.metadata_scope = 'TENANT' and q.tenant_id = #{tenantId})
                or (
                    q.metadata_scope = 'APP'
                    and (#{includeUnpublished} = true or (not exists (
                        select 1
                        from exchange_query tenant_q
                        where tenant_q.metadata_scope = 'TENANT'
                          and tenant_q.app_id = q.app_id
                          and tenant_q.tenant_id = #{tenantId}
                          and tenant_q.query_code = q.query_code
                    )
                    and exists (
                        select 1
                        from exchange_query_version qv
                        join exchange_data_source_version dsv
                          on dsv.id = qv.data_source_version_id
                        join exchange_data_source ds
                          on ds.id = dsv.data_source_id
                         and ds.metadata_scope = 'APP'
                         and ds.app_id = q.app_id
                        join exchange_data_source_tenant_grant g
                          on g.data_source_id = dsv.data_source_id
                        where qv.id = q.current_published_version_id
                          and g.tenant_id = #{tenantId}
                    )))
                )
            )
            <if test="keyword != null">
              and q.query_code ilike concat('%', #{keyword}, '%')
            </if>
            <if test="enabled != null">
              and q.enabled = #{enabled}
            </if>
            order by q.created_at desc, q.id desc
            offset #{offset} limit #{limit}
            </script>
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    List<QueryEntity> selectVisiblePage(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("keyword") String keyword,
            @Param("enabled") Boolean enabled,
            @Param("includeUnpublished") boolean includeUnpublished,
            @Param("offset") long offset,
            @Param("limit") int limit
    );

    @Select("""
            <script>
            select count(*)
            from exchange_query q
            where q.app_id = #{appId}
              and (
                (q.metadata_scope = 'TENANT' and q.tenant_id = #{tenantId})
                or (
                    q.metadata_scope = 'APP'
                    and (#{includeUnpublished} = true or (not exists (
                        select 1
                        from exchange_query tenant_q
                        where tenant_q.metadata_scope = 'TENANT'
                          and tenant_q.app_id = q.app_id
                          and tenant_q.tenant_id = #{tenantId}
                          and tenant_q.query_code = q.query_code
                    )
                    and exists (
                        select 1
                        from exchange_query_version qv
                        join exchange_data_source_version dsv
                          on dsv.id = qv.data_source_version_id
                        join exchange_data_source ds
                          on ds.id = dsv.data_source_id
                         and ds.metadata_scope = 'APP'
                         and ds.app_id = q.app_id
                        join exchange_data_source_tenant_grant g
                          on g.data_source_id = dsv.data_source_id
                        where qv.id = q.current_published_version_id
                          and g.tenant_id = #{tenantId}
                    )))
                )
            )
            <if test="keyword != null">
              and q.query_code ilike concat('%', #{keyword}, '%')
            </if>
            <if test="enabled != null">
              and q.enabled = #{enabled}
            </if>
            </script>
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    long countVisible(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("keyword") String keyword,
            @Param("enabled") Boolean enabled,
            @Param("includeUnpublished") boolean includeUnpublished
    );
}

package io.saasforge.dataexchange.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

public interface TemplateMapper extends BaseMapper<TemplateEntity> {
    @Select("""
            select p.* from exchange_template p
            join exchange_template_version v on v.template_id = p.id
            where p.app_id = #{appId} and v.id = #{versionId}
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    TemplateEntity selectVersionOwner(@Param("appId") Long appId, @Param("versionId") Long versionId);

    @Select("""
            select p.* from exchange_template p
            where p.app_id = #{appId} and p.template_code = #{resourceCode}
              and ((#{ownerTenantId,jdbcType=BIGINT} is null and p.metadata_scope = 'APP' and p.tenant_id is null)
                   or (p.metadata_scope = 'TENANT' and p.tenant_id = #{ownerTenantId,jdbcType=BIGINT}))
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    TemplateEntity selectOwnedByCode(@Param("appId") Long appId, @Param("ownerTenantId") Long ownerTenantId,
            @Param("resourceCode") String resourceCode);


    @Select("""
            select exists (
                select 1
                from exchange_template t
                where t.id = #{templateId}
                  and t.app_id = #{appId}
            )
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    boolean existsByApp(@Param("appId") Long appId, @Param("templateId") Long templateId);

    @Select("""
            select t.*
            from exchange_template t
            where t.app_id = #{appId}
              and t.metadata_scope = 'APP'
              and t.template_code = #{templateCode}
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    TemplateEntity selectPlatformByCode(@Param("appId") Long appId, @Param("templateCode") String templateCode);

    @Select("""
            select t.* from exchange_template t
            where t.id = #{templateId}
              and t.app_id = #{appId}
              and t.metadata_scope = 'APP'
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    TemplateEntity selectPlatform(@Param("appId") Long appId, @Param("templateId") Long templateId);

    @Select("""
            select t.*
            from exchange_template t
            where t.id = #{templateId}
              and t.app_id = #{appId}
              and t.metadata_scope = 'TENANT'
              and t.tenant_id = #{tenantId}
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    TemplateEntity selectForManagement(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("templateId") Long templateId
    );

    @Update("""
            update exchange_template
            set current_published_version_id = #{newVersionId,jdbcType=BIGINT},
                updated_at = #{updatedAt}
            where id = #{templateId}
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
            @Param("templateId") Long templateId,
            @Param("expectedVersionId") Long expectedVersionId,
            @Param("newVersionId") Long newVersionId,
            @Param("updatedAt") java.time.Instant updatedAt
    );

    @Update("""
            update exchange_template
            set current_published_version_id = #{newVersionId,jdbcType=BIGINT},
                updated_at = #{updatedAt}
            where id = #{templateId}
              and app_id = #{appId}
              and metadata_scope = 'APP'
              and (
                (#{expectedVersionId,jdbcType=BIGINT} is null and current_published_version_id is null)
                or current_published_version_id = #{expectedVersionId,jdbcType=BIGINT}
              )
            """)
    int compareAndSetAppSharedCurrentPublishedVersion(
            @Param("appId") Long appId,
            @Param("templateId") Long templateId,
            @Param("expectedVersionId") Long expectedVersionId,
            @Param("newVersionId") Long newVersionId,
            @Param("updatedAt") java.time.Instant updatedAt
    );

    @Update("""
            update exchange_template
            set enabled = #{enabled}, updated_at = #{updatedAt}
            where id = #{templateId} and metadata_scope = 'TENANT' and tenant_id = #{tenantId}
              and app_id = #{appId}
            """)
    int updateEnabled(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("templateId") Long templateId,
            @Param("enabled") boolean enabled,
            @Param("updatedAt") java.time.Instant updatedAt
    );

    @Update("""
            update exchange_template
            set enabled = #{enabled}, updated_at = #{updatedAt}
            where id = #{templateId} and metadata_scope = 'APP'
              and app_id = #{appId}
            """)
    int updateAppSharedEnabled(
            @Param("appId") Long appId,
            @Param("templateId") Long templateId,
            @Param("enabled") boolean enabled,
            @Param("updatedAt") java.time.Instant updatedAt
    );

    @Select("""
            select t.*
            from exchange_template t
            where t.app_id = #{appId}
              and t.template_code = #{templateCode}
              and (
                (t.metadata_scope = 'TENANT' and t.tenant_id = #{tenantId})
                or (
                    t.metadata_scope = 'APP'
                    and not exists (
                        select 1
                        from exchange_template tenant_t
                        where tenant_t.metadata_scope = 'TENANT'
                          and tenant_t.app_id = t.app_id
                          and tenant_t.tenant_id = #{tenantId}
                          and tenant_t.template_code = t.template_code
                    )
                    and exists (
                        select 1
                        from exchange_template_version tv
                        where tv.id = t.current_published_version_id
                          and (
                            (
                                tv.query_version_id is null
                                and t.direction = 'IMPORT'
                                and tv.processing_mode = 'STRICT_TEMPLATE'
                                and nullif(btrim(tv.template_file_code), '') is not null
                                and nullif(btrim(tv.import_handler_code), '') is not null
                                and tv.import_commit_mode is not null
                                and tv.import_execution_mode is not null
                            )
                            or (
                                t.direction = 'EXPORT'
                                and tv.query_version_id is not null
                                and (
                                    (tv.processing_mode = 'DIRECT_WRITE'
                                        and tv.template_file_code is null)
                                    or (tv.processing_mode = 'TEMPLATE_FILL'
                                        and nullif(btrim(tv.template_file_code), '') is not null)
                                )
                                and tv.import_handler_code is null
                                and tv.import_commit_mode is null
                                and tv.import_execution_mode is null
                                and exists (
                                    select 1
                                    from exchange_query_version qv
                                    join exchange_query q
                                      on q.id = qv.query_id
                                     and q.metadata_scope = 'APP'
                                     and q.app_id = t.app_id
                                    join exchange_data_source_version dsv
                                      on dsv.id = qv.data_source_version_id
                                    join exchange_data_source ds
                                      on ds.id = dsv.data_source_id
                                     and ds.metadata_scope = 'APP'
                                     and ds.app_id = t.app_id
                                    join exchange_data_source_tenant_grant g
                                      on g.data_source_id = dsv.data_source_id
                                    where qv.id = tv.query_version_id
                                      and g.tenant_id = #{tenantId}
                                )
                            )
                          )
                    )
                )
              )
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    TemplateEntity selectVisibleByCode(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("templateCode") String templateCode
    );

    @Select("""
            <script>
            select t.*
            from exchange_template t
            where t.app_id = #{appId}
              and (
                (t.metadata_scope = 'TENANT' and t.tenant_id = #{tenantId})
                or (
                    t.metadata_scope = 'APP'
                    and not exists (
                        select 1
                        from exchange_template tenant_t
                        where tenant_t.metadata_scope = 'TENANT'
                          and tenant_t.app_id = t.app_id
                          and tenant_t.tenant_id = #{tenantId}
                          and tenant_t.template_code = t.template_code
                    )
                    and exists (
                        select 1
                        from exchange_template_version tv
                        where tv.id = t.current_published_version_id
                          and (
                            (
                                tv.query_version_id is null
                                and t.direction = 'IMPORT'
                                and tv.processing_mode = 'STRICT_TEMPLATE'
                                and nullif(btrim(tv.template_file_code), '') is not null
                                and nullif(btrim(tv.import_handler_code), '') is not null
                                and tv.import_commit_mode is not null
                                and tv.import_execution_mode is not null
                            )
                            or (
                                t.direction = 'EXPORT'
                                and tv.query_version_id is not null
                                and (
                                    (tv.processing_mode = 'DIRECT_WRITE'
                                        and tv.template_file_code is null)
                                    or (tv.processing_mode = 'TEMPLATE_FILL'
                                        and nullif(btrim(tv.template_file_code), '') is not null)
                                )
                                and tv.import_handler_code is null
                                and tv.import_commit_mode is null
                                and tv.import_execution_mode is null
                                and exists (
                                    select 1
                                    from exchange_query_version qv
                                    join exchange_query q
                                      on q.id = qv.query_id
                                     and q.metadata_scope = 'APP'
                                     and q.app_id = t.app_id
                                    join exchange_data_source_version dsv
                                      on dsv.id = qv.data_source_version_id
                                    join exchange_data_source ds
                                      on ds.id = dsv.data_source_id
                                     and ds.metadata_scope = 'APP'
                                     and ds.app_id = t.app_id
                                    join exchange_data_source_tenant_grant g
                                      on g.data_source_id = dsv.data_source_id
                                    where qv.id = tv.query_version_id
                                      and g.tenant_id = #{tenantId}
                                )
                            )
                          )
                    )
                )
            )
            <if test="keyword != null">
              and t.template_code ilike concat('%', #{keyword}, '%')
            </if>
            <if test="enabled != null">
              and t.enabled = #{enabled}
            </if>
            order by t.created_at desc, t.id desc
            offset #{offset} limit #{limit}
            </script>
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    List<TemplateEntity> selectVisiblePage(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("keyword") String keyword,
            @Param("enabled") Boolean enabled,
            @Param("offset") long offset,
            @Param("limit") int limit
    );

    @Select("""
            <script>
            select count(*)
            from exchange_template t
            where t.app_id = #{appId}
              and (
                (t.metadata_scope = 'TENANT' and t.tenant_id = #{tenantId})
                or (
                    t.metadata_scope = 'APP'
                    and not exists (
                        select 1
                        from exchange_template tenant_t
                        where tenant_t.metadata_scope = 'TENANT'
                          and tenant_t.app_id = t.app_id
                          and tenant_t.tenant_id = #{tenantId}
                          and tenant_t.template_code = t.template_code
                    )
                    and exists (
                        select 1
                        from exchange_template_version tv
                        where tv.id = t.current_published_version_id
                          and (
                            (
                                tv.query_version_id is null
                                and t.direction = 'IMPORT'
                                and tv.processing_mode = 'STRICT_TEMPLATE'
                                and nullif(btrim(tv.template_file_code), '') is not null
                                and nullif(btrim(tv.import_handler_code), '') is not null
                                and tv.import_commit_mode is not null
                                and tv.import_execution_mode is not null
                            )
                            or (
                                t.direction = 'EXPORT'
                                and tv.query_version_id is not null
                                and (
                                    (tv.processing_mode = 'DIRECT_WRITE'
                                        and tv.template_file_code is null)
                                    or (tv.processing_mode = 'TEMPLATE_FILL'
                                        and nullif(btrim(tv.template_file_code), '') is not null)
                                )
                                and tv.import_handler_code is null
                                and tv.import_commit_mode is null
                                and tv.import_execution_mode is null
                                and exists (
                                    select 1
                                    from exchange_query_version qv
                                    join exchange_query q
                                      on q.id = qv.query_id
                                     and q.metadata_scope = 'APP'
                                     and q.app_id = t.app_id
                                    join exchange_data_source_version dsv
                                      on dsv.id = qv.data_source_version_id
                                    join exchange_data_source ds
                                      on ds.id = dsv.data_source_id
                                     and ds.metadata_scope = 'APP'
                                     and ds.app_id = t.app_id
                                    join exchange_data_source_tenant_grant g
                                      on g.data_source_id = dsv.data_source_id
                                    where qv.id = tv.query_version_id
                                      and g.tenant_id = #{tenantId}
                                )
                            )
                          )
                    )
                )
            )
            <if test="keyword != null">
              and t.template_code ilike concat('%', #{keyword}, '%')
            </if>
            <if test="enabled != null">
              and t.enabled = #{enabled}
            </if>
            </script>
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    long countVisible(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("keyword") String keyword,
            @Param("enabled") Boolean enabled
    );
}

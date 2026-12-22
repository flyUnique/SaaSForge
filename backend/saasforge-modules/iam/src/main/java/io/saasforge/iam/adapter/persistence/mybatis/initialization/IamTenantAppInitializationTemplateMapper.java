package io.saasforge.iam.adapter.persistence.mybatis.initialization;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface IamTenantAppInitializationTemplateMapper
        extends BaseMapper<IamTenantAppInitializationTemplateEntity> {
    @org.apache.ibatis.annotations.Select("<script>select * from sys_tenant_app_initialization_template ${ew.customSqlSegment}</script>")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    java.util.List<IamTenantAppInitializationTemplateEntity> selectRuntimeRows(@Param("ew") com.baomidou.mybatisplus.core.conditions.Wrapper<IamTenantAppInitializationTemplateEntity> selector);


    @org.apache.ibatis.annotations.Select("select pg_advisory_xact_lock(hashtextextended('iam-initialization:' || cast(#{appId} as text), 0))")
    String lockApp(@Param("appId") Long appId);

    @Update("""
            update sys_tenant_app_initialization_template set
                template_name = #{entity.templateName},
                status = #{entity.status},
                active_version_id = #{entity.activeVersionId},
                description = #{entity.description},
                updated_by_type = #{entity.updatedByType},
                updated_by_id = #{entity.updatedById},
                updated_at = #{entity.updatedAt},
                version_no = #{entity.versionNo}
            where id = #{entity.id}
              and app_id = #{entity.appId}
              and version_no = #{expectedVersionNo}
            """)
    int updateByAppIdAndVersion(
            @Param("entity") IamTenantAppInitializationTemplateEntity entity,
            @Param("expectedVersionNo") long expectedVersionNo
    );
}

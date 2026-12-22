package io.saasforge.contract.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface ContractTemplateMapper extends BaseMapper<ContractTemplateEntity> {

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select("select * from contract_template where app_id = #{appId} and id = #{templateId} and (not installation_only or current_published_version_id is not null)")
    ContractTemplateEntity selectByAppIdAndId(@Param("appId") Long appId, @Param("templateId") Long templateId);

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select("select * from contract_template where app_id = #{appId} and template_code = #{templateCode} and (not installation_only or current_published_version_id is not null)")
    ContractTemplateEntity selectByAppIdAndCode(
            @Param("appId") Long appId,
            @Param("templateCode") String templateCode
    );

    @Select("""
            select * from contract_template
            where app_id = #{appId} and (not installation_only or current_published_version_id is not null)
            order by updated_at desc, id desc
            offset #{offset} limit #{limit}
            """)
    List<ContractTemplateEntity> selectPage(
            @Param("appId") Long appId,
            @Param("offset") long offset,
            @Param("limit") int limit
    );

    @Select("select count(*) from contract_template where app_id = #{appId} and (not installation_only or current_published_version_id is not null)")
    long countByAppId(@Param("appId") Long appId);

    @Update("""
            update contract_template set
                template_code = #{entity.templateCode}, template_name = #{entity.templateName},
                biz_scene = #{entity.bizScene}, status = #{entity.status},
                current_published_version_id = #{entity.currentPublishedVersionId},
                description = #{entity.description}, updated_by = #{entity.updatedBy},
                updated_at = #{entity.updatedAt}, version_no = #{entity.versionNo}
            where app_id = #{entity.appId} and id = #{entity.id} and version_no = #{expectedVersionNo}
            """)
    int updateByAppIdAndVersion(
            @Param("entity") ContractTemplateEntity entity,
            @Param("expectedVersionNo") long expectedVersionNo
    );

    @Insert("""
            insert into contract_template_change_log (
                id, app_id, template_id, version_id, action, operator_id, snapshot, reason, created_at
            ) values (
                #{id}, #{appId}, #{templateId}, #{versionId}, #{action}, #{operatorId},
                #{snapshot,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                #{reason}, #{createdAt}
            )
            """)
    int insertChange(ContractTemplateChangeEntity entity);

    @Update("""
            update contract_template_change_log
            set version_id = null
            where app_id = #{appId} and template_id = #{templateId} and version_id = #{versionId}
            """)
    int detachChangeVersion(
            @Param("appId") Long appId,
            @Param("templateId") Long templateId,
            @Param("versionId") Long versionId
    );

    @Update("""
            update contract_template
            set current_published_version_id = null
            where app_id = #{appId} and id = #{templateId} and version_no = #{expectedVersionNo}
            """)
    int detachCurrentPublishedVersion(
            @Param("appId") Long appId,
            @Param("templateId") Long templateId,
            @Param("expectedVersionNo") long expectedVersionNo
    );

    @Select("""
            select exists(select 1 from contract_template_change_log where app_id=#{appId} and template_id=#{templateId} and action in ('PUBLISH','RESTORE_PUBLISHED'))
                or exists(select 1 from contract_template_version where app_id=#{appId} and template_id=#{templateId} and status in ('PUBLISHED','RETIRED'))
                or exists(select 1 from contract_template_installation_candidate where app_id=#{appId} and template_id=#{templateId})
            """)
    @Options(useCache=false,flushCache=Options.FlushCachePolicy.TRUE)
    boolean hasRetainedHistory(@Param("appId") Long appId,@Param("templateId") Long templateId);

    @Delete("""
            delete from contract_template_change_log
            where app_id = #{appId} and template_id = #{templateId}
            """)
    int deleteChanges(@Param("appId") Long appId, @Param("templateId") Long templateId);

    @Delete("""
            delete from contract_template
            where app_id = #{appId} and id = #{templateId} and version_no = #{expectedVersionNo}
            """)
    int deleteTemplate(
            @Param("appId") Long appId,
            @Param("templateId") Long templateId,
            @Param("expectedVersionNo") long expectedVersionNo
    );
}

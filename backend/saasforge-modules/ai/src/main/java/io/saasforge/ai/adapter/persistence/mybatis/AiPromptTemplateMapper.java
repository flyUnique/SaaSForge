package io.saasforge.ai.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface AiPromptTemplateMapper extends BaseMapper<AiPromptTemplateEntity> {
    @org.apache.ibatis.annotations.Select("<script>select <choose><when test='ew.sqlSelect != null'>${ew.sqlSelect}</when><otherwise>*</otherwise></choose> from ai_prompt_template ${ew.customSqlSegment}</script>")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    AiPromptTemplateEntity selectRuntimeRow(@org.apache.ibatis.annotations.Param("ew") com.baomidou.mybatisplus.core.conditions.Wrapper<AiPromptTemplateEntity> selector);

    @org.apache.ibatis.annotations.Select("<script>select " + AiPromptContentDefinition.COLUMNS + " from ai_prompt_template where " +
            "<foreach collection='references' item='r' separator=' or '>(app_id = #{r.identity.appId} and tenant_id is not distinct from #{r.identity.tenantId,jdbcType=BIGINT} and use_case_code = #{r.identity.resourceKey} and id = #{r.versionId} and version_no = cast(#{r.contentRevision} as bigint))</foreach></script>")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    java.util.List<AiPromptTemplateEntity> selectExactContent(@org.apache.ibatis.annotations.Param("references") java.util.List<io.saasforge.metadatachange.core.MetadataContentReference> references);
}

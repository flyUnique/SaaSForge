package io.saasforge.notification.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface MessageTemplateMapper extends BaseMapper<MessageTemplateEntity> {
    @org.apache.ibatis.annotations.Select("<script>select <choose><when test='ew.sqlSelect != null'>${ew.sqlSelect}</when><otherwise>*</otherwise></choose> from message_template ${ew.customSqlSegment}</script>")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    MessageTemplateEntity selectRuntimeRow(@org.apache.ibatis.annotations.Param("ew") com.baomidou.mybatisplus.core.conditions.Wrapper<MessageTemplateEntity> selector);

    @org.apache.ibatis.annotations.Select("<script>select " + NotificationRuntimeContents.TEMPLATE_COLUMNS + " from message_template where " + "<foreach collection='references' item='r' separator=' or '>(app_id = #{r.identity.appId} and tenant_id is not distinct from #{r.identity.tenantId,jdbcType=BIGINT} and template_code = #{r.identity.resourceKey} and id = #{r.versionId} and version_no = cast(#{r.contentRevision} as bigint))</foreach></script>")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    java.util.List<MessageTemplateEntity> selectExactContent(@org.apache.ibatis.annotations.Param("references") java.util.List<io.saasforge.metadatachange.core.MetadataContentReference> references);

    @org.apache.ibatis.annotations.Select("""
            select id, app_id, tenant_id, template_code from message_template
            where app_id = #{appId} and id = #{templateId}
            """)
    MessageTemplateEntity selectIdentity(@org.apache.ibatis.annotations.Param("appId") Long appId,
            @org.apache.ibatis.annotations.Param("templateId") Long templateId);

}

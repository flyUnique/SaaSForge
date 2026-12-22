package io.saasforge.iam.adapter.persistence.mybatis.initialization;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface IamTenantAppInitializationTemplateVersionMapper
        extends BaseMapper<IamTenantAppInitializationTemplateVersionEntity> {
    @org.apache.ibatis.annotations.Select("<script>select * from sys_tenant_app_initialization_template_version where app_id=#{appId} and id=#{versionId} <if test='templateId != null'>and template_id=#{templateId}</if></script>")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    IamTenantAppInitializationTemplateVersionEntity selectSourceVersion(@org.apache.ibatis.annotations.Param("appId") Long appId,
            @org.apache.ibatis.annotations.Param("templateId") Long templateId, @org.apache.ibatis.annotations.Param("versionId") Long versionId);

    @org.apache.ibatis.annotations.Select("select * from sys_tenant_app_initialization_template_version where app_id=#{appId} and template_id=#{templateId} order by version_no desc,id desc offset #{offset} limit #{limit}")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    java.util.List<IamTenantAppInitializationTemplateVersionEntity> selectSourceVersions(@org.apache.ibatis.annotations.Param("appId") Long appId,
            @org.apache.ibatis.annotations.Param("templateId") Long templateId, @org.apache.ibatis.annotations.Param("offset") int offset,
            @org.apache.ibatis.annotations.Param("limit") int limit);

    String DESCRIPTOR = "v.id,v.app_id,v.template_id,v.version_no,v.status,v.description,v.created_by_type,v.created_by_id,v.created_at,v.published_at,p.digest as publicationDigest";
    String OWNER_JOIN = " from sys_tenant_app_initialization_template_version v left join sys_tenant_app_initialization_publication p on p.app_id=v.app_id and p.template_id=v.template_id and p.version_id=v.id ";

    @org.apache.ibatis.annotations.Select("<script>select " + DESCRIPTOR + OWNER_JOIN
            + "where v.app_id=#{appId} and v.id=#{versionId} <if test='templateId != null'>and v.template_id=#{templateId}</if></script>")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    IamTenantAppInitializationTemplateVersionEntity selectVersionDescriptor(@org.apache.ibatis.annotations.Param("appId") Long appId,
            @org.apache.ibatis.annotations.Param("templateId") Long templateId, @org.apache.ibatis.annotations.Param("versionId") Long versionId);

    @org.apache.ibatis.annotations.Select("select " + DESCRIPTOR + OWNER_JOIN
            + "where v.app_id=#{appId} and v.template_id=#{templateId} order by v.version_no desc,v.id desc offset #{offset} limit #{limit}")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    java.util.List<IamTenantAppInitializationTemplateVersionEntity> selectVersionDescriptors(@org.apache.ibatis.annotations.Param("appId") Long appId,
            @org.apache.ibatis.annotations.Param("templateId") Long templateId, @org.apache.ibatis.annotations.Param("offset") int offset,
            @org.apache.ibatis.annotations.Param("limit") int limit);

    @org.apache.ibatis.annotations.Select("<script>select v.*,p.digest as publicationDigest" + OWNER_JOIN + "where "
            + "<foreach collection='references' item='ref' separator=' or '>(v.app_id=#{ref.identity.appId} and v.template_id=cast(#{ref.identity.resourceKey} as bigint) "
            + "and v.id=#{ref.versionId} and p.digest=#{ref.contentRevision})</foreach></script>")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    java.util.List<IamTenantAppInitializationTemplateVersionEntity> selectExactContent(
            @org.apache.ibatis.annotations.Param("references") java.util.List<io.saasforge.metadatachange.core.MetadataContentReference> references);
}

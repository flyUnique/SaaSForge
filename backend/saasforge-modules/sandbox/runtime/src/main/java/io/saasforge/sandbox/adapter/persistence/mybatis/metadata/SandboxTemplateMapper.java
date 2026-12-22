package io.saasforge.sandbox.adapter.persistence.mybatis.metadata;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import io.saasforge.metadatachange.core.MetadataContentReference;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface SandboxTemplateMapper extends BaseMapper<SandboxTemplateEntity> {
    @Select("<script>select id, metadata_scope, app_id, code, template_version, digest, enabled, published_at, created_at, updated_at, created_by_type, created_by_id, updated_by_type, updated_by_id, version_no<if test='content'>, template_snapshot::text</if> from sandbox_template ${ew.customSqlSegment}</script>")
    @org.apache.ibatis.annotations.Results(id = "sandboxTemplateNativeMap", value = {
            @org.apache.ibatis.annotations.Result(column = "id", property = "id"),
            @org.apache.ibatis.annotations.Result(column = "metadata_scope", property = "metadataScope"),
            @org.apache.ibatis.annotations.Result(column = "app_id", property = "appId"),
            @org.apache.ibatis.annotations.Result(column = "code", property = "code"),
            @org.apache.ibatis.annotations.Result(column = "template_version", property = "templateVersion"),
            @org.apache.ibatis.annotations.Result(column = "digest", property = "digest"),
            @org.apache.ibatis.annotations.Result(column = "template_snapshot", property = "templateSnapshot", typeHandler = io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler.class),
            @org.apache.ibatis.annotations.Result(column = "enabled", property = "enabled"),
            @org.apache.ibatis.annotations.Result(column = "published_at", property = "publishedAt"),
            @org.apache.ibatis.annotations.Result(column = "created_at", property = "createdAt"),
            @org.apache.ibatis.annotations.Result(column = "updated_at", property = "updatedAt"),
            @org.apache.ibatis.annotations.Result(column = "created_by_type", property = "createdByType"),
            @org.apache.ibatis.annotations.Result(column = "created_by_id", property = "createdById"),
            @org.apache.ibatis.annotations.Result(column = "updated_by_type", property = "updatedByType"),
            @org.apache.ibatis.annotations.Result(column = "updated_by_id", property = "updatedById"),
            @org.apache.ibatis.annotations.Result(column = "version_no", property = "versionNo")
    })
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    List<SandboxTemplateEntity> selectNative(@Param("ew") Wrapper<SandboxTemplateEntity> query, @Param("content") boolean content);

    @Select("""
            <script>select id, metadata_scope, app_id, code, template_version, digest, template_snapshot::text, enabled, published_at, created_at, updated_at, created_by_type, created_by_id, updated_by_type, updated_by_id, version_no from sandbox_template where
            <foreach collection="refs" item="ref" separator=" or ">
            (id=#{ref.versionId} and metadata_scope=#{ref.identity.scope} and app_id is not distinct from #{ref.identity.appId,jdbcType=BIGINT}
             and code=#{ref.identity.resourceKey} and version_no=#{ref.contentRevision}::bigint and digest=('sha256:' || #{ref.contentDigest}))
            </foreach></script>
            """)
    @ResultMap("sandboxTemplateNativeMap")
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    List<SandboxTemplateEntity> selectExactContent(@Param("refs") List<MetadataContentReference> refs);
}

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
public interface SandboxProviderRouteMapper extends BaseMapper<SandboxProviderRouteEntity> {
    @Select("<script>select id, metadata_scope, app_id, code, route_version, route_digest, enabled, published_at, created_at, updated_at, created_by_type, created_by_id, updated_by_type, updated_by_id, version_no<if test='content'>, template_scope</if><if test='content'>, template_app_id</if><if test='content'>, template_code</if><if test='content'>, template_version</if><if test='content'>, template_digest</if><if test='content'>, provider_code</if><if test='content'>, protocol_version</if><if test='content'>, route_snapshot::text</if> from sandbox_provider_route ${ew.customSqlSegment}</script>")
    @org.apache.ibatis.annotations.Results(id = "sandboxProviderRouteNativeMap", value = {
            @org.apache.ibatis.annotations.Result(column = "id", property = "id"),
            @org.apache.ibatis.annotations.Result(column = "metadata_scope", property = "metadataScope"),
            @org.apache.ibatis.annotations.Result(column = "app_id", property = "appId"),
            @org.apache.ibatis.annotations.Result(column = "code", property = "code"),
            @org.apache.ibatis.annotations.Result(column = "route_version", property = "routeVersion"),
            @org.apache.ibatis.annotations.Result(column = "template_scope", property = "templateScope"),
            @org.apache.ibatis.annotations.Result(column = "template_app_id", property = "templateAppId"),
            @org.apache.ibatis.annotations.Result(column = "template_code", property = "templateCode"),
            @org.apache.ibatis.annotations.Result(column = "template_version", property = "templateVersion"),
            @org.apache.ibatis.annotations.Result(column = "template_digest", property = "templateDigest"),
            @org.apache.ibatis.annotations.Result(column = "provider_code", property = "providerCode"),
            @org.apache.ibatis.annotations.Result(column = "protocol_version", property = "protocolVersion"),
            @org.apache.ibatis.annotations.Result(column = "route_digest", property = "routeDigest"),
            @org.apache.ibatis.annotations.Result(column = "route_snapshot", property = "routeSnapshot", typeHandler = io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler.class),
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
    List<SandboxProviderRouteEntity> selectNative(@Param("ew") Wrapper<SandboxProviderRouteEntity> query, @Param("content") boolean content);

    @Select("""
            <script>select id, metadata_scope, app_id, code, route_version, template_scope, template_app_id, template_code, template_version, template_digest, provider_code, protocol_version, route_digest, route_snapshot::text, enabled, published_at, created_at, updated_at, created_by_type, created_by_id, updated_by_type, updated_by_id, version_no from sandbox_provider_route where
            <foreach collection="refs" item="ref" separator=" or ">
            (id=#{ref.versionId} and metadata_scope=#{ref.identity.scope} and app_id is not distinct from #{ref.identity.appId,jdbcType=BIGINT}
             and code=#{ref.identity.resourceKey} and version_no=#{ref.contentRevision}::bigint and route_digest=('sha256:' || #{ref.contentDigest}))
            </foreach></script>
            """)
    @ResultMap("sandboxProviderRouteNativeMap")
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    List<SandboxProviderRouteEntity> selectExactContent(@Param("refs") List<MetadataContentReference> refs);
}

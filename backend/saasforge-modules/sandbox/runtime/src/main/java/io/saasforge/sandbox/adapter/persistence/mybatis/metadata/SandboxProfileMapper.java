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
public interface SandboxProfileMapper extends BaseMapper<SandboxProfileEntity> {
    @Select("<script>select id, metadata_scope, app_id, code, profile_version, digest, enabled, published_at, created_at, updated_at, created_by_type, created_by_id, updated_by_type, updated_by_id, version_no<if test='content'>, ttl_seconds</if><if test='content'>, network_allowed</if><if test='content'>, background_process_allowed</if> from sandbox_profile ${ew.customSqlSegment}</script>")
    @org.apache.ibatis.annotations.Results(id = "sandboxProfileNativeMap", value = {
            @org.apache.ibatis.annotations.Result(column = "id", property = "id"),
            @org.apache.ibatis.annotations.Result(column = "metadata_scope", property = "metadataScope"),
            @org.apache.ibatis.annotations.Result(column = "app_id", property = "appId"),
            @org.apache.ibatis.annotations.Result(column = "code", property = "code"),
            @org.apache.ibatis.annotations.Result(column = "profile_version", property = "profileVersion"),
            @org.apache.ibatis.annotations.Result(column = "digest", property = "digest"),
            @org.apache.ibatis.annotations.Result(column = "ttl_seconds", property = "ttlSeconds"),
            @org.apache.ibatis.annotations.Result(column = "network_allowed", property = "networkAllowed"),
            @org.apache.ibatis.annotations.Result(column = "background_process_allowed", property = "backgroundProcessAllowed"),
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
    List<SandboxProfileEntity> selectNative(@Param("ew") Wrapper<SandboxProfileEntity> query, @Param("content") boolean content);

    @Select("""
            <script>select id, metadata_scope, app_id, code, profile_version, digest, ttl_seconds, network_allowed, background_process_allowed, enabled, published_at, created_at, updated_at, created_by_type, created_by_id, updated_by_type, updated_by_id, version_no from sandbox_profile where
            <foreach collection="refs" item="ref" separator=" or ">
            (id=#{ref.versionId} and metadata_scope=#{ref.identity.scope} and app_id is not distinct from #{ref.identity.appId,jdbcType=BIGINT}
             and code=#{ref.identity.resourceKey} and version_no=#{ref.contentRevision}::bigint and digest=('sha256:' || #{ref.contentDigest}))
            </foreach></script>
            """)
    @ResultMap("sandboxProfileNativeMap")
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    List<SandboxProfileEntity> selectExactContent(@Param("refs") List<MetadataContentReference> refs);
}

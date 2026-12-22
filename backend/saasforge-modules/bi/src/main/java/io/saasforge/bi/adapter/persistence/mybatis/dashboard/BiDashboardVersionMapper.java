package io.saasforge.bi.adapter.persistence.mybatis.dashboard;

import io.saasforge.bi.adapter.persistence.mapper.BiLiveMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import java.time.Instant;

public interface BiDashboardVersionMapper extends BiLiveMapper<BiDashboardVersionEntity> {
    @Select("select 1 from pg_advisory_xact_lock(hashtextextended('bi-dashboard-default:' || #{appId}::text,0))")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    int lockAppDefaults(@Param("appId") Long appId);
    @Select("select coalesce(max(revision_no),0)+1 from bi_dashboard_version where app_id=#{appId} and dashboard_id=#{dashboardId}")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    int nextRevisionNo(@Param("appId") Long appId,@Param("dashboardId") Long dashboardId);
    @Select("""
            select dashboard_version_id from bi_dashboard_version_seal where app_id=#{appId} and dashboard_id=#{dashboardId}
                and installation_id=#{installationId} and plan_revision=#{planRevision} and material_digest=#{materialDigest}
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    Long findPreparedVersionId(@Param("appId") Long appId,@Param("dashboardId") Long dashboardId,@Param("installationId") Long installationId,
            @Param("planRevision") long planRevision,@Param("materialDigest") String materialDigest);
    @Select("select portable_content::text from bi_dashboard_version_seal where app_id=#{appId} and installation_id=#{installationId} and dashboard_version_id=#{versionId}")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    String findContent(@Param("appId") Long appId,@Param("installationId") Long installationId,@Param("versionId") Long versionId);
    @Insert("""
            insert into bi_dashboard_version_seal(app_id,installation_id,dashboard_id,dashboard_version_id,plan_revision,material_digest,
                portable_content,sealed_by,sealed_at)
            values(#{appId},#{installationId},#{dashboardId},#{versionId},#{planRevision},#{materialDigest},
                cast(#{content} as jsonb),#{actorId},#{sealedAt})
            """)
    int insertSeal(@Param("appId") Long appId,@Param("installationId") Long installationId,@Param("dashboardId") Long dashboardId,
            @Param("versionId") Long versionId,@Param("planRevision") long planRevision,@Param("materialDigest") String materialDigest,
            @Param("content") String content,@Param("actorId") Long actorId,@Param("sealedAt") Instant sealedAt);
    @Select("""
            select id, app_id, dashboard_id, revision_no,
                status, content_digest, validation_status, validated_digest,
                validation_summary_payload, validated_at, created_by, updated_by_type,
                updated_by, published_by, created_at, updated_at,
                published_at, version_no, title, subtitle,
                description, view_permission_code, renderer_type, renderer_key,
                grid_columns, row_height, grid_gap
            from bi_dashboard_version where app_id=#{appId} and id=#{versionId} and (#{status,jdbcType=VARCHAR} is null or status=#{status,jdbcType=VARCHAR})
            """)
    @org.apache.ibatis.annotations.ResultMap("mybatis-plus_BiDashboardVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    BiDashboardVersionEntity selectDescriptor(@Param("appId") Long appId, @Param("versionId") Long versionId, @Param("status") String status);

    @Select("""
            <script>
            select * from bi_dashboard_version where
            <foreach collection='references' item='ref' separator=' or '>(app_id=#{ref.identity.appId} and dashboard_id=cast(#{ref.identity.resourceKey} as bigint) and id=#{ref.versionId} and version_no=cast(#{ref.contentRevision} as bigint))</foreach>
            </script>
            """)
    @org.apache.ibatis.annotations.ResultMap("mybatis-plus_BiDashboardVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    java.util.List<BiDashboardVersionEntity> selectExactBodies(@Param("references") java.util.List<io.saasforge.metadatachange.core.MetadataContentReference> references);
    @Select("""
            <script>
            select id, app_id, dashboard_id, revision_no,
                status, content_digest, validation_status, validated_digest,
                validation_summary_payload, validated_at, created_by, updated_by_type,
                updated_by, published_by, created_at, updated_at,
                published_at, version_no, title, subtitle,
                description, view_permission_code, renderer_type, renderer_key,
                grid_columns, row_height, grid_gap
            from bi_dashboard_version where
            <foreach collection='references' item='ref' separator=' or '>(app_id=#{ref.identity.appId} and dashboard_id=cast(#{ref.identity.resourceKey} as bigint) and id=#{ref.versionId} and version_no=cast(#{ref.contentRevision} as bigint))</foreach>
            </script>
            """)
    @org.apache.ibatis.annotations.ResultMap("mybatis-plus_BiDashboardVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    java.util.List<BiDashboardVersionEntity> selectExactDescriptors(@Param("references") java.util.List<io.saasforge.metadatachange.core.MetadataContentReference> references);
    @Select("""
            <script>
            select id, app_id, dashboard_id, revision_no,
                status, content_digest, validation_status, validated_digest,
                validation_summary_payload, validated_at, created_by, updated_by_type,
                updated_by, published_by, created_at, updated_at,
                published_at, version_no, title, subtitle,
                description, view_permission_code, renderer_type, renderer_key,
                grid_columns, row_height, grid_gap
            from bi_dashboard_version where app_id=#{appId} and id in
            <foreach collection='versionIds' item='versionId' open='(' close=')' separator=','>#{versionId}</foreach>
            </script>
            """)
    @org.apache.ibatis.annotations.ResultMap("mybatis-plus_BiDashboardVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    java.util.List<BiDashboardVersionEntity> selectDescriptors(@Param("appId") Long appId, @Param("versionIds") java.util.List<Long> versionIds);

    @Override
    @org.apache.ibatis.annotations.Select("""
            <script>
            select <choose><when test="ew != null and ew.sqlSelect != null">${ew.sqlSelect}</when><otherwise>*</otherwise></choose>
            from bi_dashboard_version
            <if test="ew != null">${ew.customSqlSegment}</if>
            </script>
            """)
    @org.apache.ibatis.annotations.ResultMap("mybatis-plus_BiDashboardVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    java.util.List<BiDashboardVersionEntity> selectLiveList(
            @org.apache.ibatis.annotations.Param("ew") com.baomidou.mybatisplus.core.conditions.Wrapper<BiDashboardVersionEntity> query);
}

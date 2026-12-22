package io.saasforge.bi.adapter.persistence.mybatis.chart;

import io.saasforge.bi.adapter.persistence.mapper.BiLiveMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import java.time.Instant;

public interface BiChartVersionMapper extends BiLiveMapper<BiChartVersionEntity> {
    @Select("select coalesce(max(revision_no),0)+1 from bi_chart_version where app_id=#{appId} and chart_id=#{chartId}")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    int nextRevisionNo(@Param("appId") Long appId,@Param("chartId") Long chartId);

    @Select("""
            select chart_version_id from bi_chart_version_seal where app_id=#{appId} and chart_id=#{chartId}
                and installation_id=#{installationId} and plan_revision=#{planRevision} and material_digest=#{materialDigest}
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    Long findPreparedVersionId(@Param("appId") Long appId,@Param("chartId") Long chartId,@Param("installationId") Long installationId,
            @Param("planRevision") long planRevision,@Param("materialDigest") String materialDigest);

    @Select("select portable_content::text from bi_chart_version_seal where app_id=#{appId} and installation_id=#{installationId} and chart_version_id=#{versionId}")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    String findContent(@Param("appId") Long appId,@Param("installationId") Long installationId,@Param("versionId") Long versionId);

    @Insert("""
            insert into bi_chart_version_seal(app_id,installation_id,chart_id,chart_version_id,plan_revision,material_digest,
                portable_content,sealed_by,sealed_at)
            values(#{appId},#{installationId},#{chartId},#{versionId},#{planRevision},#{materialDigest},
                cast(#{content} as jsonb),#{actorId},#{sealedAt})
            """)
    int insertSeal(@Param("appId") Long appId,@Param("installationId") Long installationId,@Param("chartId") Long chartId,
            @Param("versionId") Long versionId,@Param("planRevision") long planRevision,@Param("materialDigest") String materialDigest,
            @Param("content") String content,@Param("actorId") Long actorId,@Param("sealedAt") Instant sealedAt);
    @Select("""
            select id, app_id, chart_id, revision_no,
                status, content_digest, validation_status, validated_digest,
                validation_summary_payload, validated_at, created_by, updated_by_type,
                updated_by, published_by, created_at, updated_at,
                published_at, version_no, dataset_version_id, chart_type,
                top_n
            from bi_chart_version where app_id=#{appId} and id=#{versionId} and (#{status,jdbcType=VARCHAR} is null or status=#{status,jdbcType=VARCHAR})
            """)
    @org.apache.ibatis.annotations.ResultMap("mybatis-plus_BiChartVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    BiChartVersionEntity selectDescriptor(@Param("appId") Long appId, @Param("versionId") Long versionId, @Param("status") String status);

    @Select("""
            <script>
            select * from bi_chart_version where
            <foreach collection='references' item='ref' separator=' or '>(app_id=#{ref.identity.appId} and chart_id=cast(#{ref.identity.resourceKey} as bigint) and id=#{ref.versionId} and version_no=cast(#{ref.contentRevision} as bigint))</foreach>
            </script>
            """)
    @org.apache.ibatis.annotations.ResultMap("mybatis-plus_BiChartVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    java.util.List<BiChartVersionEntity> selectExactBodies(@Param("references") java.util.List<io.saasforge.metadatachange.core.MetadataContentReference> references);
    @Select("""
            <script>
            select id, app_id, chart_id, revision_no,
                status, content_digest, validation_status, validated_digest,
                validation_summary_payload, validated_at, created_by, updated_by_type,
                updated_by, published_by, created_at, updated_at,
                published_at, version_no, dataset_version_id, chart_type,
                top_n
            from bi_chart_version where
            <foreach collection='references' item='ref' separator=' or '>(app_id=#{ref.identity.appId} and chart_id=cast(#{ref.identity.resourceKey} as bigint) and id=#{ref.versionId} and version_no=cast(#{ref.contentRevision} as bigint))</foreach>
            </script>
            """)
    @org.apache.ibatis.annotations.ResultMap("mybatis-plus_BiChartVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    java.util.List<BiChartVersionEntity> selectExactDescriptors(@Param("references") java.util.List<io.saasforge.metadatachange.core.MetadataContentReference> references);
    @Select("""
            <script>
            select id, app_id, chart_id, revision_no,
                status, content_digest, validation_status, validated_digest,
                validation_summary_payload, validated_at, created_by, updated_by_type,
                updated_by, published_by, created_at, updated_at,
                published_at, version_no, dataset_version_id, chart_type,
                top_n
            from bi_chart_version where app_id=#{appId} and id in
            <foreach collection='versionIds' item='versionId' open='(' close=')' separator=','>#{versionId}</foreach>
            </script>
            """)
    @org.apache.ibatis.annotations.ResultMap("mybatis-plus_BiChartVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    java.util.List<BiChartVersionEntity> selectDescriptors(@Param("appId") Long appId, @Param("versionIds") java.util.List<Long> versionIds);

    @Override
    @org.apache.ibatis.annotations.Select("""
            <script>
            select <choose><when test="ew != null and ew.sqlSelect != null">${ew.sqlSelect}</when><otherwise>*</otherwise></choose>
            from bi_chart_version
            <if test="ew != null">${ew.customSqlSegment}</if>
            </script>
            """)
    @org.apache.ibatis.annotations.ResultMap("mybatis-plus_BiChartVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    java.util.List<BiChartVersionEntity> selectLiveList(
            @org.apache.ibatis.annotations.Param("ew") com.baomidou.mybatisplus.core.conditions.Wrapper<BiChartVersionEntity> query);
}

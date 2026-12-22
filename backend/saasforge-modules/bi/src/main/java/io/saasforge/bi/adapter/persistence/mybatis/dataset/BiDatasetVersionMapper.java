package io.saasforge.bi.adapter.persistence.mybatis.dataset;

import io.saasforge.bi.adapter.persistence.mapper.BiLiveMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;

public interface BiDatasetVersionMapper extends BiLiveMapper<BiDatasetVersionEntity> {
    @Select("""
            select dataset_version_id from bi_dataset_version_seal where app_id = #{appId} and dataset_id = #{resourceId}
                and installation_id = #{installationId} and plan_revision = #{planRevision} and material_digest = #{materialDigest}
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    Long findPreparedVersionId(@Param("appId") Long appId,@Param("resourceId") Long resourceId,
            @Param("installationId") Long installationId,@Param("planRevision") long planRevision,@Param("materialDigest") String materialDigest);


    @Select("""
            select coalesce(max(revision_no), 0) + 1
            from bi_dataset_version
            where app_id = #{appId} and dataset_id = #{datasetId}
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    int nextRevisionNo(@Param("appId") Long appId, @Param("datasetId") Long datasetId);

    @Select("""
            select count(*)
            from bi_dataset_version_seal
            where app_id = #{appId}
              and installation_id = #{installationId}
              and dataset_version_id = #{versionId}
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    long countSeal(
            @Param("appId") Long appId,
            @Param("installationId") Long installationId,
            @Param("versionId") Long versionId
    );

    @Select("""
            select portable_content::text from bi_dataset_version_seal
            where app_id = #{appId} and installation_id = #{installationId} and dataset_version_id = #{versionId}
            """)
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    String findInstalledContent(@Param("appId") Long appId, @Param("installationId") Long installationId,
            @Param("versionId") Long versionId);

    @Insert("""
            insert into bi_dataset_version_seal (
                app_id, installation_id, dataset_id, dataset_version_id,
                sealed_by, sealed_at, plan_revision, material_digest, portable_content
            ) values (
                #{appId}, #{installationId}, #{datasetId}, #{versionId},
                #{actorId}, #{sealedAt}, #{planRevision}, #{materialDigest}, cast(#{portableContent} as jsonb)
            )
            """)
    void insertSeal(
            @Param("appId") Long appId,
            @Param("installationId") Long installationId,
            @Param("datasetId") Long datasetId,
            @Param("versionId") Long versionId,
            @Param("actorId") Long actorId,
            @Param("sealedAt") Instant sealedAt,
            @Param("planRevision") long planRevision, @Param("materialDigest") String materialDigest,
            @Param("portableContent") String portableContent
    );
    @Select("""
            select id, app_id, dataset_id, revision_no,
                status, content_digest, validation_status, validated_digest,
                validation_summary_payload, validated_at, created_by, updated_by_type,
                updated_by, published_by, created_at, updated_at,
                published_at, version_no, exchange_query_id, exchange_query_version_id,
                exchange_query_digest, exchange_data_source_id, exchange_data_source_version_id, exchange_data_source_digest,
                data_scope_resource_code, data_scope_enforcement, query_security_scope_contract_digest, max_rows,
                query_timeout_seconds, cache_ttl_seconds
            from bi_dataset_version where app_id=#{appId} and id=#{versionId} and (#{status,jdbcType=VARCHAR} is null or status=#{status,jdbcType=VARCHAR})
            """)
    @org.apache.ibatis.annotations.ResultMap("mybatis-plus_BiDatasetVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    BiDatasetVersionEntity selectDescriptor(@Param("appId") Long appId, @Param("versionId") Long versionId, @Param("status") String status);

    @Select("""
            <script>
            select * from bi_dataset_version where
            <foreach collection='references' item='ref' separator=' or '>(app_id=#{ref.identity.appId} and dataset_id=cast(#{ref.identity.resourceKey} as bigint) and id=#{ref.versionId} and version_no=cast(#{ref.contentRevision} as bigint))</foreach>
            </script>
            """)
    @org.apache.ibatis.annotations.ResultMap("mybatis-plus_BiDatasetVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    java.util.List<BiDatasetVersionEntity> selectExactBodies(@Param("references") java.util.List<io.saasforge.metadatachange.core.MetadataContentReference> references);
    @Select("""
            <script>
            select id, app_id, dataset_id, revision_no,
                status, content_digest, validation_status, validated_digest,
                validation_summary_payload, validated_at, created_by, updated_by_type,
                updated_by, published_by, created_at, updated_at,
                published_at, version_no, exchange_query_id, exchange_query_version_id,
                exchange_query_digest, exchange_data_source_id, exchange_data_source_version_id, exchange_data_source_digest,
                data_scope_resource_code, data_scope_enforcement, query_security_scope_contract_digest, max_rows,
                query_timeout_seconds, cache_ttl_seconds
            from bi_dataset_version where app_id=#{appId} and id in
            <foreach collection='versionIds' item='versionId' open='(' close=')' separator=','>#{versionId}</foreach>
            </script>
            """)
    @org.apache.ibatis.annotations.ResultMap("mybatis-plus_BiDatasetVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    java.util.List<BiDatasetVersionEntity> selectDescriptors(@Param("appId") Long appId, @Param("versionIds") java.util.List<Long> versionIds);

    @Override
    @org.apache.ibatis.annotations.Select("""
            <script>
            select <choose><when test="ew != null and ew.sqlSelect != null">${ew.sqlSelect}</when><otherwise>*</otherwise></choose>
            from bi_dataset_version
            <if test="ew != null">${ew.customSqlSegment}</if>
            </script>
            """)
    @org.apache.ibatis.annotations.ResultMap("mybatis-plus_BiDatasetVersionEntity")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    java.util.List<BiDatasetVersionEntity> selectLiveList(
            @org.apache.ibatis.annotations.Param("ew") com.baomidou.mybatisplus.core.conditions.Wrapper<BiDatasetVersionEntity> query);
}

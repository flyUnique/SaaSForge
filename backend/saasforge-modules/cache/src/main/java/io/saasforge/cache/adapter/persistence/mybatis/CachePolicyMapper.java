package io.saasforge.cache.adapter.persistence.mybatis;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import java.util.List;

public interface CachePolicyMapper {
    @Insert("insert into cache_policy(id, metadata_scope, app_id, scene_code, mode, local_ttl_ms, redis_ttl_ms, negative_ttl_ms, maximum_entries, maximum_weight_bytes, maximum_entry_bytes, allow_source_fallback, version_no, created_by, created_at, updated_by, updated_at) values(#{e.id}, #{e.metadataScope}, #{e.appId}, #{e.sceneCode}, #{e.mode}, #{e.localTtlMs}, #{e.redisTtlMs}, #{e.negativeTtlMs}, #{e.maximumEntries}, #{e.maximumWeightBytes}, #{e.maximumEntryBytes}, #{e.allowSourceFallback}, #{e.versionNo}, #{e.createdBy}, #{e.createdAt}, #{e.updatedBy}, #{e.updatedAt})")
    void insert(@Param("e") CachePolicyEntity entity);
    @Update("update cache_policy set mode=#{e.mode}, local_ttl_ms=#{e.localTtlMs}, redis_ttl_ms=#{e.redisTtlMs}, negative_ttl_ms=#{e.negativeTtlMs}, maximum_entries=#{e.maximumEntries}, maximum_weight_bytes=#{e.maximumWeightBytes}, maximum_entry_bytes=#{e.maximumEntryBytes}, allow_source_fallback=#{e.allowSourceFallback}, version_no=#{e.versionNo}, updated_by=#{e.updatedBy}, updated_at=#{e.updatedAt} where id=#{e.id} and metadata_scope=#{e.metadataScope} and ((metadata_scope='APP' and app_id=#{e.appId}) or (metadata_scope='GLOBAL' and app_id is null)) and version_no=#{expected}")
    int update(@Param("e") CachePolicyEntity entity, @Param("expected") long expected);
    @Delete("delete from cache_policy where id=#{e.id} and metadata_scope=#{e.metadataScope} and ((metadata_scope='APP' and app_id=#{e.appId}) or (metadata_scope='GLOBAL' and app_id is null)) and version_no=#{expected}")
    int delete(@Param("e") CachePolicyEntity entity, @Param("expected") long expected);
    @Select("select id, metadata_scope, app_id, scene_code, mode, local_ttl_ms, redis_ttl_ms, negative_ttl_ms, maximum_entries, maximum_weight_bytes, maximum_entry_bytes, allow_source_fallback, version_no, created_by, created_at, updated_by, updated_at from cache_policy where metadata_scope='APP' and app_id=#{appId} and scene_code=#{scene}")
    CachePolicyEntity findApp(@Param("appId") Long appId, @Param("scene") String scene);
    @Select("select id, metadata_scope, app_id, scene_code, mode, local_ttl_ms, redis_ttl_ms, negative_ttl_ms, maximum_entries, maximum_weight_bytes, maximum_entry_bytes, allow_source_fallback, version_no, created_by, created_at, updated_by, updated_at from cache_policy where metadata_scope='APP' and app_id=#{appId} order by scene_code")
    List<CachePolicyEntity> listApp(@Param("appId") Long appId);
    @Select("select id, metadata_scope, app_id, scene_code, mode, local_ttl_ms, redis_ttl_ms, negative_ttl_ms, maximum_entries, maximum_weight_bytes, maximum_entry_bytes, allow_source_fallback, version_no, created_by, created_at, updated_by, updated_at from cache_policy where metadata_scope='GLOBAL' and app_id is null and scene_code=#{scene}")
    CachePolicyEntity findGlobal(@Param("scene") String scene);
    @Select("select id, metadata_scope, app_id, scene_code, mode, local_ttl_ms, redis_ttl_ms, negative_ttl_ms, maximum_entries, maximum_weight_bytes, maximum_entry_bytes, allow_source_fallback, version_no, created_by, created_at, updated_by, updated_at from cache_policy where metadata_scope='GLOBAL' and app_id is null order by scene_code")
    List<CachePolicyEntity> listGlobal();
    @Select("select id, metadata_scope, app_id, scene_code, mode, local_ttl_ms, redis_ttl_ms, negative_ttl_ms, maximum_entries, maximum_weight_bytes, maximum_entry_bytes, allow_source_fallback, version_no, created_by, created_at, updated_by, updated_at from cache_policy order by id limit #{limit}")
    List<CachePolicyEntity> scanPlatformPolicies(@Param("limit") int limit);
}

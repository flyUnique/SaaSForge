package io.saasforge.cache.adapter.persistence.mybatis;

import io.saasforge.cache.core.CachePolicyScope;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import java.time.Instant;
import java.util.List;

public interface CachePolicyScopeRevisionMapper {
    @Insert("insert into cache_policy_scope_revision(id, metadata_scope, app_id, revision) values(#{id}, #{s.scope}, #{s.appId}, 0) on conflict do nothing")
    void ensure(@Param("id") Long id, @Param("s") CachePolicyScope scope);
    @Select("select revision from cache_policy_scope_revision where metadata_scope=#{s.scope} and ((metadata_scope='APP' and app_id=#{s.appId}) or (metadata_scope='GLOBAL' and app_id is null)) for update")
    long lock(@Param("s") CachePolicyScope scope);
    @Update("update cache_policy_scope_revision set revision=revision+1, metadata_revision_id=#{metadataId}, changed_at=#{at} where metadata_scope=#{s.scope} and ((metadata_scope='APP' and app_id=#{s.appId}) or (metadata_scope='GLOBAL' and app_id is null)) and revision=#{expected}")
    int advance(@Param("s") CachePolicyScope scope, @Param("expected") long expected, @Param("metadataId") Long metadataId, @Param("at") Instant at);
    @Select("select metadata_scope, app_id, revision from cache_policy_scope_revision order by id limit #{limit}")
    List<CachePolicyScopeRevisionEntity> scanPlatformRevisions(@Param("limit") int limit);
}

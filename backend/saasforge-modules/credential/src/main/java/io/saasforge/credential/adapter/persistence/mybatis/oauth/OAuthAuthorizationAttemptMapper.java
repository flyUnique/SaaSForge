package io.saasforge.credential.adapter.persistence.mybatis.oauth;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface OAuthAuthorizationAttemptMapper extends BaseMapper<OAuthAuthorizationAttemptEntity> {
    @Select("SELECT pg_advisory_xact_lock(hashtextextended('credential-oauth-session:' || cast(#{appId} as text) || ':' || cast(#{tenantId} as text) || ':' || cast(#{sessionId} as text),0))::text")
    String lockInitiatingSession(@Param("appId") Long appId, @Param("tenantId") Long tenantId, @Param("sessionId") Long sessionId);
}

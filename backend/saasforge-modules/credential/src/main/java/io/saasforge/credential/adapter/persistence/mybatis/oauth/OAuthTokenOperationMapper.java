package io.saasforge.credential.adapter.persistence.mybatis.oauth;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface OAuthTokenOperationMapper extends BaseMapper<OAuthTokenOperationEntity> {
    @org.apache.ibatis.annotations.Select("""
        SELECT COALESCE((SELECT generation FROM oauth_token_operation
            WHERE app_id=#{appId} AND tenant_id=#{tenantId} AND credential_id=#{credentialId} AND cache_key=#{cacheKey}
            ORDER BY generation DESC LIMIT 1),0) AS maximum_generation,
            (SELECT count(*) FROM (SELECT id FROM oauth_token_operation
                WHERE app_id=#{appId} AND tenant_id=#{tenantId} AND credential_id=#{credentialId} AND cache_key=#{cacheKey}
                    AND created_at>#{since} ORDER BY created_at DESC LIMIT 3) recent) AS recent_attempts,
            EXISTS(SELECT 1 FROM oauth_token_operation
                WHERE app_id=#{appId} AND tenant_id=#{tenantId} AND credential_id=#{credentialId} AND cache_key=#{cacheKey}
                    AND error_code IN ('OAUTH_INVALID_REQUEST','OAUTH_INVALID_CLIENT','OAUTH_UNAUTHORIZED_CLIENT',
                        'OAUTH_UNSUPPORTED_GRANT_TYPE','OAUTH_INVALID_SCOPE','OAUTH_INVALID_TARGET',
                        'OAUTH_TOKEN_EXPIRY_REQUIRED','OAUTH_TOKEN_SCOPE_INSUFFICIENT') LIMIT 1) AS configuration_failure
        """)
    io.saasforge.credential.port.oauth.OAuthRepository.AcquisitionHistory acquisitionHistory(
            @org.apache.ibatis.annotations.Param("appId") Long appId,
            @org.apache.ibatis.annotations.Param("tenantId") Long tenantId,
            @org.apache.ibatis.annotations.Param("credentialId") Long credentialId,
            @org.apache.ibatis.annotations.Param("cacheKey") String cacheKey,
            @org.apache.ibatis.annotations.Param("since") java.time.Instant since);

}

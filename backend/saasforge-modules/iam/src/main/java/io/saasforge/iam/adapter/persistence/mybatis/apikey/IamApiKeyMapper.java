package io.saasforge.iam.adapter.persistence.mybatis.apikey;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.iam.core.apikey.IamApiKey;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface IamApiKeyMapper extends BaseMapper<IamApiKeyEntity> {

    @Update("""
            update sys_api_key set
                last_used_ip = case when last_used_at is null or last_used_at <= #{key.lastUsedAt}
                    then #{key.lastUsedIp} else last_used_ip end,
                last_used_at = greatest(last_used_at, #{key.lastUsedAt}),
                failure_count = 0,
                updated_at = greatest(updated_at, #{key.lastUsedAt})
            where id = #{key.apiKeyId} and app_id = #{key.appId} and tenant_id = #{key.tenantId}
                and key_hash = #{key.keyHash} and status = 'ACTIVE'
                and (expires_at is null or expires_at > #{key.lastUsedAt})
            """)
    int recordSuccessfulUse(@Param("key") IamApiKey key);

    @Update("""
            update sys_api_key set
                last_failed_at = greatest(last_failed_at, #{key.lastFailedAt}),
                risk_level = case when last_risk_at is null or last_risk_at <= #{key.lastFailedAt}
                    then #{key.riskLevel} else risk_level end,
                risk_summary = case when last_risk_at is null or last_risk_at <= #{key.lastFailedAt}
                    then #{key.riskSummary} else risk_summary end,
                last_risk_at = greatest(last_risk_at, #{key.lastFailedAt}),
                failure_count = failure_count + 1,
                updated_at = greatest(updated_at, #{key.lastFailedAt})
            where id = #{key.apiKeyId} and app_id = #{key.appId} and tenant_id = #{key.tenantId}
                and key_hash = #{key.keyHash}
            """)
    int recordFailedUse(@Param("key") IamApiKey key);

    @Update("""
            update sys_api_key set status = 'EXPIRED', updated_at = greatest(updated_at, #{key.updatedAt})
            where id = #{key.apiKeyId} and app_id = #{key.appId} and tenant_id = #{key.tenantId}
                and key_hash = #{key.keyHash} and status = 'ACTIVE'
                and expires_at is not null and expires_at <= #{key.updatedAt}
            """)
    int markExpired(@Param("key") IamApiKey key);
}

package io.saasforge.esign.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface EsignFlowMapper extends BaseMapper<EsignFlowEntity> {

    @Insert("""
            insert into esign_flow (
                id, tenant_id, source_app_id, provider, flow_no, biz_type, biz_id, source_file_code,
                signed_file_code, status, sign_mode, idempotency_key, provider_flow_id, provider_file_id,
                last_callback_payload, expires_at,
                completed_at, rejected_at, cancelled_at, archived_at, last_error, version_no, created_at, updated_at
            ) values (
                #{id}, #{tenantId}, #{sourceAppId}, #{provider}, #{flowNo}, #{bizType}, #{bizId}, #{sourceFileCode},
                #{signedFileCode}, #{status}, #{signMode}, #{idempotencyKey}, #{providerFlowId}, #{providerFileId},
                #{lastCallbackPayload,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                #{expiresAt}, #{completedAt}, #{rejectedAt}, #{cancelledAt}, #{archivedAt}, #{lastError}, #{versionNo},
                #{createdAt}, #{updatedAt}
            ) on conflict (tenant_id, idempotency_key) do nothing
            """)
    int insertIfAbsent(EsignFlowEntity entity);
}

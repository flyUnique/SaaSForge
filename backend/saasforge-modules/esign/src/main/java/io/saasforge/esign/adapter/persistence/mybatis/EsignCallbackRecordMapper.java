package io.saasforge.esign.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface EsignCallbackRecordMapper extends BaseMapper<EsignCallbackRecordEntity> {

    @Insert("""
            insert into esign_callback_record (
                id, tenant_id, provider, provider_event_id, event_type, provider_flow_id, flow_id, payload_digest,
                payload_snapshot, processed_result, received_at, processed_at, last_error, version_no, created_at, updated_at
            ) values (
                #{id}, #{tenantId}, #{provider}, #{providerEventId}, #{eventType}, #{providerFlowId}, #{flowId},
                #{payloadDigest}, #{payloadSnapshot,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                #{processedResult}, #{receivedAt}, #{processedAt}, #{lastError}, #{versionNo}, #{createdAt}, #{updatedAt}
            ) on conflict (provider, provider_event_id) do nothing
            """)
    int insertIfAbsent(EsignCallbackRecordEntity entity);
}

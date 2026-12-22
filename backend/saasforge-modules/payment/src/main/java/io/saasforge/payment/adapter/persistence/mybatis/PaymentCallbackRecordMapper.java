package io.saasforge.payment.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface PaymentCallbackRecordMapper extends BaseMapper<PaymentCallbackRecordEntity> {

    @Insert("""
            insert into payment_callback_record (
                id, tenant_id, payment_id, attempt_id, channel, provider_event_id,
                payload_fingerprint_sha256, processing_result, version_no, created_at, updated_at
            ) values (
                #{id}, #{tenantId}, #{paymentId}, #{attemptId}, #{channel}, #{providerEventId},
                #{payloadFingerprintSha256}, #{processingResult}, #{versionNo}, #{createdAt}, #{updatedAt}
            ) on conflict (channel, provider_event_id) do nothing
            """)
    int insertIfAbsent(PaymentCallbackRecordEntity entity);
}

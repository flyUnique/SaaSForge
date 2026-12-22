package io.saasforge.payment.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface PaymentMapper extends BaseMapper<PaymentEntity> {

    @Insert("""
            insert into payment (
                id, payment_no, tenant_id, source_app_id, biz_type, biz_id, amount, currency, status,
                expires_at, idempotency_key, succeeded_at, version_no, created_at, updated_at
            ) values (
                #{id}, #{paymentNo}, #{tenantId}, #{sourceAppId}, #{bizType}, #{bizId}, #{amount}, #{currency}, #{status},
                #{expiresAt}, #{idempotencyKey}, #{succeededAt}, #{versionNo}, #{createdAt}, #{updatedAt}
            ) on conflict (tenant_id, source_app_id, idempotency_key) do nothing
            """)
    int insertIfAbsent(PaymentEntity entity);
}

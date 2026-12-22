package io.saasforge.payment.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.payment.domain.PaymentCallbackRecord;
import io.saasforge.payment.domain.PaymentChannel;
import io.saasforge.payment.port.PaymentOptimisticLockException;
import io.saasforge.payment.port.PaymentCallbackRecordRepository;
import org.springframework.dao.DuplicateKeyException;

import java.util.Objects;

public final class MybatisPlusPaymentCallbackRecordRepository implements PaymentCallbackRecordRepository {

    private final PaymentCallbackRecordMapper mapper;
    private final PaymentEntityConverter converter;

    public MybatisPlusPaymentCallbackRecordRepository(PaymentCallbackRecordMapper mapper) {
        this(mapper, new PaymentEntityConverter());
    }

    public MybatisPlusPaymentCallbackRecordRepository(
            PaymentCallbackRecordMapper mapper,
            PaymentEntityConverter converter
    ) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void save(PaymentCallbackRecord callbackRecord) {
        PaymentCallbackRecordEntity entity = converter.toEntity(
                Objects.requireNonNull(callbackRecord, "callbackRecord must not be null")
        );
        if (mapper.selectOne(scope(callbackRecord.tenantId(), callbackRecord.id())) != null) {
            throw new PaymentOptimisticLockException("payment callback record", null);
        }
        try {
            mapper.insert(entity);
        } catch (DuplicateKeyException exception) {
            throw new PaymentOptimisticLockException("payment callback record", exception);
        }
    }

    @Override
    public boolean insertIfAbsent(PaymentCallbackRecord callbackRecord) {
        PaymentCallbackRecordEntity entity = converter.toEntity(
                Objects.requireNonNull(callbackRecord, "callbackRecord must not be null")
        );
        return mapper.insertIfAbsent(entity) == 1;
    }

    @Override
    public boolean existsByProviderEventId(Long tenantId, PaymentChannel channel, String providerEventId) {
        Long count = mapper.selectCount(Wrappers.lambdaQuery(PaymentCallbackRecordEntity.class)
                .eq(PaymentCallbackRecordEntity::getTenantId, requireTenantId(tenantId))
                .eq(PaymentCallbackRecordEntity::getChannel, Objects.requireNonNull(channel, "channel must not be null").name())
                .eq(PaymentCallbackRecordEntity::getProviderEventId, requireText(providerEventId, "providerEventId")));
        return count != null && count > 0;
    }

    private static LambdaQueryWrapper<PaymentCallbackRecordEntity> scope(
            Long tenantId,
            Long callbackRecordId
    ) {
        return Wrappers.lambdaQuery(PaymentCallbackRecordEntity.class)
                .eq(PaymentCallbackRecordEntity::getTenantId, requireTenantId(tenantId))
                .eq(PaymentCallbackRecordEntity::getId, requireId(callbackRecordId));
    }

    private static Long requireTenantId(Long tenantId) {
        return Objects.requireNonNull(tenantId, "tenantId must not be null");
    }

    private static Long requireId(Long callbackRecordId) {
        return Objects.requireNonNull(callbackRecordId, "callbackRecordId must not be null");
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}

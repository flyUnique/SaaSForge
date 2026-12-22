package io.saasforge.payment.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.payment.domain.PaymentAttempt;
import io.saasforge.payment.domain.PaymentChannel;
import io.saasforge.payment.port.PaymentOptimisticLockException;
import io.saasforge.payment.port.PaymentAttemptRepository;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisPlusPaymentAttemptRepository implements PaymentAttemptRepository {

    private final PaymentAttemptMapper mapper;
    private final PaymentEntityConverter converter;

    public MybatisPlusPaymentAttemptRepository(PaymentAttemptMapper mapper) {
        this(mapper, new PaymentEntityConverter());
    }

    public MybatisPlusPaymentAttemptRepository(PaymentAttemptMapper mapper, PaymentEntityConverter converter) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void save(PaymentAttempt attempt) {
        PaymentAttemptEntity entity = converter.toEntity(Objects.requireNonNull(attempt, "attempt must not be null"));
        if (mapper.selectOne(scope(attempt.tenantId(), attempt.id())) == null) {
            mapper.insert(entity);
            return;
        }
        int updated = mapper.update(entity, scope(attempt.tenantId(), attempt.id())
                .eq(PaymentAttemptEntity::getVersionNo, attempt.versionNo()));
        if (updated != 1) {
            throw new PaymentOptimisticLockException("payment attempt", null);
        }
    }

    @Override
    public Optional<PaymentAttempt> findById(Long tenantId, Long attemptId) {
        return findOne(Wrappers.lambdaQuery(PaymentAttemptEntity.class)
                .eq(PaymentAttemptEntity::getTenantId, requireTenantId(tenantId))
                .eq(PaymentAttemptEntity::getId, requireId(attemptId, "attemptId")));
    }

    @Override
    public List<PaymentAttempt> findByPaymentId(Long tenantId, Long paymentId) {
        return mapper.selectList(Wrappers.lambdaQuery(PaymentAttemptEntity.class)
                        .eq(PaymentAttemptEntity::getTenantId, requireTenantId(tenantId))
                        .eq(PaymentAttemptEntity::getPaymentId, requireId(paymentId, "paymentId"))
                        .orderByAsc(PaymentAttemptEntity::getCreatedAt))
                .stream()
                .map(converter::toDomain)
                .toList();
    }

    @Override
    public Optional<PaymentAttempt> findByMerchantTradeNo(PaymentChannel channel, String merchantTradeNo) {
        return findOne(Wrappers.lambdaQuery(PaymentAttemptEntity.class)
                .eq(PaymentAttemptEntity::getChannel, Objects.requireNonNull(channel, "channel must not be null").name())
                .eq(PaymentAttemptEntity::getMerchantTradeNo, requireText(merchantTradeNo, "merchantTradeNo")));
    }

    private Optional<PaymentAttempt> findOne(
            com.baomidou.mybatisplus.core.conditions.Wrapper<PaymentAttemptEntity> query
    ) {
        return Optional.ofNullable(mapper.selectOne(query)).map(converter::toDomain);
    }

    private static LambdaQueryWrapper<PaymentAttemptEntity> scope(Long tenantId, Long attemptId) {
        return Wrappers.lambdaQuery(PaymentAttemptEntity.class)
                .eq(PaymentAttemptEntity::getTenantId, requireTenantId(tenantId))
                .eq(PaymentAttemptEntity::getId, requireId(attemptId, "attemptId"));
    }

    private static Long requireTenantId(Long tenantId) {
        return Objects.requireNonNull(tenantId, "tenantId must not be null");
    }

    private static Long requireId(Long value, String fieldName) {
        return Objects.requireNonNull(value, fieldName + " must not be null");
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}

package io.saasforge.payment.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.payment.domain.Payment;
import io.saasforge.payment.domain.PaymentStatus;
import io.saasforge.payment.port.PaymentOptimisticLockException;
import io.saasforge.payment.port.PaymentRepository;

import java.util.Objects;
import java.util.Optional;

public final class MybatisPlusPaymentRepository implements PaymentRepository {

    private final PaymentMapper mapper;
    private final PaymentEntityConverter converter;

    public MybatisPlusPaymentRepository(PaymentMapper mapper) {
        this(mapper, new PaymentEntityConverter());
    }

    public MybatisPlusPaymentRepository(PaymentMapper mapper, PaymentEntityConverter converter) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void save(Payment payment) {
        PaymentEntity entity = converter.toEntity(Objects.requireNonNull(payment, "payment must not be null"));
        if (mapper.selectOne(scope(payment.tenantId(), payment.id())) == null) {
            mapper.insert(entity);
            return;
        }
        int updated = mapper.update(entity, scope(payment.tenantId(), payment.id())
                .eq(PaymentEntity::getVersionNo, payment.versionNo()));
        if (updated != 1) {
            throw new PaymentOptimisticLockException("payment", null);
        }
    }

    @Override
    public boolean insertIfAbsent(Payment payment) {
        PaymentEntity entity = converter.toEntity(Objects.requireNonNull(payment, "payment must not be null"));
        return mapper.insertIfAbsent(entity) == 1;
    }

    @Override
    public Optional<Payment> findById(Long tenantId, Long paymentId) {
        return findOne(Wrappers.lambdaQuery(PaymentEntity.class)
                .eq(PaymentEntity::getTenantId, requireTenantId(tenantId))
                .eq(PaymentEntity::getId, requireId(paymentId, "paymentId")));
    }

    @Override
    public Optional<Payment> findByIdForUpdate(Long tenantId, Long paymentId) {
        return findOne(scope(tenantId, paymentId).last("for update"));
    }

    @Override
    public Optional<Payment> findByIdempotencyKey(Long tenantId, Long sourceAppId, String idempotencyKey) {
        return findOne(Wrappers.lambdaQuery(PaymentEntity.class)
                .eq(PaymentEntity::getTenantId, requireTenantId(tenantId))
                .eq(PaymentEntity::getSourceAppId, requireSourceAppId(sourceAppId))
                .eq(PaymentEntity::getIdempotencyKey, requireText(idempotencyKey, "idempotencyKey")));
    }

    @Override
    public Optional<Payment> findSucceededByBizRef(Long tenantId, Long sourceAppId, String bizType, String bizId) {
        return findOne(Wrappers.lambdaQuery(PaymentEntity.class)
                .eq(PaymentEntity::getTenantId, requireTenantId(tenantId))
                .eq(PaymentEntity::getSourceAppId, requireSourceAppId(sourceAppId))
                .eq(PaymentEntity::getBizType, requireText(bizType, "bizType"))
                .eq(PaymentEntity::getBizId, requireText(bizId, "bizId"))
                .eq(PaymentEntity::getStatus, PaymentStatus.SUCCEEDED.name())
                .orderByDesc(PaymentEntity::getSucceededAt)
                .orderByDesc(PaymentEntity::getId)
                .last("limit 1"));
    }

    private Optional<Payment> findOne(com.baomidou.mybatisplus.core.conditions.Wrapper<PaymentEntity> query) {
        return Optional.ofNullable(mapper.selectOne(query)).map(converter::toDomain);
    }

    private static LambdaQueryWrapper<PaymentEntity> scope(Long tenantId, Long paymentId) {
        return Wrappers.lambdaQuery(PaymentEntity.class)
                .eq(PaymentEntity::getTenantId, requireTenantId(tenantId))
                .eq(PaymentEntity::getId, requireId(paymentId, "paymentId"));
    }

    private static Long requireTenantId(Long tenantId) {
        return Objects.requireNonNull(tenantId, "tenantId must not be null");
    }

    private static Long requireSourceAppId(Long sourceAppId) {
        Long required = Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        if (required <= 0) {
            throw new IllegalArgumentException("sourceAppId must be positive");
        }
        return required;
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

package io.saasforge.payment.port;

import io.saasforge.payment.domain.Payment;

import java.util.Optional;

public interface PaymentRepository {

    void save(Payment payment);

    boolean insertIfAbsent(Payment payment);

    Optional<Payment> findById(Long tenantId, Long paymentId);

    /** Locks and rereads the payment in the caller's confirmation transaction. */
    Optional<Payment> findByIdForUpdate(Long tenantId, Long paymentId);

    Optional<Payment> findByIdempotencyKey(Long tenantId, Long sourceAppId, String idempotencyKey);

    Optional<Payment> findSucceededByBizRef(Long tenantId, Long sourceAppId, String bizType, String bizId);
}

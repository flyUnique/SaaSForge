package io.saasforge.payment.port;

import io.saasforge.payment.domain.PaymentAttempt;
import io.saasforge.payment.domain.PaymentChannel;

import java.util.List;
import java.util.Optional;

public interface PaymentAttemptRepository {

    void save(PaymentAttempt attempt);

    Optional<PaymentAttempt> findById(Long tenantId, Long attemptId);

    List<PaymentAttempt> findByPaymentId(Long tenantId, Long paymentId);

    /**
     * This lookup is only permitted after a channel notification has been verified. Its globally
     * unique merchant trade number establishes the tenant from the returned attempt.
     */
    Optional<PaymentAttempt> findByMerchantTradeNo(PaymentChannel channel, String merchantTradeNo);
}

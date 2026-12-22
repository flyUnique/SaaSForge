package io.saasforge.payment.port;

import io.saasforge.payment.domain.PaymentCallbackRecord;
import io.saasforge.payment.domain.PaymentChannel;

public interface PaymentCallbackRecordRepository {

    void save(PaymentCallbackRecord callbackRecord);

    boolean insertIfAbsent(PaymentCallbackRecord callbackRecord);

    boolean existsByProviderEventId(Long tenantId, PaymentChannel channel, String providerEventId);
}

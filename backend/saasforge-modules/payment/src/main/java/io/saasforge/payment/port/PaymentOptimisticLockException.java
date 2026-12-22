package io.saasforge.payment.port;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public final class PaymentOptimisticLockException extends ApplicationException {

    public PaymentOptimisticLockException(String aggregateType, Throwable cause) {
        super(
                ErrorType.CONFLICT,
                "PAYMENT_OPTIMISTIC_LOCK_CONFLICT",
                aggregateType + " was modified concurrently",
                cause
        );
    }
}

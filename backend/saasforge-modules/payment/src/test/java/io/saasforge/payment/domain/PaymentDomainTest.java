package io.saasforge.payment.domain;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PaymentDomainTest {

    private final Instant now = Instant.parse("2026-07-13T00:00:00Z");

    @Test
    void paymentCanSucceedExactlyOnceAndCannotCloseAfterSuccess() {
        Payment payment = pendingPayment();

        Payment succeeded = payment.markSucceeded(now);

        assertThat(succeeded.status()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThatThrownBy(() -> succeeded.markSucceeded(now.plusSeconds(1)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> succeeded.close(now.plusSeconds(1)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void paymentTransitionRetainsTheCurrentPersistedVersion() {
        Payment payment = pendingPayment();

        assertThat(payment.markSucceeded(now).versionNo()).isZero();
        assertThat(payment.close(now).versionNo()).isZero();
    }

    @Test
    void paymentTransitionRetainsSourceAppId() {
        Payment payment = pendingPayment();

        assertThat(payment.markSucceeded(now).sourceAppId()).isEqualTo(1L);
        assertThat(payment.close(now).sourceAppId()).isEqualTo(1L);
    }

    @Test
    void failedAttemptDoesNotClosePaymentAndOnlyOneAttemptMaySucceed() {
        assertThat(initiatingAttempt(2001L).awaitingPayment(now).fail("WECHAT_NETWORK", now).status())
                .isEqualTo(PaymentAttemptStatus.FAILED);
        assertThat(initiatingAttempt(2002L).awaitingPayment(now).succeed("4200000001", now).status())
                .isEqualTo(PaymentAttemptStatus.SUCCEEDED);
    }

    @Test
    void paymentAttemptTransitionsRetainTheCurrentPersistedVersion() {
        PaymentAttempt attempt = initiatingAttempt(2001L);

        assertThat(attempt.awaitingPayment(now).versionNo()).isZero();
        assertThat(attempt.waitingManualConfirmation(now).versionNo()).isZero();
        assertThat(attempt.succeed("4200000001", now).versionNo()).isZero();
        assertThat(attempt.fail("WECHAT_NETWORK", now).versionNo()).isZero();
        assertThat(attempt.close(now).versionNo()).isZero();
    }

    @Test
    void failedStartAttemptCanBeRetriedWithoutChangingItsMerchantTradeNumber() {
        PaymentAttempt failed = initiatingAttempt(2001L).fail("PAYMENT_CHANNEL_START_FAILED", now);

        PaymentAttempt retried = failed.retry(now.plusSeconds(60));

        assertThat(retried.id()).isEqualTo(failed.id());
        assertThat(retried.merchantTradeNo()).isEqualTo(failed.merchantTradeNo());
        assertThat(retried.status()).isEqualTo(PaymentAttemptStatus.INITIATING);
        assertThat(retried.failureCode()).isNull();
        assertThat(retried.succeededAt()).isNull();
        assertThat(retried.closedAt()).isNull();
    }

    @Test
    void paymentRequiresPositiveAmountWithTwoDecimalPlaces() {
        assertThatIllegalArgumentException().isThrownBy(() -> paymentWithAmount(new BigDecimal("0.00")));
        assertThatIllegalArgumentException().isThrownBy(() -> paymentWithAmount(new BigDecimal("88.5")));
        assertThatIllegalArgumentException().isThrownBy(() -> paymentWithAmount(new BigDecimal("88.500")));
    }

    @Test
    void paymentRequiresPositiveSourceAppId() {
        assertThatNullPointerException().isThrownBy(() -> paymentWithSourceAppId(null));
        assertThatIllegalArgumentException().isThrownBy(() -> paymentWithSourceAppId(0L));
    }

    private Payment pendingPayment() {
        return paymentWithAmount(new BigDecimal("88.50"));
    }

    private Payment paymentWithAmount(BigDecimal amount) {
        return paymentWithSourceAppIdAndAmount(1L, amount);
    }

    private Payment paymentWithSourceAppId(Long sourceAppId) {
        return paymentWithSourceAppIdAndAmount(sourceAppId, new BigDecimal("88.50"));
    }

    private Payment paymentWithSourceAppIdAndAmount(Long sourceAppId, BigDecimal amount) {
        return new Payment(
                1001L,
                "P1001",
                1L,
                sourceAppId,
                "bill",
                "1001",
                amount,
                "CNY",
                PaymentStatus.PENDING,
                now.plusSeconds(900),
                "bill:1001:payment",
                null,
                0L,
                now,
                now
        );
    }

    private PaymentAttempt initiatingAttempt(Long attemptId) {
        return new PaymentAttempt(
                attemptId,
                1L,
                1001L,
                PaymentChannel.WECHAT_JSAPI,
                "wechat-direct",
                "WP" + attemptId,
                null,
                PaymentAttemptStatus.INITIATING,
                null,
                null,
                null,
                0L,
                now,
                now
        );
    }
}

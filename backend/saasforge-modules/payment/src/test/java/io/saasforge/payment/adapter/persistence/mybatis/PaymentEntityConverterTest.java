package io.saasforge.payment.adapter.persistence.mybatis;

import io.saasforge.payment.domain.Payment;
import io.saasforge.payment.domain.PaymentAttempt;
import io.saasforge.payment.domain.PaymentAttemptStatus;
import io.saasforge.payment.domain.PaymentCallbackRecord;
import io.saasforge.payment.domain.PaymentCallbackRecordResult;
import io.saasforge.payment.domain.PaymentChannel;
import io.saasforge.payment.domain.PaymentStatus;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class PaymentEntityConverterTest {

    private final PaymentEntityConverter converter = new PaymentEntityConverter();

    @Test
    void converterUsesLongIdsAndDoesNotContainPayerOrRawCallbackFields() {
        PaymentAttemptEntity entity = converter.toEntity(awaitingWechatAttempt());

        assertThat(entity.getId()).isEqualTo(2001L);
        assertThat(entity.getPaymentId()).isEqualTo(1001L);
        assertThat(PaymentAttemptEntity.class.getDeclaredFields())
                .extracting(Field::getName)
                .doesNotContain("openid", "payerReference", "rawBody", "apiV3Key");
    }

    @Test
    void converterRoundTripsPaymentAttemptAndCallbackEnums() {
        Payment payment = pendingPayment();
        PaymentAttempt attempt = awaitingWechatAttempt();
        PaymentCallbackRecord callbackRecord = acceptedCallbackRecord();

        assertThat(converter.toDomain(converter.toEntity(payment))).isEqualTo(payment);
        assertThat(converter.toEntity(payment).getSourceAppId()).isEqualTo(2L);
        assertThat(converter.toDomain(converter.toEntity(attempt))).isEqualTo(attempt);
        assertThat(converter.toDomain(converter.toEntity(callbackRecord))).isEqualTo(callbackRecord);
    }

    private static Payment pendingPayment() {
        return new Payment(
                1001L,
                "PAY-20260713-001",
                101L,
                2L,
                "ORDER",
                "ORDER-001",
                new BigDecimal("128.00"),
                "HKD",
                PaymentStatus.PENDING,
                Instant.parse("2026-07-13T10:30:00Z"),
                "idem-payment-001",
                null,
                3L,
                Instant.parse("2026-07-13T10:00:00Z"),
                Instant.parse("2026-07-13T10:01:00Z")
        );
    }

    private static PaymentAttempt awaitingWechatAttempt() {
        return new PaymentAttempt(
                2001L,
                101L,
                1001L,
                PaymentChannel.WECHAT_JSAPI,
                "wechat-main",
                "TRADE-20260713-001",
                null,
                PaymentAttemptStatus.AWAITING_PAYMENT,
                null,
                null,
                null,
                2L,
                Instant.parse("2026-07-13T10:00:00Z"),
                Instant.parse("2026-07-13T10:01:00Z")
        );
    }

    private static PaymentCallbackRecord acceptedCallbackRecord() {
        return new PaymentCallbackRecord(
                3001L,
                101L,
                1001L,
                2001L,
                PaymentChannel.WECHAT_JSAPI,
                "WX-EVENT-20260713-001",
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                PaymentCallbackRecordResult.ACCEPTED,
                0L,
                Instant.parse("2026-07-13T10:02:00Z"),
                Instant.parse("2026-07-13T10:02:00Z")
        );
    }
}

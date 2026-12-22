package io.saasforge.payment.port;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PaymentPortContractTest {

    @Test
    void transientPayerAndRawNotificationBodyAreRedactedFromStringRepresentations() {
        PaymentChannelStartRequest startRequest = new PaymentChannelStartRequest(
                1L,
                2L,
                1001L,
                2001L,
                "WP2001",
                new BigDecimal("88.50"),
                "CNY",
                "Payment P1001",
                Instant.parse("2026-07-13T00:15:00Z"),
                "openid-sensitive"
        );
        PaymentNotificationRequest notificationRequest = new PaymentNotificationRequest(
                Map.of("Wechatpay-Signature", "signature-sensitive"),
                "{\"ciphertext\":\"raw-sensitive\"}"
        );

        assertThat(startRequest.toString()).doesNotContain("openid-sensitive");
        assertThat(notificationRequest.toString())
                .doesNotContain("signature-sensitive")
                .doesNotContain("raw-sensitive");
    }
}

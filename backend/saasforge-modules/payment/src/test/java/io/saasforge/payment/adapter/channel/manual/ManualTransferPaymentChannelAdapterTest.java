package io.saasforge.payment.adapter.channel.manual;

import io.saasforge.payment.application.PaymentException;
import io.saasforge.payment.domain.PaymentAttemptStatus;
import io.saasforge.payment.domain.PaymentChannel;
import io.saasforge.payment.port.PaymentChannelCloseRequest;
import io.saasforge.payment.port.PaymentChannelQuery;
import io.saasforge.payment.port.PaymentChannelStartRequest;
import io.saasforge.payment.port.PaymentChannelStartResult;
import io.saasforge.payment.port.PaymentNotificationRequest;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ManualTransferPaymentChannelAdapterTest {

    private final ManualTransferPaymentChannelAdapter adapter = new ManualTransferPaymentChannelAdapter(
            new ManualTransferInstructions("Use the approved finance transfer details.")
    );

    @Test
    void manualTransferWaitsForFinanceConfirmation() {
        PaymentChannelStartResult result = adapter.start(manualStartRequest());

        assertThat(adapter.channel()).isEqualTo(PaymentChannel.MANUAL_TRANSFER);
        assertThat(result.attemptStatus()).isEqualTo(PaymentAttemptStatus.WAITING_MANUAL_CONFIRMATION);
        assertThat(result.launch()).isInstanceOf(ManualTransferInstructions.class);
    }

    @Test
    void closeIsASuccessfulLocalNoOp() {
        assertThatCode(() -> adapter.close(new PaymentChannelCloseRequest(1L, 2L, 1001L, 2001L, "WP2001")))
                .doesNotThrowAnyException();
    }

    @Test
    void queryIsRejectedWithStablePaymentException() {
        assertThatThrownBy(() -> adapter.query(new PaymentChannelQuery(1L, 2L, 1001L, 2001L, "WP2001")))
                .isInstanceOf(PaymentException.class)
                .extracting(error -> ((PaymentException) error).errorCode())
                .isEqualTo("PAYMENT_CHANNEL_OPERATION_UNSUPPORTED");
    }

    @Test
    void notificationVerificationIsRejectedWithStablePaymentException() {
        assertThatThrownBy(() -> adapter.verifyAndParse(new PaymentNotificationRequest(
                Map.of("header", "value"),
                "{}"
        )))
                .isInstanceOf(PaymentException.class)
                .extracting(error -> ((PaymentException) error).errorCode())
                .isEqualTo("PAYMENT_CHANNEL_OPERATION_UNSUPPORTED");
    }

    @Test
    void transferInstructionsAreRedactedFromStringRepresentation() {
        ManualTransferInstructions instructions = new ManualTransferInstructions("bank-account-sensitive");

        assertThat(instructions.toString()).doesNotContain("bank-account-sensitive");
    }

    private static PaymentChannelStartRequest manualStartRequest() {
        return new PaymentChannelStartRequest(
                1L,
                2L,
                1001L,
                2001L,
                "WP2001",
                new BigDecimal("88.50"),
                "CNY",
                "Payment P1001",
                Instant.parse("2026-07-13T00:15:00Z"),
                null
        );
    }
}

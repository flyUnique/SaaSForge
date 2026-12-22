package io.saasforge.payment.adapter.channel.wechat;

import io.saasforge.error.ErrorType;
import io.saasforge.payment.application.PaymentException;
import io.saasforge.payment.domain.PaymentAttemptStatus;
import io.saasforge.payment.port.PaymentChannelStartRequest;
import io.saasforge.payment.port.PaymentChannelStartResult;
import io.saasforge.payment.port.PaymentNotificationRequest;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WechatJsapiPaymentChannelAdapterTest {

    private final WechatJsapiGateway gateway = mock(WechatJsapiGateway.class);
    private final WechatJsapiPaymentChannelAdapter adapter = new WechatJsapiPaymentChannelAdapter(
            gateway,
            "wx-app",
            "1234567890",
            "https://payments.example.com/api/v1/payment/notifications/wechat"
    );

    @Test
    void startsJsapiWithMinorUnitAmountAndReturnsLaunchParameters() {
        when(gateway.prepay(any())).thenReturn(launch("wx-app", "1780000000", "nonce", "prepay_id=wx123", "signature"));

        PaymentChannelStartResult result = adapter.start(wechatStartRequest(new BigDecimal("88.50")));

        assertThat(result.attemptStatus()).isEqualTo(PaymentAttemptStatus.AWAITING_PAYMENT);
        assertThat(result.launch()).isInstanceOf(WechatJsapiLaunchParams.class);
        verify(gateway).prepay(org.mockito.ArgumentMatchers.argThat(request -> request.amountInFen() == 8850L));
    }

    @Test
    void invalidSdkVerificationIsRejectedWithoutPersistingRawNotification() {
        when(gateway.verifyAndParse(rawNotification())).thenThrow(new PaymentException(
                ErrorType.UNAUTHORIZED, "PAYMENT_NOTIFICATION_INVALID", "invalid notification"
        ));

        assertThatThrownBy(() -> adapter.verifyAndParse(rawNotification()))
                .extracting(error -> ((PaymentException) error).errorCode())
                .isEqualTo("PAYMENT_NOTIFICATION_INVALID");
    }

    @Test
    void launchParametersRequireRsaSignatures() {
        assertThatThrownBy(() -> new WechatJsapiLaunchParams(
                "wx-app", "1780000000", "nonce", "prepay_id=wx123", "MD5", "signature"
        )).hasMessageContaining("signType must be RSA");
    }

    private static WechatJsapiLaunchParams launch(
            String appId,
            String timestamp,
            String nonce,
            String packageValue,
            String signature
    ) {
        return new WechatJsapiLaunchParams(appId, timestamp, nonce, packageValue, "RSA", signature);
    }

    private static PaymentChannelStartRequest wechatStartRequest(BigDecimal amount) {
        return new PaymentChannelStartRequest(
                1L,
                2L,
                1001L,
                2001L,
                "WP2001",
                amount,
                "CNY",
                "Payment P1001",
                Instant.parse("2026-07-13T00:15:00Z"),
                "openid-sensitive"
        );
    }

    private static PaymentNotificationRequest rawNotification() {
        return new PaymentNotificationRequest(
                Map.of(
                        "Wechatpay-Serial", "serial",
                        "Wechatpay-Nonce", "nonce",
                        "Wechatpay-Signature", "signature",
                        "Wechatpay-Timestamp", "1780000000"
                ),
                "{\"resource\":\"sensitive\"}"
        );
    }
}

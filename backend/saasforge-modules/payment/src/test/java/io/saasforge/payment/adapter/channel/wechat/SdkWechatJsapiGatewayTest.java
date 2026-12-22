package io.saasforge.payment.adapter.channel.wechat;

import io.saasforge.payment.application.PaymentException;
import io.saasforge.payment.port.PaymentChannelQuery;
import io.saasforge.payment.port.PaymentNotificationRequest;
import io.saasforge.payment.port.VerifiedPaymentNotification;
import com.wechat.pay.java.core.notification.NotificationParser;
import com.wechat.pay.java.core.notification.RequestParam;
import com.wechat.pay.java.service.payments.jsapi.JsapiService;
import com.wechat.pay.java.service.payments.jsapi.JsapiServiceExtension;
import com.wechat.pay.java.service.payments.jsapi.model.PrepayWithRequestPaymentResponse;
import com.wechat.pay.java.service.payments.model.Transaction;
import com.wechat.pay.java.service.payments.model.TransactionAmount;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SdkWechatJsapiGatewayTest {

    private final JsapiServiceExtension paymentService = mock(JsapiServiceExtension.class);
    private final JsapiService queryService = mock(JsapiService.class);
    private final NotificationParser notificationParser = mock(NotificationParser.class);
    private final SdkWechatJsapiGateway gateway = new SdkWechatJsapiGateway(
            "1234567890",
            paymentService,
            queryService,
            notificationParser
    );

    @Test
    void successNotificationUsesUntouchedRawBodyAndWechatpayHeaders() {
        Transaction transaction = transaction(Transaction.TradeStateEnum.SUCCESS);
        when(notificationParser.parse(any(RequestParam.class), eq(Transaction.class))).thenReturn(transaction);
        PaymentNotificationRequest request = notification("{\"id\":\"event-123\",\"resource\":\"raw-sensitive\"}");

        VerifiedPaymentNotification result = gateway.verifyAndParse(request);

        ArgumentCaptor<RequestParam> captor = ArgumentCaptor.forClass(RequestParam.class);
        verify(notificationParser).parse(captor.capture(), eq(Transaction.class));
        assertThat(captor.getValue().getSerialNumber()).isEqualTo("serial-value");
        assertThat(captor.getValue().getMessage()).isEqualTo("1780000000\nnonce-value\n{\"id\":\"event-123\",\"resource\":\"raw-sensitive\"}\n");
        assertThat(captor.getValue().getSignature()).isEqualTo("signature-value");
        assertThat(result.providerEventId()).isEqualTo("event-123");
        assertThat(result.providerTransactionId()).isEqualTo("wx-transaction-123");
    }

    @Test
    void nonSuccessNotificationIsNotVerifiedAsPaymentSuccess() {
        when(notificationParser.parse(any(RequestParam.class), eq(Transaction.class)))
                .thenReturn(transaction(Transaction.TradeStateEnum.USERPAYING));

        assertThatThrownBy(() -> gateway.verifyAndParse(notification("{\"id\":\"event-123\"}")))
                .isInstanceOf(PaymentException.class)
                .extracting(error -> ((PaymentException) error).errorCode())
                .isEqualTo("PAYMENT_NOTIFICATION_INVALID");
    }

    @Test
    void notificationForAnotherMerchantIsNotVerifiedAsPaymentSuccess() {
        Transaction transaction = transaction(Transaction.TradeStateEnum.SUCCESS);
        transaction.setMchid("another-merchant");
        when(notificationParser.parse(any(RequestParam.class), eq(Transaction.class))).thenReturn(transaction);

        assertThatThrownBy(() -> gateway.verifyAndParse(notification("{\"id\":\"event-123\"}")))
                .isInstanceOf(PaymentException.class)
                .extracting(error -> ((PaymentException) error).errorCode())
                .isEqualTo("PAYMENT_NOTIFICATION_INVALID");
    }

    @Test
    void queryForAnotherMerchantIsNotAcceptedAsPaymentSuccess() {
        Transaction transaction = transaction(Transaction.TradeStateEnum.SUCCESS);
        transaction.setMchid("another-merchant");
        when(queryService.queryOrderByOutTradeNo(any())).thenReturn(transaction);

        assertThatThrownBy(() -> gateway.query(new PaymentChannelQuery(1L, 2L, 1001L, 2001L, "WP2001")))
                .isInstanceOf(PaymentException.class)
                .extracting(error -> ((PaymentException) error).errorCode())
                .isEqualTo("PAYMENT_NOTIFICATION_INVALID");
    }

    @Test
    void prepayBuildsSdkRequestWithWeChatMinorUnitsAndPayerOpenId() {
        PrepayWithRequestPaymentResponse response = new PrepayWithRequestPaymentResponse();
        response.setAppId("wx-app");
        response.setTimeStamp("1780000000");
        response.setNonceStr("nonce");
        response.setPackageVal("prepay_id=wx123");
        response.setSignType("RSA");
        response.setPaySign("signature");
        when(paymentService.prepayWithRequestPayment(any())).thenReturn(response);

        gateway.prepay(new WechatJsapiGateway.PrepayRequest(
                "wx-app",
                "1234567890",
                "Payment P1001",
                "WP2001",
                "https://payments.example.com/api/v1/payment/notifications/wechat",
                Instant.parse("2026-07-13T00:15:00Z"),
                8850L,
                "CNY",
                "openid-sensitive"
        ));

        ArgumentCaptor<com.wechat.pay.java.service.payments.jsapi.model.PrepayRequest> captor =
                ArgumentCaptor.forClass(com.wechat.pay.java.service.payments.jsapi.model.PrepayRequest.class);
        verify(paymentService).prepayWithRequestPayment(captor.capture());
        assertThat(captor.getValue().getAppid()).isEqualTo("wx-app");
        assertThat(captor.getValue().getMchid()).isEqualTo("1234567890");
        assertThat(captor.getValue().getDescription()).isEqualTo("Payment P1001");
        assertThat(captor.getValue().getOutTradeNo()).isEqualTo("WP2001");
        assertThat(captor.getValue().getAmount().getTotal()).isEqualTo(8850);
        assertThat(captor.getValue().getPayer().getOpenid()).isEqualTo("openid-sensitive");
    }

    private static PaymentNotificationRequest notification(String rawBody) {
        return new PaymentNotificationRequest(
                Map.of(
                        "Wechatpay-Serial", "serial-value",
                        "Wechatpay-Nonce", "nonce-value",
                        "Wechatpay-Signature", "signature-value",
                        "Wechatpay-Timestamp", "1780000000"
                ),
                rawBody
        );
    }

    private static Transaction transaction(Transaction.TradeStateEnum tradeState) {
        TransactionAmount amount = new TransactionAmount();
        amount.setTotal(8850);
        amount.setCurrency("CNY");
        Transaction transaction = new Transaction();
        transaction.setOutTradeNo("WP2001");
        transaction.setMchid("1234567890");
        transaction.setTransactionId("wx-transaction-123");
        transaction.setTradeState(tradeState);
        transaction.setAmount(amount);
        return transaction;
    }
}

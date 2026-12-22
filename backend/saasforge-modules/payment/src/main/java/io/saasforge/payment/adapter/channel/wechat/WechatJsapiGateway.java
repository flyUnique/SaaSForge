package io.saasforge.payment.adapter.channel.wechat;

import io.saasforge.payment.port.PaymentChannelCloseRequest;
import io.saasforge.payment.port.PaymentChannelQuery;
import io.saasforge.payment.port.PaymentNotificationRequest;
import io.saasforge.payment.port.PaymentTransactionSnapshot;
import io.saasforge.payment.port.VerifiedPaymentNotification;

import java.time.Instant;
import java.util.Objects;

public interface WechatJsapiGateway {

    WechatJsapiLaunchParams prepay(PrepayRequest request);

    PaymentTransactionSnapshot query(PaymentChannelQuery request);

    void close(PaymentChannelCloseRequest request);

    VerifiedPaymentNotification verifyAndParse(PaymentNotificationRequest request);

    record PrepayRequest(
            String appId,
            String merchantId,
            String description,
            String merchantTradeNo,
            String notifyUrl,
            Instant expiresAt,
            long amountInFen,
            String currency,
            String payerOpenId
    ) {

        public PrepayRequest {
            requireText(appId, "appId must not be blank");
            requireText(merchantId, "merchantId must not be blank");
            requireText(description, "description must not be blank");
            requireText(merchantTradeNo, "merchantTradeNo must not be blank");
            requireText(notifyUrl, "notifyUrl must not be blank");
            Objects.requireNonNull(expiresAt, "expiresAt must not be null");
            if (amountInFen <= 0) {
                throw new IllegalArgumentException("amountInFen must be positive");
            }
            if (!"CNY".equals(currency)) {
                throw new IllegalArgumentException("currency must be CNY");
            }
            requireText(payerOpenId, "payerOpenId must not be blank");
        }

        @Override
        public String toString() {
            return "WechatJsapiGateway.PrepayRequest[appId=" + appId
                    + ", merchantId=" + merchantId
                    + ", description=" + description
                    + ", merchantTradeNo=" + merchantTradeNo
                    + ", notifyUrl=" + notifyUrl
                    + ", expiresAt=" + expiresAt
                    + ", amountInFen=" + amountInFen
                    + ", currency=" + currency
                    + ", payerOpenId=<redacted>]";
        }

        private static void requireText(String value, String message) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException(message);
            }
        }
    }
}

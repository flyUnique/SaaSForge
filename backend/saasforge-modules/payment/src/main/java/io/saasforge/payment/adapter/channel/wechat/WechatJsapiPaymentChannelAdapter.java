package io.saasforge.payment.adapter.channel.wechat;

import io.saasforge.error.ErrorType;
import io.saasforge.payment.application.PaymentException;
import io.saasforge.payment.domain.PaymentAttemptStatus;
import io.saasforge.payment.domain.PaymentChannel;
import io.saasforge.payment.port.PaymentChannelCloseRequest;
import io.saasforge.payment.port.PaymentChannelPort;
import io.saasforge.payment.port.PaymentChannelQuery;
import io.saasforge.payment.port.PaymentChannelStartRequest;
import io.saasforge.payment.port.PaymentChannelStartResult;
import io.saasforge.payment.port.PaymentNotificationRequest;
import io.saasforge.payment.port.PaymentTransactionSnapshot;
import io.saasforge.payment.port.VerifiedPaymentNotification;

import java.math.BigDecimal;
import java.util.Objects;

public class WechatJsapiPaymentChannelAdapter implements PaymentChannelPort {

    private final WechatJsapiGateway gateway;
    private final String appId;
    private final String merchantId;
    private final String notifyUrl;
    private final WechatLegacyCredentialGate credentialGate;

    public WechatJsapiPaymentChannelAdapter(
            WechatJsapiGateway gateway,
            String appId,
            String merchantId,
            String notifyUrl
    ) {
        this(gateway, appId, merchantId, notifyUrl, () -> {});
    }

    WechatJsapiPaymentChannelAdapter(WechatJsapiGateway gateway, String appId, String merchantId, String notifyUrl,
            WechatLegacyCredentialGate credentialGate) {
        this.gateway = Objects.requireNonNull(gateway, "gateway must not be null");
        this.appId = requireText(appId, "appId must not be blank");
        this.merchantId = requireText(merchantId, "merchantId must not be blank");
        this.notifyUrl = requireText(notifyUrl, "notifyUrl must not be blank");
        this.credentialGate = Objects.requireNonNull(credentialGate, "credentialGate must not be null");
    }

    @Override
    public PaymentChannel channel() {
        return PaymentChannel.WECHAT_JSAPI;
    }

    @Override
    public PaymentChannelStartResult start(PaymentChannelStartRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        if (!"CNY".equals(request.currency())) {
            throw new PaymentException(
                    ErrorType.BAD_REQUEST,
                    "PAYMENT_CHANNEL_CURRENCY_UNSUPPORTED",
                    "payment channel currency is unsupported"
            );
        }
        if (request.payerReference() == null || request.payerReference().isBlank()) {
            throw new PaymentException(
                    ErrorType.BAD_REQUEST,
                    "PAYMENT_PAYER_REFERENCE_REQUIRED",
                    "payment payer reference is required"
            );
        }
        credentialGate.requireAvailable();
        WechatJsapiLaunchParams launch = gateway.prepay(new WechatJsapiGateway.PrepayRequest(
                appId,
                merchantId,
                request.description(),
                request.merchantTradeNo(),
                notifyUrl,
                request.expiresAt(),
                toFen(request.amount()),
                request.currency(),
                request.payerReference()
        ));
        return new PaymentChannelStartResult(PaymentAttemptStatus.AWAITING_PAYMENT, launch);
    }

    @Override
    public PaymentTransactionSnapshot query(PaymentChannelQuery request) {
        credentialGate.requireAvailable();
        return gateway.query(Objects.requireNonNull(request, "request must not be null"));
    }

    @Override
    public void close(PaymentChannelCloseRequest request) {
        credentialGate.requireAvailable();
        gateway.close(Objects.requireNonNull(request, "request must not be null"));
    }

    @Override
    public VerifiedPaymentNotification verifyAndParse(PaymentNotificationRequest request) {
        credentialGate.requireAvailable();
        return gateway.verifyAndParse(Objects.requireNonNull(request, "request must not be null"));
    }

    private static long toFen(BigDecimal amount) {
        return amount.movePointRight(2).longValueExact();
    }

    private static String requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
        return value;
    }
}

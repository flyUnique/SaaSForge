package io.saasforge.payment.adapter.channel.wechat;

import io.saasforge.payment.port.PaymentChannelLaunch;

public record WechatJsapiLaunchParams(
        String appId,
        String timeStamp,
        String nonceStr,
        String packageValue,
        String signType,
        String paySign
) implements PaymentChannelLaunch {

    public WechatJsapiLaunchParams {
        requireText(appId, "appId must not be blank");
        requireText(timeStamp, "timeStamp must not be blank");
        requireText(nonceStr, "nonceStr must not be blank");
        requireText(packageValue, "packageValue must not be blank");
        if (!"RSA".equals(signType)) {
            throw new IllegalArgumentException("signType must be RSA");
        }
        requireText(paySign, "paySign must not be blank");
    }

    @Override
    public String toString() {
        return "WechatJsapiLaunchParams[appId=" + appId
                + ", timeStamp=" + timeStamp
                + ", nonceStr=<redacted>"
                + ", packageValue=<redacted>"
                + ", signType=" + signType
                + ", paySign=<redacted>]";
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}

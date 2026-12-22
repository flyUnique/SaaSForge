package io.saasforge.notification.port.sms.tencent;

import java.util.List;

public record TencentCloudSmsRequest(
        String sdkAppId,
        String phoneNumber,
        String templateId,
        List<String> templateParameters,
        String sign,
        String senderId,
        String sessionContext
) {

    public TencentCloudSmsRequest {
        templateParameters = List.copyOf(templateParameters);
    }
}

package io.saasforge.notification.port.sms.tencent;

public record TencentCloudSmsResponse(String serialNo, String code, String message) {
}

package io.saasforge.notification.adapter.channel.sms.aliyun;

public record AliyunWrappedSmsRequest(
        String apiCode,
        String phoneNumbers,
        String signName,
        String templateCode,
        String templateParam,
        String message,
        String requestEndpoint,
        String to,
        String from,
        String type,
        String taskId,
        Long validityPeriod,
        String channelId,
        String region,
        String endpointOverride
) {

    @Override public String toString() { return "AliyunWrappedSmsRequest[REDACTED]"; }

    public AliyunWrappedSmsRequest(
            String apiCode,
            String phoneNumbers,
            String signName,
            String templateCode,
            String templateParam,
            String message
    ) {
        this(apiCode, phoneNumbers, signName, templateCode, templateParam, message, null, null, null, null,
                null, null, null, null, null);
    }
}

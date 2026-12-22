package io.saasforge.notification.port.sms.aliyun;

import io.saasforge.notification.port.SendFailureDisposition;

/** Only safe wrapper status and the outcome of this attempt leave the HTTP adapter. */
public record AliyunWrappedSmsResponse(String code, String errorCode, SendFailureDisposition disposition) {

    public static AliyunWrappedSmsResponse rejected(String code) {
        return new AliyunWrappedSmsResponse("REJECTED", code, SendFailureDisposition.PERMANENT);
    }

    public static AliyunWrappedSmsResponse unknown() {
        return new AliyunWrappedSmsResponse("UNKNOWN", "SMS_ACCEPTANCE_UNKNOWN", SendFailureDisposition.UNKNOWN);
    }
}

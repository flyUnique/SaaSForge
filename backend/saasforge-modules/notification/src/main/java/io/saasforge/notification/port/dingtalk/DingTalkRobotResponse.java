package io.saasforge.notification.port.dingtalk;

import io.saasforge.notification.port.SendFailureDisposition;

/** Safe provider outcome. Peer-supplied text stays in the transport. */
public record DingTalkRobotResponse(Integer errcode, String resultCode, SendFailureDisposition disposition) {
    public boolean accepted() {
        return Integer.valueOf(0).equals(errcode);
    }

    public boolean retryWithoutAcceptance() {
        return !accepted() && disposition == SendFailureDisposition.RETRYABLE;
    }

    public static DingTalkRobotResponse receipt(int errcode) {
        return new DingTalkRobotResponse(errcode, "DINGTALK_SEND_FAILED", SendFailureDisposition.RETRYABLE);
    }

    public static DingTalkRobotResponse rejected(String code) {
        return new DingTalkRobotResponse(null, code, SendFailureDisposition.PERMANENT);
    }

    public static DingTalkRobotResponse unavailable() {
        return new DingTalkRobotResponse(null, "DINGTALK_REQUEST_NOT_SENT", SendFailureDisposition.RETRYABLE);
    }

    public static DingTalkRobotResponse unknown() {
        return new DingTalkRobotResponse(null, "DINGTALK_ACCEPTANCE_UNKNOWN", SendFailureDisposition.UNKNOWN);
    }
}

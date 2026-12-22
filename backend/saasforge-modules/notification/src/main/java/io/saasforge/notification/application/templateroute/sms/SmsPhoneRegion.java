package io.saasforge.notification.application.templateroute.sms;

public enum SmsPhoneRegion {
    MAINLAND_CN,
    HONG_KONG;

    public String routeKey() {
        return name();
    }
}

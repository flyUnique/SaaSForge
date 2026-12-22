package io.saasforge.notification.domain;

public enum RecipientType {
    SYS_USER,
    CUSTOMER,
    EXTERNAL_SUBJECT,
    EMAIL_ADDRESS,
    PHONE_NUMBER,
    DINGTALK_GROUP,
    HTTP_CALLBACK_TARGET
}

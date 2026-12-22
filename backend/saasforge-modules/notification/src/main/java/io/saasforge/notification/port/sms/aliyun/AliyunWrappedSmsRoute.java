package io.saasforge.notification.port.sms.aliyun;

import io.saasforge.metadata.MetadataOwner;

import java.net.URI;

/** Nonsecret deployment identity of one wrapper route. */
public record AliyunWrappedSmsRoute(Long id, long revision, MetadataOwner owner, String route,
        String providerCode, URI endpoint, String apiCode, String policyDigest) {

    public static final String DOMESTIC_ROUTE = "ALIYUN_DOMESTIC";
    public static final String GLOBAL_ROUTE = "ALIYUN_GLOBAL";

    public String wireRecipient(String normalizedPhone) {
        return DOMESTIC_ROUTE.equals(route)
                ? domesticRecipient(normalizedPhone) : normalizedPhone;
    }

    /**
     * Wrapper docs use mainland local numbers; convert +86xxxxxxxxxxx to 11-digit local form.
     */
    public static String domesticRecipient(String phoneNumber) {
        if (phoneNumber == null || phoneNumber.isBlank()) {
            return phoneNumber;
        }
        String trimmed = phoneNumber.trim();
        if (trimmed.startsWith("+86") && trimmed.length() == 14 && trimmed.substring(3).matches("^1\\d{10}$")) {
            return trimmed.substring(3);
        }
        if (trimmed.startsWith("86") && trimmed.length() == 13 && trimmed.substring(2).matches("^1\\d{10}$")) {
            return trimmed.substring(2);
        }
        return trimmed;
    }
}

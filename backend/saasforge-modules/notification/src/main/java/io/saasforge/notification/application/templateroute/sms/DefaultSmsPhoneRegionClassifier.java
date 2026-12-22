package io.saasforge.notification.application.templateroute.sms;

import java.util.Optional;
import java.util.regex.Pattern;

public final class DefaultSmsPhoneRegionClassifier implements SmsPhoneRegionClassifier {

    private static final Pattern MAINLAND_MOBILE = Pattern.compile("^\\+861\\d{10}$");
    private static final Pattern HONG_KONG_MOBILE = Pattern.compile("^\\+852[456789]\\d{7}$");

    @Override
    public Optional<SmsPhoneRegion> classify(String phoneNumber) {
        if (phoneNumber == null || phoneNumber.isBlank()) {
            return Optional.empty();
        }
        String normalized = phoneNumber.trim().replaceAll("[\\s-]", "");
        if (MAINLAND_MOBILE.matcher(normalized).matches()) {
            return Optional.of(SmsPhoneRegion.MAINLAND_CN);
        }
        if (HONG_KONG_MOBILE.matcher(normalized).matches()) {
            return Optional.of(SmsPhoneRegion.HONG_KONG);
        }
        return Optional.empty();
    }
}

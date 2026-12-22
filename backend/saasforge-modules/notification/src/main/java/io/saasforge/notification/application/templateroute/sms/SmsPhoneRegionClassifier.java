package io.saasforge.notification.application.templateroute.sms;

import java.util.Optional;

public interface SmsPhoneRegionClassifier {

    Optional<SmsPhoneRegion> classify(String phoneNumber);
}

package io.saasforge.notification.domain;

import io.saasforge.retention.core.RetentionClass;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationRetentionPolicyTest {

    @ParameterizedTest
    @CsvSource({
            "OPERATIONS,OPERATIONAL",
            "VERIFICATION,OPERATIONAL",
            "SECURITY,SECURITY",
            "TRANSACTIONAL,OPERATIONAL",
            "COMPLIANCE,REGULATED"
    })
    void mapsMessageTypeToRetentionClass(MessageType type, RetentionClass expected) {
        assertThat(NotificationRetentionPolicy.classify(type)).isEqualTo(expected);
    }
}

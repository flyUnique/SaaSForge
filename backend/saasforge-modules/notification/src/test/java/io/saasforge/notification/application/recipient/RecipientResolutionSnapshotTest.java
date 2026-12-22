package io.saasforge.notification.application.recipient;

import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.RecipientType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RecipientResolutionSnapshotTest {

    @Test
    void serializesRecipientAndStrategySummariesWithoutPlaintextAddress() {
        RecipientResolutionSnapshot snapshot = new RecipientResolutionSnapshot(
                List.of(new ResolvedMessageRecipient(
                        RecipientType.EMAIL_ADDRESS,
                        "channel-onboarding-application:1001:email",
                        "hash-value",
                        "a***@example.com",
                        List.of(MessageChannel.EMAIL),
                        "SERVICE_REQUEST_APPLICANT"
                )),
                List.of(new RecipientStrategyResolutionSummary(
                        "SERVICE_REQUEST_APPLICANT",
                        List.of(MessageChannel.EMAIL, MessageChannel.SMS),
                        2,
                        RecipientStrategyResolutionStatus.RESOLVED,
                        null,
                        null
                ))
        );

        assertThat(snapshot.toJson()).isEqualTo("""
                {"recipients":[{"recipientType":"EMAIL_ADDRESS","recipientId":"channel-onboarding-application:1001:email","addressHash":"hash-value","addressMask":"a***@example.com","channels":["EMAIL"],"sourceStrategyType":"SERVICE_REQUEST_APPLICANT","directAddressAllowed":false}],"strategies":[{"strategyType":"SERVICE_REQUEST_APPLICANT","requestedChannels":["EMAIL","SMS"],"resolvedCount":2,"status":"RESOLVED","errorCode":null,"errorMessage":null}]}
                """.trim());
    }
}

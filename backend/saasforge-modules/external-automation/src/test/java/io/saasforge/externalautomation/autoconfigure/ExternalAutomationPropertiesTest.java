package io.saasforge.externalautomation.autoconfigure;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExternalAutomationPropertiesTest {

    @Test
    void validPropertiesPassValidation() {
        ExternalAutomationProperties properties = validProperties();

        assertThatCode(properties::validate).doesNotThrowAnyException();
    }

    @Test
    void rejectsWhenFunctionTransportEncryptionKeyEqualsEncryptionKey() {
        ExternalAutomationProperties properties = validProperties();
        properties.setFunctionTransportEncryptionKey(properties.getEncryptionKey());

        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("functionTransportEncryptionKey must differ from encryptionKey");
    }

    @Test
    void rejectsMissingLoginFingerprintSecret() {
        ExternalAutomationProperties properties = validProperties();
        properties.setLoginFingerprintSecret(" ");

        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("loginFingerprintSecret");
    }

    @Test
    void rejectsNonPositiveTimeouts() {
        ExternalAutomationProperties requestTimeout = validProperties();
        requestTimeout.setRequestTimeout(Duration.ZERO);
        assertThatThrownBy(requestTimeout::validate).hasMessageContaining("requestTimeout");

        ExternalAutomationProperties callbackTimeout = validProperties();
        callbackTimeout.setCallbackTimeout(Duration.ofSeconds(-1));
        assertThatThrownBy(callbackTimeout::validate).hasMessageContaining("callbackTimeout");

        ExternalAutomationProperties challengeTtl = validProperties();
        challengeTtl.setChallengeTtl(Duration.ZERO);
        assertThatThrownBy(challengeTtl::validate).hasMessageContaining("challengeTtl");
    }

    @Test
    void rejectsInvalidCheckpointMaxBytesAndMaxMfaAttempts() {
        ExternalAutomationProperties checkpoint = validProperties();
        checkpoint.setCheckpointMaxBytes(0);
        assertThatThrownBy(checkpoint::validate).hasMessageContaining("checkpointMaxBytes");

        ExternalAutomationProperties mfaAttempts = validProperties();
        mfaAttempts.setMaxMfaAttempts(0);
        assertThatThrownBy(mfaAttempts::validate).hasMessageContaining("maxMfaAttempts");
    }

    @Test
    void disabledAutomationSkipsValidation() {
        ExternalAutomationProperties properties = new ExternalAutomationProperties();
        properties.setEnabled(false);

        assertThatCode(properties::validate).doesNotThrowAnyException();
    }

    private static ExternalAutomationProperties validProperties() {
        ExternalAutomationProperties properties = new ExternalAutomationProperties();
        properties.setEnabled(true);
        properties.setEncryptionKey(Base64.getEncoder().encodeToString(new byte[32]));
        properties.setFunctionTransportEncryptionKey(Base64.getEncoder().encodeToString(new byte[]{
                1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
                0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0
        }));
        properties.setLoginFingerprintSecret("fingerprint-secret");
        return properties;
    }
}

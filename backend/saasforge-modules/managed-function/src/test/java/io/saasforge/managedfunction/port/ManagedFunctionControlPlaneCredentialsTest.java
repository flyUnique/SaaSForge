package io.saasforge.managedfunction.port;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ManagedFunctionControlPlaneCredentialsTest {

    @Test
    void copiesAndClearsResolvedCredentialMaterialWithoutLoggingIt() {
        char[] accessKey = "resolved-access-key".toCharArray();
        char[] secret = "resolved-secret".toCharArray();
        ManagedFunctionControlPlaneCredentials credentials =
                new ManagedFunctionControlPlaneCredentials("123456789", accessKey, secret, null);

        accessKey[0] = 'x';
        secret[0] = 'x';
        assertThat(credentials.copyAccessKeyId()).containsExactly("resolved-access-key".toCharArray());
        assertThat(credentials.toString()).doesNotContain("resolved-access-key").doesNotContain("resolved-secret");

        credentials.close();
        assertThatThrownBy(credentials::copyAccessKeyId).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(credentials::copyAccessKeySecret).isInstanceOf(IllegalStateException.class);
    }
}

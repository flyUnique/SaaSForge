package io.saasforge.app.credential.upgrade;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.config.BrokerCredentials;
import io.saasforge.messaging.core.config.MessagingConfigValues;
import io.saasforge.security.crypto.AesGcmCredentialCipher;
import io.saasforge.security.crypto.EncryptedCredential;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Objects;

/** Codec for historical broker ciphertext used by offline credential adoption. */
final class AesGcmMessagingCredentialCipher {
    private final AesGcmCredentialCipher cipher;
    private final JsonMapper json = new JsonMapper();
    AesGcmMessagingCredentialCipher(AesGcmCredentialCipher cipher) { this.cipher = Objects.requireNonNull(cipher); }

    EncryptedCredential encrypt(MetadataOwner owner, Long connectionId, Long revisionId,
                                      MessageBrokerType broker, BrokerCredentials credentials) {
        byte[] plaintext = null;
        byte[] aad = aad(owner, connectionId, revisionId, broker);
        try {
            plaintext = json.writeValueAsBytes(credentials);
            return cipher.encrypt(aad, plaintext);
        } catch (JacksonException invalid) {
            throw new IllegalArgumentException("MESSAGING_CREDENTIAL_INVALID");
        } finally {
            if (plaintext != null) Arrays.fill(plaintext, (byte) 0);
            Arrays.fill(aad, (byte) 0);
        }
    }

    BrokerCredentials decrypt(MetadataOwner owner, Long connectionId, Long revisionId,
                                     MessageBrokerType broker, EncryptedCredential encrypted) {
        byte[] plaintext = null;
        byte[] aad = aad(owner, connectionId, revisionId, broker);
        try {
            plaintext = cipher.decrypt(aad, encrypted);
            return json.readValue(plaintext, BrokerCredentials.class);
        } catch (JacksonException invalid) {
            throw new IllegalArgumentException("MESSAGING_CREDENTIAL_INVALID");
        } finally {
            if (plaintext != null) Arrays.fill(plaintext, (byte) 0);
            Arrays.fill(aad, (byte) 0);
        }
    }

    private static byte[] aad(MetadataOwner owner, Long connection, Long revision, MessageBrokerType broker) {
        MessagingConfigValues.owner(owner);
        MessagingConfigValues.id(connection);
        MessagingConfigValues.id(revision);
        Objects.requireNonNull(broker, "broker is required");
        return ("messaging-credential:v1|" + owner.scope() + "|" + owner.appId() + "|" + owner.tenantId()
                + "|" + connection + "|" + revision + "|" + broker).getBytes(StandardCharsets.UTF_8);
    }
}

package io.saasforge.notification.port;

public interface MessageChannelCredentialCipher {

    EncryptedMessageChannelCredential encrypt(String plaintext);

    String decrypt(EncryptedMessageChannelCredential credential);

    static MessageChannelCredentialCipher unavailable() {
        return new MessageChannelCredentialCipher() {
            @Override
            public EncryptedMessageChannelCredential encrypt(String plaintext) {
                throw new IllegalStateException("message channel credential cipher is not configured");
            }

            @Override
            public String decrypt(EncryptedMessageChannelCredential credential) {
                throw new IllegalStateException("message channel credential cipher is not configured");
            }
        };
    }
}

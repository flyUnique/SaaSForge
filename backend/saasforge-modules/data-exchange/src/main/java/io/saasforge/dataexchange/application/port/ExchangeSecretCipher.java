package io.saasforge.dataexchange.application.port;

public interface ExchangeSecretCipher extends AutoCloseable {

    EncryptedSecret encrypt(SecretPlaintext plaintext, SecretContext context);

    SecretPlaintext decrypt(EncryptedSecret encryptedSecret, SecretContext context);

    @Override
    void close();
}

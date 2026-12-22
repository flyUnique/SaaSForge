package io.saasforge.externalautomation.port;

public interface ExternalCredentialCipher {

    String encrypt(String plaintext);

    String activeKeyVersion();

    String decrypt(String ciphertext, String keyVersion);
}

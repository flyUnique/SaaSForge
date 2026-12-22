package io.saasforge.dataexchange.application.port;

public final class ExchangeSecretCipherException extends RuntimeException {

    public ExchangeSecretCipherException(String message) {
        super(message);
    }

    public ExchangeSecretCipherException(String message, Throwable cause) {
        super(message, cause);
    }
}

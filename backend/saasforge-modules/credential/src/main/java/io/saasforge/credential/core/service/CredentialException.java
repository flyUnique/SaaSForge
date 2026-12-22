package io.saasforge.credential.core.service;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public final class CredentialException extends ApplicationException {
    public CredentialException(ErrorType type, String code) {
        super(type, code, code);
    }
}

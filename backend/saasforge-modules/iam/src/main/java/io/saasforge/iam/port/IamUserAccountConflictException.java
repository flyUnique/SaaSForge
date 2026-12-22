package io.saasforge.iam.port;

public class IamUserAccountConflictException extends RuntimeException {

    public IamUserAccountConflictException(Throwable cause) {
        super("user account identifier conflicts with an existing user", cause);
    }
}

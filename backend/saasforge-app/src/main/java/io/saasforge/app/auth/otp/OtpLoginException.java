package io.saasforge.app.auth.otp;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public final class OtpLoginException extends ApplicationException {

    private OtpLoginException() {
        super(ErrorType.UNAUTHORIZED, "OTP_LOGIN_INVALID", "OTP login failed");
    }

    public static OtpLoginException invalid() {
        return new OtpLoginException();
    }
}

package io.saasforge.im.core;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

/** Stable IM failures participate in the shared HTTP error envelope. */
public final class ImException extends ApplicationException {
    public ImException(String code) { super(type(code),code,code); }
    public String code() { return errorCode(); }
    private static ErrorType type(String code) {
        if(code.equals("IM_AUTHENTICATION_REQUIRED") || code.equals("IM_IDENTITY_UNAVAILABLE")) { return ErrorType.UNAUTHORIZED; }
        if(code.endsWith("_NOT_FOUND")) { return ErrorType.NOT_FOUND; }
        if(code.endsWith("_DENIED") || code.endsWith("_REVOKED") || code.endsWith("_REQUIRED") || code.equals("IM_TENANT_NOT_ENABLED")) {
            return ErrorType.FORBIDDEN;
        }
        if(code.contains("CONCURRENT") || code.endsWith("_CONFLICT") || code.endsWith("_STALE") || code.equals("IM_BINDING_PROOF_REPLAYED") || code.equals("IM_ACTION_ALREADY_CLAIMED")) {
            return ErrorType.CONFLICT;
        }
        return ErrorType.BAD_REQUEST;
    }
}

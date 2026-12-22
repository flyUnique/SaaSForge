package io.saasforge.bi.application.common;

import io.saasforge.bi.domain.version.BiContractSupport;

public class BiRuntimeException extends RuntimeException {

    private final String code;

    public BiRuntimeException(String code) {
        this(code, code, null);
    }

    public BiRuntimeException(String code, String message) {
        this(code, message, null);
    }

    public BiRuntimeException(String code, String message, Throwable cause) {
        super(message, cause);
        this.code = BiContractSupport.requireCode(code, "code");
    }

    public String code() {
        return code;
    }
}

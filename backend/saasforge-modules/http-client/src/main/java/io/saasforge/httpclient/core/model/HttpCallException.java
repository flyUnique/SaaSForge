package io.saasforge.httpclient.core.model;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public final class HttpCallException extends ApplicationException {
    public enum Outcome { NOT_SENT, RESPONSE_RECEIVED, OUTCOME_UNKNOWN }
    private final Outcome outcome;
    private final Integer statusCode;
    public HttpCallException(String code, Outcome outcome, Integer statusCode) {
        super(ErrorType.BUSINESS, code, code); this.outcome=outcome; this.statusCode=statusCode;
    }
    public Outcome outcome() { return outcome; }
    public Integer statusCode() { return statusCode; }
}

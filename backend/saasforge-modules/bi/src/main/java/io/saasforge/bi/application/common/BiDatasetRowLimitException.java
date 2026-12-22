package io.saasforge.bi.application.common;

/** Retains the public BI size-limit code while identifying a row-budget overflow for internal consumers. */
public final class BiDatasetRowLimitException extends BiRuntimeException {

    public BiDatasetRowLimitException() {
        super("BI_RESULT_TOO_LARGE", "BI result is too large");
    }
}

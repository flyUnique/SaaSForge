package io.saasforge.reporting.domain.formula;

public final class ReportFormulaException extends RuntimeException {
    public static final String TYPE_ERROR = "REPORT_FORMULA_TYPE_ERROR";

    public ReportFormulaException(String message) {
        super(message);
    }
}

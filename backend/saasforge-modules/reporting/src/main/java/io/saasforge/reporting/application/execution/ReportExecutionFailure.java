package io.saasforge.reporting.application.execution;

public final class ReportExecutionFailure extends RuntimeException {
    private final String code;
    public ReportExecutionFailure(String code, String message) { super(message); this.code = code; }
    public ReportExecutionFailure(String code, String message, Throwable cause) { super(message, cause); this.code = code; }
    public String code() { return code; }
}

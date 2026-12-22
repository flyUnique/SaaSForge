package io.saasforge.reporting.application.execution;

@FunctionalInterface
public interface ReportCancellationProbe {
    void checkCancelled();
}

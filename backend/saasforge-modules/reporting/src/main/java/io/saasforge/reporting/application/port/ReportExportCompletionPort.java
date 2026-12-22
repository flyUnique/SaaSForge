package io.saasforge.reporting.application.port;

import io.saasforge.reporting.application.export.ReportExportAttempt;
import io.saasforge.reporting.domain.export.ReportExport;

@FunctionalInterface
public interface ReportExportCompletionPort {

    /** Returns only after the current attempt's terminal transition commits. */
    boolean complete(ReportExportAttempt attempt, ReportExport running, ReportExport terminal);
}

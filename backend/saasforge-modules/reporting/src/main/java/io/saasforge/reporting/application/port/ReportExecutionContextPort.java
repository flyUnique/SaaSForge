package io.saasforge.reporting.application.port;

import io.saasforge.security.SecurityContext;
import io.saasforge.reporting.domain.execution.ReportExecution;

public interface ReportExecutionContextPort {

    SecurityContext reload(Long principalId, Long tenantId, Long sourceAppId, String sourceAppCode);
    /** Keeps the authorization principal and the actual durable Job attempt as independent facts. */
    default SecurityContext forDatasetExecution(SecurityContext current, ReportExecution execution, int attempt) {
        return ReportDatasetExecutionReference.forJob(current, execution.asyncJobId(), execution.id(), attempt);
    }
}

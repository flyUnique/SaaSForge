package io.saasforge.reporting.application.port;

import io.saasforge.security.SecurityContext;

public interface ReportPrincipalContextPort {
    SecurityContext reloadAndAuthorize(Long sourceAppId, String sourceAppCode, Long tenantId, Long principalId);
}

package io.saasforge.reporting.adapter.iam;

import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.port.ReportExecutionContextPort;
import io.saasforge.reporting.application.port.ReportPrincipalContextPort;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

public final class IamReportExecutionContextAdapter implements ReportExecutionContextPort, ReportPrincipalContextPort {

    private final IamAuthenticationService authenticationService;
    private final AppContextResolver appContextResolver;

    public IamReportExecutionContextAdapter(
            IamAuthenticationService authenticationService,
            AppContextResolver appContextResolver
    ) {
        this.authenticationService = Objects.requireNonNull(authenticationService, "authenticationService");
        this.appContextResolver = Objects.requireNonNull(appContextResolver, "appContextResolver");
    }

    @Override
    public SecurityContext reload(Long principalId, Long tenantId, Long sourceAppId, String sourceAppCode) {
        Long requiredAppId = requiredId(sourceAppId, "sourceAppId");
        String requiredAppCode = requiredText(sourceAppCode, "sourceAppCode");
        AppContext appContext;
        SecurityContext context;
        try {
            appContext = appContextResolver.requireAppContext(requiredAppId);
            if (appContext == null || !Objects.equals(appContext.appId(), requiredAppId)
                    || !Objects.equals(appContext.appCode(), requiredAppCode)) {
                throw changed(null);
            }
            context = authenticationService.createSecurityContext(
                    requiredId(principalId, "principalId"), requiredId(tenantId, "tenantId"), appContext);
        } catch (RuntimeException exception) {
            throw changed(exception);
        }
        if (context == null || !Objects.equals(context.appContext(), appContext)
                || !Objects.equals(context.tenantId(), tenantId)
                || !Objects.equals(context.actor().actorId(), principalId)) {
            throw changed(null);
        }
        return context;
    }

    @Override
    public SecurityContext reloadAndAuthorize(
            Long sourceAppId,
            String sourceAppCode,
            Long tenantId,
            Long principalId
    ) {
        return reload(principalId, tenantId, sourceAppId, sourceAppCode);
    }

    private static ReportingRuntimeException changed(Throwable cause) {
        return new ReportingRuntimeException(ReportingErrorCode.SECURITY_CONTEXT_CHANGE,
                "REPORT_SECURITY_CONTEXT_CHANGED", cause);
    }

    private static Long requiredId(Long value, String name) {
        if (value == null || value <= 0) throw new IllegalArgumentException(name + " is required");
        return value;
    }

    private static String requiredText(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is required");
        return value;
    }
}

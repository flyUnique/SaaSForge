package io.saasforge.app.credential.web;

import io.saasforge.app.credential.external.ExternalCredentialAuthority;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.error.ErrorType;
import io.saasforge.externalautomation.application.ExternalAutomationException;
import io.saasforge.externalautomation.application.ExternalSiteAccountService;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;
import org.springframework.beans.factory.ObjectProvider;

/** Keeps site references behind the same IAM and owning-account checks as a direct account read. */
public final class CredentialSiteReferences implements CredentialBindingReferenceReader {
    private static final String READ = "external-automation:account:read";
    private final ObjectProvider<ExternalSiteAccountService> accounts;
    private final AuthorizationPort authorization;

    public CredentialSiteReferences(ObjectProvider<ExternalSiteAccountService> accounts, AuthorizationPort authorization) {
        this.accounts = accounts;
        this.authorization = authorization;
    }

    @Override
    public String consumerType() {
        return ExternalCredentialAuthority.TYPE;
    }

    @Override
    public boolean mayRead(SecurityContext context, CredentialScope owner, Long consumerId) {
        if (!context.appId().equals(owner.appId()) || !context.tenantId().equals(owner.tenantId())
                || !context.hasPermission(READ)) return false;
        var service = accounts.getIfAvailable();
        if (service == null || !authorization.authorize(context, new AuthorizationRequest(
                READ, "external-automation:account", DataScopeType.ALL, context.tenantId())).isAllowed()) return false;
        try {
            return service.get(context, consumerId) != null;
        } catch (ExternalAutomationException ex) {
            if (ex.errorType() == ErrorType.NOT_FOUND || ex.errorType() == ErrorType.FORBIDDEN) return false;
            throw ex;
        }
    }
}

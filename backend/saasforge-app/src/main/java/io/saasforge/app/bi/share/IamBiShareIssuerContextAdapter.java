package io.saasforge.app.bi.share;

import io.saasforge.bi.application.port.BiShareIssuerContextPort;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

public final class IamBiShareIssuerContextAdapter implements BiShareIssuerContextPort {
    private final IamAuthenticationService authentication;
    private final AppContextResolver apps;

    public IamBiShareIssuerContextAdapter(IamAuthenticationService authentication, AppContextResolver apps) {
        this.authentication = authentication;
        this.apps = apps;
    }

    @Override
    public SecurityContext reload(Long appId, String appCode, Long tenantId, Long issuerId) {
        var app = apps.requireAppContext(appId);
        if (!Objects.equals(app.appId(), appId) || !Objects.equals(app.appCode(), appCode)) {
            throw new IllegalStateException("BI_SHARE_ISSUER_UNAVAILABLE");
        }
        return authentication.createSecurityContext(issuerId, tenantId, app);
    }
}

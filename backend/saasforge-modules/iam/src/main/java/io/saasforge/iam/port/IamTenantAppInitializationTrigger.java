package io.saasforge.iam.port;

import io.saasforge.iam.core.app.IamApp;
import io.saasforge.security.SecurityContext;

import java.util.List;

@FunctionalInterface
public interface IamTenantAppInitializationTrigger {

    void submitInitializations(SecurityContext context, Long tenantId, List<IamApp> apps, String triggerMode);

}

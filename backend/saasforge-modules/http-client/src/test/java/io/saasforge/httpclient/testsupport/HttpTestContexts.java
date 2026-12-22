package io.saasforge.httpclient.testsupport;

import io.saasforge.httpclient.core.model.HttpCallContext;
import io.saasforge.security.AppContext;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;

public final class HttpTestContexts {
    private HttpTestContexts() { }
    public static HttpCallContext call(Long appId, Long tenantId, String executionReference) {
        return new HttpCallContext(SecurityContext.systemExecution(
                new TenantContext(tenantId, "tenant", "ORGANIZATION", "Tenant", tenantId),
                new AppContext(appId, "test-app", "Test App", 0L), "trace", executionReference), executionReference);
    }
}

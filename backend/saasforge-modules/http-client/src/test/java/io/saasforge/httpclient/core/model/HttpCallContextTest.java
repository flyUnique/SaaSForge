package io.saasforge.httpclient.core.model;

import io.saasforge.security.AppContext;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HttpCallContextTest {
    @Test
    void systemCallsCarryTheRegisteredScopeAndActualExecutionSourceWithoutAnActorId() {
        var system = SecurityContext.systemExecution(new TenantContext(2L, "t", "ORGANIZATION", "Tenant", 2L),
                new AppContext(1L, "app", "Application", 0L), "trace", "async-job:37");
        var context = new HttpCallContext(system, "async-job:37");
        assertThat(context.appId()).isEqualTo(1L);
        assertThat(context.tenantId()).isEqualTo(2L);
        assertThat(context.securityContext().actor().actorId()).isNull();
        assertThatThrownBy(() -> new HttpCallContext(system, "async-job:38"))
                .hasMessageContaining("HTTP_CONTEXT_REQUIRED");
    }
}

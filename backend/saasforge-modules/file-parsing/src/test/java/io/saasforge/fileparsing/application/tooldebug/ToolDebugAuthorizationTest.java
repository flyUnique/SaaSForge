package io.saasforge.fileparsing.application.tooldebug;

import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ToolDebugAuthorizationTest {
    @Test void executionRecoveryDoesNotCreateOrRequireLoginSession() {
        var current = context();
        assertThat(ToolDebugAuthorization.execution(current).requestedBy()).isEqualTo(9L);
        assertThatThrownBy(() -> ToolDebugAuthorization.http(current, ToolDebugAuthorization.EXECUTE)).isInstanceOf(SecurityException.class);
    }
    @Test void executionPermissionDoesNotGrantResultRead(){
        var current=context().withSessionId(123L);assertThat(ToolDebugAuthorization.http(current,ToolDebugAuthorization.EXECUTE).requestedBy()).isEqualTo(9L);
        assertThatThrownBy(()->ToolDebugAuthorization.http(current,ToolDebugAuthorization.READ)).isInstanceOf(SecurityException.class);
    }
    @Test void systemExecutorCannotImpersonatePersistedRequester() {
        var current = context();
        var system = SecurityContext.systemExecution(current.tenantContext(),current.appContext(),null,"async-job:123");
        assertThatThrownBy(() -> ToolDebugAuthorization.execution(system)).isInstanceOf(SecurityException.class);
    }
    private static SecurityContext context() {
        return new SecurityContext(new TenantContext(7L,"tenant","BUSINESS","Tenant",0),new AppContext(10L,"app","App",0),
                new SecurityActor(PrincipalType.SYS_USER,9L,"user","ADMIN"),Set.of(),Set.of(ToolDebugAuthorization.EXECUTE),List.of(),null);
    }
}

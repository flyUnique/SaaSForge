package io.saasforge.agent.application.security;

import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class AgentRunIdentitySnapshotFactoryTest {

    private final AgentRunIdentitySnapshotFactory factory = new AgentRunIdentitySnapshotFactory();

    @Test
    void snapshotContainsOnlyIdentityLocatorsAndStableCanonicalDigests() {
        SecurityContext context = context(Set.of("ops", "agent_runner"), Set.of("b:read", "a:read"));
        SecurityContext reordered = context(Set.of("agent_runner", "ops"), Set.of("a:read", "b:read"));

        AgentRunIdentitySnapshot snapshot = factory.snapshot(context);
        AgentRunIdentitySnapshot reorderedSnapshot = factory.snapshot(reordered);

        assertThat(snapshot.sourceAppId()).isEqualTo(22L);
        assertThat(snapshot.tenantId()).isEqualTo(11L);
        assertThat(snapshot.principalType()).isEqualTo(PrincipalType.SYS_USER);
        assertThat(snapshot.principalId()).isEqualTo(501L);
        assertThat(snapshot.authenticationMethod()).isEqualTo(AuthenticationMethod.BEARER);
        assertThat(snapshot.sessionId()).isEqualTo(7_001L);
        assertThat(snapshot.traceId()).isEqualTo("trace-1");
        assertThat(snapshot.roleDigest()).matches("[0-9a-f]{64}");
        assertThat(snapshot.permissionDigest()).matches("[0-9a-f]{64}");
        assertThat(snapshot.roleDigest()).isEqualTo(reorderedSnapshot.roleDigest());
        assertThat(snapshot.permissionDigest()).isEqualTo(reorderedSnapshot.permissionDigest());
        assertThat(snapshot.toString()).doesNotContain("agent_runner", "a:read", "b:read");
        snapshot.validateScope(new AgentRuntimeScope(11L, 22L));
    }

    private static SecurityContext context(Set<String> roles, Set<String> permissions) {
        return new SecurityContext(
                new TenantContext(11L, "tenant-11", "INTERNAL", "Tenant 11", 1L),
                new AppContext(22L, "platform", "Platform Console", 8L),
                Set.of(11L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "User 501", "INTERNAL"),
                roles,
                permissions,
                List.of(new SecurityDataScope("agent", DataScopeType.SELF, "501")),
                9_001L,
                Set.of(9_001L),
                Set.of(3_001L),
                "trace-1",
                AuthenticationMethod.BEARER,
                7_001L
        );
    }
}

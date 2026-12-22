package io.saasforge.agent.application.security;

import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentCallerContextsTest {
    @ParameterizedTest
    @EnumSource(value = PrincipalType.class, names = {"SYS_USER", "CUSTOMER", "GRANT"})
    void admitsRegisteredCallersWithARealSession(PrincipalType type) {
        assertThatCode(() -> AgentCallerContexts.requireAuthenticated(context(type, 9001L)))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsLegacyContextWithoutASession() {
        assertThatThrownBy(() -> AgentCallerContexts.requireAuthenticated(context(PrincipalType.SYS_USER, null)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("sessionId");
    }

    @ParameterizedTest
    @EnumSource(value = PrincipalType.class, names = {"SYSTEM", "ANONYMOUS"})
    void userOperationsRejectExecutionAndAnonymousContexts(PrincipalType type) {
        assertThatThrownBy(() -> AgentCallerContexts.requireAuthenticated(context(type, null)))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("AGENT_CALLER_ACTOR_INVALID");
    }

    private static SecurityContext context(PrincipalType type, Long sessionId) {
        boolean unregistered = type == PrincipalType.SYSTEM || type == PrincipalType.ANONYMOUS;
        AuthenticationMethod method = type == PrincipalType.SYSTEM ? AuthenticationMethod.SYSTEM_EXECUTION
                : type == PrincipalType.ANONYMOUS ? AuthenticationMethod.ANONYMOUS : AuthenticationMethod.BEARER;
        return new SecurityContext(new TenantContext(11L, "admin", "ADMIN", "Admin", 1L),
                new AppContext(22L, "app", "App", 1L), Set.of(11L),
                new SecurityActor(type, unregistered ? null : 501L, "Caller", type == PrincipalType.SYS_USER ? "INTERNAL" : null),
                Set.of(), Set.of(), List.of(), null, Set.of(), Set.of(), "trace", method, sessionId,
                unregistered ? "request:test" : null);
    }
}

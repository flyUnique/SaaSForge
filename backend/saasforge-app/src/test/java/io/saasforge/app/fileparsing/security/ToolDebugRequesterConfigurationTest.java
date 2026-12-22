package io.saasforge.app.fileparsing.security;

import io.saasforge.fileparsing.core.tooldebug.ToolDebugScope;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugRequesterResolver;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ToolDebugRequesterConfigurationTest {
    @Test
    void restoresEachActualAppAndTenantRequesterWithoutProductionRecordsOrALoginSession() {
        var apps = mock(AppContextResolver.class);
        var iam = mock(IamAuthenticationService.class);
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(ToolDebugRequesterConfiguration.class))
                .withBean(AppContextResolver.class, () -> apps).withBean(IamAuthenticationService.class, () -> iam)
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(ToolDebugRequesterResolver.class);
                    var resolver = context.getBean(ToolDebugRequesterResolver.class);
                    for (long appId : List.of(21L, 22L)) {
                        var app = new AppContext(appId, "app-" + appId, "App", 0L);
                        when(apps.requireAppContext(appId)).thenReturn(app);
                        for (long tenantId : List.of(31L, 32L)) {
                            var current = requester(app, tenantId, 501L);
                            when(iam.createSecurityContext(501L, tenantId, app)).thenReturn(current);
                            assertThat(resolver.resolve(new ToolDebugScope(tenantId, appId, 501L))).isSameAs(current);
                            assertThat(current.sessionId()).isNull();
                        }
                    }
                    var app = apps.requireAppContext(21L);
                    when(iam.createSecurityContext(501L, 31L, app)).thenThrow(new SecurityException("membership revoked"));
                    assertThatThrownBy(() -> resolver.resolve(new ToolDebugScope(31L, 21L, 501L))).hasMessage("membership revoked");
                });
    }

    @Test
    void refusesChangedAppOrRequesterAndDoesNotInstallWithoutIam() {
        var apps = mock(AppContextResolver.class);
        var iam = mock(IamAuthenticationService.class);
        var app = new AppContext(21L, "app-a", "App A", 0L);
        when(apps.requireAppContext(21L)).thenReturn(app);
        when(iam.createSecurityContext(501L, 31L, app)).thenReturn(requester(app, 31L, 502L));
        var resolver = new RequestedByToolDebugContextResolver(apps, iam);
        assertThatThrownBy(() -> resolver.resolve(new ToolDebugScope(31L, 21L, 501L))).isInstanceOf(SecurityException.class);
        when(apps.requireAppContext(21L)).thenReturn(new AppContext(22L, "app-b", "App B", 0L));
        assertThatThrownBy(() -> resolver.resolve(new ToolDebugScope(31L, 21L, 501L))).isInstanceOf(SecurityException.class);
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(ToolDebugRequesterConfiguration.class))
                .withBean(AppContextResolver.class, () -> apps)
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ToolDebugRequesterResolver.class));
    }

    private static SecurityContext requester(AppContext app, Long tenantId, Long userId) {
        return new SecurityContext(new TenantContext(tenantId, "tenant", "ORGANIZATION", "Tenant", 0L), app,
                new SecurityActor(PrincipalType.SYS_USER, userId, "User", "INTERNAL"), Set.of(),
                Set.of("file-parsing:tool-debug:execute"), List.of(), "tool-debug-worker");
    }
}

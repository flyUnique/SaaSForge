package io.saasforge.reporting.adapter.iam;

import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.application.IamTenantAccessDeniedException;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.common.ReportingEventContexts;
import io.saasforge.event.model.StandardEventContext;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;

class IamReportExecutionContextAdapterTest {
    private static final AppContext REGISTERED = new AppContext(1L, "platform", "Platform Console", 5L);

    @ParameterizedTest
    @ValueSource(longs = {2L, 3L})
    void reloadedRegisteredAppFlowsIntoAStandardConsumableReportingEvent(Long appId) {
        IamAuthenticationService authentication = mock(IamAuthenticationService.class);
        AppContext registered = new AppContext(appId, "registered-" + appId, "Registered App " + appId, appId + 5L);
        when(authentication.createSecurityContext(any(), any(), any())).thenAnswer(call ->
                context(call.getArgument(0), call.getArgument(1), call.getArgument(2)));
        IamReportExecutionContextAdapter adapter = new IamReportExecutionContextAdapter(authentication, requested -> {
            assertThat(requested).isEqualTo(appId);
            return registered;
        });

        SecurityContext reloaded = appId == 2L
                ? adapter.reload(17L, 10L, appId, registered.appCode())
                : adapter.reloadAndAuthorize(appId, registered.appCode(), 10L, 17L);
        StandardEventContext consumed = StandardEventContext.from(
                ReportingEventContexts.from(reloaded).values(), requested -> {
                    assertThat(requested).isEqualTo(appId);
                    return registered;
                });

        assertThat(consumed.sourceAppContext()).isEqualTo(registered);
        assertThat(consumed.tenantId()).isEqualTo(10L);
        assertThat(reloaded.appContext()).isSameAs(registered);
        verify(authentication).createSecurityContext(17L, 10L, registered);
    }

    @Test
    void reloadBuildsTheTrustedAppContextAndReturnsTheExactIdentity() {
        IamAuthenticationService authentication = mock(IamAuthenticationService.class);
        SecurityContext expected = context(17L, 10L, REGISTERED);
        when(authentication.createSecurityContext(17L, 10L, REGISTERED)).thenReturn(expected);
        IamReportExecutionContextAdapter adapter = new IamReportExecutionContextAdapter(authentication, appId -> REGISTERED);

        assertThat(adapter.reload(17L, 10L, 1L, "platform")).isSameAs(expected);
        verify(authentication).createSecurityContext(17L, 10L, REGISTERED);
    }

    @Test
    void reloadRejectsAnIamContextWhoseIdentityDoesNotMatch() {
        IamAuthenticationService authentication = mock(IamAuthenticationService.class);
        when(authentication.createSecurityContext(17L, 10L, REGISTERED))
                .thenReturn(context(18L, 10L, REGISTERED));

        assertThatThrownBy(() -> new IamReportExecutionContextAdapter(authentication, appId -> REGISTERED)
                .reload(17L, 10L, 1L, "platform"))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessage("REPORT_SECURITY_CONTEXT_CHANGED");
    }

    @Test
    void inactiveIamIdentityIsMappedToAStableSecurityChange() {
        IamAuthenticationService authentication = mock(IamAuthenticationService.class);
        when(authentication.createSecurityContext(17L, 10L, REGISTERED))
                .thenThrow(new IamTenantAccessDeniedException());

        assertThatThrownBy(() -> new IamReportExecutionContextAdapter(authentication, appId -> REGISTERED)
                .reload(17L, 10L, 1L, "platform"))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessage("REPORT_SECURITY_CONTEXT_CHANGED");
    }

    @Test
    void persistedAppCodeMustStillMatchTheRegisteredAppBeforeIamReload() {
        IamAuthenticationService authentication = mock(IamAuthenticationService.class);
        var adapter = new IamReportExecutionContextAdapter(authentication, appId -> REGISTERED);
        assertThatThrownBy(() -> adapter.reload(17L, 10L, 1L, "other-app"))
                .isInstanceOf(ReportingRuntimeException.class).hasMessage("REPORT_SECURITY_CONTEXT_CHANGED");
        verifyNoInteractions(authentication);
    }

    @Test
    void anUnavailableAppCannotFallBackToThePersistedCodeOrAnotherApp() {
        IamAuthenticationService authentication = mock(IamAuthenticationService.class);
        AppContextResolver applications = mock(AppContextResolver.class);
        when(applications.requireAppContext(1L)).thenThrow(new IllegalArgumentException("App is unavailable"));
        assertThatThrownBy(() -> new IamReportExecutionContextAdapter(authentication, applications)
                .reload(17L, 10L, 1L, "platform"))
                .isInstanceOf(ReportingRuntimeException.class).hasMessage("REPORT_SECURITY_CONTEXT_CHANGED");
        verifyNoInteractions(authentication);
    }

    @Test
    void aResolverReturningAnotherAppIsRejectedBeforeIamReload() {
        IamAuthenticationService authentication = mock(IamAuthenticationService.class);
        var adapter = new IamReportExecutionContextAdapter(authentication,
                appId -> new AppContext(2L, "platform", "Another App", 5L));
        assertThatThrownBy(() -> adapter.reload(17L, 10L, 1L, "platform"))
                .isInstanceOf(ReportingRuntimeException.class).hasMessage("REPORT_SECURITY_CONTEXT_CHANGED");
        verifyNoInteractions(authentication);
    }

    @Test
    void iamCannotReplaceTheResolvedAppVersionOrName() {
        IamAuthenticationService authentication = mock(IamAuthenticationService.class);
        when(authentication.createSecurityContext(17L, 10L, REGISTERED)).thenReturn(
                context(17L, 10L, new AppContext(1L, "platform", "platform", 0L)));
        assertThatThrownBy(() -> new IamReportExecutionContextAdapter(authentication, appId -> REGISTERED)
                .reload(17L, 10L, 1L, "platform"))
                .isInstanceOf(ReportingRuntimeException.class).hasMessage("REPORT_SECURITY_CONTEXT_CHANGED");
    }

    private static SecurityContext context(Long principalId, Long tenantId, AppContext appContext) {
        return new SecurityContext(new TenantContext(tenantId, "tenant", "ADMIN", "Tenant", 0),
                appContext, Set.of(tenantId),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, principalId, "User", "INTERNAL"),
                Set.of(), Set.of("report:execution:run"), List.of(), null, Set.of(), Set.of(),
                "trace", io.saasforge.security.AuthenticationMethod.BEARER, null);
    }
}

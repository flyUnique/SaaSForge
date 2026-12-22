package io.saasforge.app.auth.dingtalk;

import io.saasforge.app.auth.application.SysUserLoginIssuanceService;
import io.saasforge.app.auth.client.AppClientContext;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.security.AppContext;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DingtalkLoginApplicationServiceTest {
    private static final AppClientContext CLIENT = new AppClientContext(
            new AppContext(41L, "platform", "Platform", 0L), "platform-admin-web", RefreshClientType.ADMIN_WEB);
    private static final DirectorySourceKey SOURCE = new DirectorySourceKey("employees", "dingtalk-directory");
    private static final DingtalkSsoPolicy POLICY = new DingtalkSsoPolicy(41L, 7L, "tenant-a", "tenant-a-dingtalk",
            "platform-admin-web", SOURCE, URI.create("https://sso.example.test/login-ding.html#/login"),
            URI.create("https://api.example.test/"), URI.create("https://console.example.test/login/external/dingtalk/callback"),
            "saasforge", "synthetic-external-app");

    @Test
    void exposesTenantLoginEntriesAndBindsStartToSelectedEntry() {
        var attempts = mock(ExternalLoginAttemptService.class);
        var issuance = mock(SysUserLoginIssuanceService.class);
        var registry = new DingtalkSsoPolicyRegistry(List.of(POLICY));
        var expiresAt = Instant.now().plusSeconds(600);
        when(attempts.start(CLIENT, "b".repeat(64), "tenant-a-dingtalk"))
                .thenReturn(new StartedExternalLogin(URI.create("https://sso.example.test/scan"), expiresAt));
        var service = new DingtalkLoginApplicationService(attempts, issuance, registry);

        assertThat(service.loginEntries(CLIENT)).singleElement().satisfies(entry -> {
            assertThat(entry.code()).isEqualTo("tenant-a-dingtalk");
            assertThat(entry.tenantCode()).isEqualTo("tenant-a");
        });
        assertThat(service.start(CLIENT, "b".repeat(64), "tenant-a-dingtalk").authorizationUri())
                .hasToString("https://sso.example.test/scan");
        verify(attempts).start(CLIENT, "b".repeat(64), "tenant-a-dingtalk");
    }

    @Test
    void exchangesIntoTheTenantPersistedOnTheLoginAttempt() {
        var attempts = mock(ExternalLoginAttemptService.class);
        var issuance = mock(SysUserLoginIssuanceService.class);
        var service = new DingtalkLoginApplicationService(attempts, issuance, new DingtalkSsoPolicyRegistry(List.of(POLICY)));
        var expiry = Instant.now().plusSeconds(300);
        var attempt = new ExternalLoginAttempt(8L, 41L, 7L, "platform-admin-web", SOURCE, "A".repeat(43),
                "b".repeat(64), ExternalLoginAttempt.Status.TOKEN_VERIFIED, "dingtalk-start:8", Instant.now(), expiry,
                99L, 100L, 3L, Instant.now(), expiry, "c".repeat(64), Instant.now().plusSeconds(60), null, null, 1L);
        when(attempts.consume(CLIENT, "C".repeat(43), "V".repeat(43))).thenReturn(attempt);

        service.exchange(CLIENT, "C".repeat(43), "V".repeat(43));

        verify(issuance).completeForTenant(eq(100L), eq(CLIENT), eq(7L),
                eq(SessionAuthenticationOrigin.externalIdentity(SOURCE.sourceCode(), 99L, 3L)), eq(expiry));
    }

    @Test
    void requiresAnExplicitEntryWhenTheClientHasMultipleTenantBindings() {
        var second = new DingtalkSsoPolicy(41L, 8L, "tenant-b", "tenant-b-dingtalk", "platform-admin-web",
                new DirectorySourceKey("employees", "dingtalk-directory"), POLICY.scanPageUri(), POLICY.callbackBaseUri(),
                POLICY.frontendCallbackUri(), POLICY.channel(), POLICY.externalAppId());
        var service = new DingtalkLoginApplicationService(mock(ExternalLoginAttemptService.class),
                mock(SysUserLoginIssuanceService.class), new DingtalkSsoPolicyRegistry(List.of(POLICY, second)));

        assertThatThrownBy(() -> service.start(CLIENT, "b".repeat(64)))
                .isInstanceOf(RuntimeException.class);
    }
}

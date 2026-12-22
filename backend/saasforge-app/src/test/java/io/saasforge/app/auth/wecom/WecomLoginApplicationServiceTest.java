package io.saasforge.app.auth.wecom;

import io.saasforge.app.auth.application.AdminLoginOutcome;
import io.saasforge.app.auth.application.SysUserLoginIssuanceService;
import io.saasforge.app.auth.client.AppClientContext;
import io.saasforge.app.auth.dingtalk.ExternalLoginAttempt;
import io.saasforge.app.auth.dingtalk.ExternalLoginAttemptService;
import io.saasforge.app.auth.external.ExternalLoginVerifiedIdentity;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.security.AppContext;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import org.mockito.ArgumentCaptor;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WecomLoginApplicationServiceTest {
    private static final AppClientContext CLIENT = new AppClientContext(
            new AppContext(41L, "platform", "Platform", 0L), "platform-admin-web", RefreshClientType.ADMIN_WEB);
    private static final DirectorySourceKey SOURCE = new DirectorySourceKey("wecom-employees", "wecom-directory");
    private static final WecomSsoPolicy POLICY = new WecomSsoPolicy(41L, 1L, "tenant-a", "tenant-a-wecom", "platform-admin-web", SOURCE,
            URI.create("https://api.example.test/"), URI.create("https://console.example.test/login/external/wecom/callback"),
            "corp-fixture", "1000001", "secret-fixture");

    @Test
    void createsOfficialQrUrlWithOpaqueAttemptState() {
        var attempts = mock(ExternalLoginAttemptService.class);
        var registry = new WecomSsoPolicyRegistry(List.of(POLICY));
        var issuance = mock(SysUserLoginIssuanceService.class);
        var gateway = mock(WecomLoginGateway.class);
        var requestedAt = Instant.now();
        var attempt = new ExternalLoginAttempt(7L, 41L, 1L, "platform-admin-web", SOURCE, "A".repeat(43), "b".repeat(64),
                ExternalLoginAttempt.Status.CREATED, "wecom-start:7", requestedAt, requestedAt.plusSeconds(600),
                null, null, null, null, null, null, null, null, null, 0L);
        when(attempts.create(CLIENT, "b".repeat(64), POLICY, "wecom-start")).thenReturn(attempt);

        var started = new WecomLoginApplicationService(attempts, issuance, registry, gateway).start(CLIENT, "b".repeat(64));

        assertThat(started.authorizationUri().getHost()).isEqualTo("open.work.weixin.qq.com");
        assertThat(started.authorizationUri().getRawQuery()).contains("appid=corp-fixture", "agentid=1000001", "state=" + "A".repeat(43));
        assertThat(started.authorizationUri().getRawQuery()).contains("api%2Fv1%2Fauth%2Fexternal%2Fwecom%2Fcallback");
    }

    @Test
    void requiresStateAndPassesProviderCodeThroughTheCommonAttemptService() {
        var attempts = mock(ExternalLoginAttemptService.class);
        var registry = new WecomSsoPolicyRegistry(List.of(POLICY));
        var issuance = mock(SysUserLoginIssuanceService.class);
        var gateway = mock(WecomLoginGateway.class);
        var redirect = URI.create("https://console.example.test/login/external/wecom/callback?code=" + "C".repeat(43));
        when(attempts.policyForAttempt("A".repeat(43))).thenReturn(POLICY);
        when(gateway.resolve(POLICY, "provider-code")).thenReturn(new ExternalLoginVerifiedIdentity(SOURCE, "alice", Instant.now().plusSeconds(300)));
        when(attempts.callback(any(), any(ExternalLoginVerifiedIdentity.class), any())).thenReturn(redirect);
        var service = new WecomLoginApplicationService(attempts, issuance, registry, gateway);

        assertThat(service.callback("A".repeat(43), Map.of("code", "provider-code", "state", "A".repeat(43))))
                .isEqualTo(redirect);
        var captured = ArgumentCaptor.forClass(ExternalLoginVerifiedIdentity.class);
        verify(attempts).callback(eq("A".repeat(43)), captured.capture(), eq("WECOM_CALLBACK_FAILED"));
        assertThat(captured.getValue().sourceKey()).isEqualTo(SOURCE);
        assertThat(captured.getValue().externalUuid()).isEqualTo("alice");
    }

    @Test
    void rejectsMissingOrMismatchedStateBeforeProviderExchange() {
        var attempts = mock(ExternalLoginAttemptService.class);
        var service = new WecomLoginApplicationService(attempts, mock(SysUserLoginIssuanceService.class),
                new WecomSsoPolicyRegistry(List.of(POLICY)), mock(WecomLoginGateway.class));

        assertThatThrownBy(() -> service.callback("A".repeat(43), Map.of("code", "provider-code")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.callback("A".repeat(43), Map.of("code", "provider-code", "state", "other")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void exchangesIntoTheTenantBoundByTheLoginAttempt() {
        var attempts = mock(ExternalLoginAttemptService.class);
        var issuance = mock(SysUserLoginIssuanceService.class);
        var registry = new WecomSsoPolicyRegistry(List.of(POLICY));
        var service = new WecomLoginApplicationService(attempts, issuance, registry, mock(WecomLoginGateway.class));
        var expiry = Instant.now().plusSeconds(300);
        var attempt = new ExternalLoginAttempt(8L, 41L, 7L, "platform-admin-web", SOURCE, "A".repeat(43),
                "b".repeat(64), ExternalLoginAttempt.Status.TOKEN_VERIFIED, "wecom-start:8", Instant.now(), expiry,
                99L, 100L, 3L, Instant.now(), expiry, "c".repeat(64), Instant.now().plusSeconds(60), null, null, 1L);
        when(attempts.consume(CLIENT, "C".repeat(43), "V".repeat(43))).thenReturn(attempt);

        service.exchange(CLIENT, "C".repeat(43), "V".repeat(43));

        verify(issuance).completeForTenant(eq(100L), eq(CLIENT), eq(7L),
                eq(SessionAuthenticationOrigin.externalIdentity(SOURCE.sourceCode(), 99L, 3L)), eq(expiry));
    }
}

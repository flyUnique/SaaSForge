package io.saasforge.app.externalautomation.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.externalautomation.application.CreateExternalSiteAccountCommand;
import io.saasforge.externalautomation.application.ExternalAuthChallengeService;
import io.saasforge.externalautomation.application.ExternalAuthChallengeView;
import io.saasforge.externalautomation.application.ExternalCollectionTaskService;
import io.saasforge.externalautomation.application.ExternalSiteAccountPage;
import io.saasforge.externalautomation.application.ExternalSiteAccountService;
import io.saasforge.externalautomation.application.ExternalSiteAccountView;
import io.saasforge.externalautomation.application.UpdateExternalSiteAccountCommand;
import io.saasforge.externalautomation.port.ExternalSiteAccountFilter;
import io.saasforge.externalautomation.core.ExternalAuthChallengeStatus;
import io.saasforge.externalautomation.core.ExternalAuthChallengeType;
import io.saasforge.externalautomation.core.ExternalAuthMode;
import io.saasforge.externalautomation.core.ExternalSiteAccountStatus;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = {
                ExternalSiteAccountController.class,
                ExternalAuthChallengeController.class,
                ExternalCollectionTaskController.class
        },
        properties = {
                "saasforge.auth.token-secret=external-automation-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m",
                "saasforge.external-automation.enabled=true"
        }
)
class ExternalAutomationWebMvcTest extends AbstractWebMvcSliceTest {

    @MockitoBean private ExternalSiteAccountService externalSiteAccountService;
    @MockitoBean private ExternalAuthChallengeService externalAuthChallengeService;
    @MockitoBean private ExternalCollectionTaskService externalCollectionTaskService;

    @Test
    void accountSummaryExposesExplicitTypedOwnership() throws Exception {
        when(externalSiteAccountService.get(any(), eq(2001L))).thenReturn(new ExternalSiteAccountView(2001L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), "mock", "Account", "a***", ExternalAuthMode.PASSWORD, Map.of(), ExternalSiteAccountStatus.ACTIVE, 41L, 301L, 1L, new io.saasforge.externalautomation.core.CredentialIdentity(41L, 1, 1), null, false, 1L, Instant.parse("2026-07-12T00:00:00Z"), Instant.parse("2026-07-12T00:00:00Z")));

        mockMvc.perform(get("/api/v1/external-site-accounts/2001")
                        .header("Authorization", "Bearer " + token(externalAdminContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accountId").value("2001"))
                .andExpect(jsonPath("$.data.ownerId").value("5001"))
                .andExpect(jsonPath("$.data.currentCredentialIdentity.credentialId").value("41"))
                .andExpect(jsonPath("$.data.currentCredentialIdentity.materialVersion").value("1"))
                .andExpect(jsonPath("$.data.accountBindingGeneration").value("1"))
                .andExpect(jsonPath("$.data.versionNo").value("1"))
                .andExpect(jsonPath("$.data.companyId").doesNotExist());
    }

    @Test
    void replacingAReferenceRequiresAnExplicitAccountCasBeforeCallingTheService() throws Exception {
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/v1/external-site-accounts/2001/credentials")
                        .header("Authorization","Bearer "+token(externalAdminContext())).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credentialId\":\"41\"}"))
                .andExpect(status().isBadRequest());
        org.mockito.Mockito.verifyNoInteractions(externalSiteAccountService);
    }

    @Test
    void accountCreatePassesCurrentTenantAndNeverReturnsCredential() throws Exception {
        when(externalSiteAccountService.create(any())).thenReturn(accountView());

        mockMvc.perform(post("/api/v1/external-site-accounts")
                        .header("Authorization", "Bearer " + token(externalAdminContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"ownerType":"CUSTOMER","ownerId":"5001","siteCode":"mock","accountAlias":"主账号","loginId":"alice",
                                 "authMode":"PASSWORD","credentialId":"41","siteProfile":{"mode":"mfa"}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.accountId").value("2001"))
                .andExpect(jsonPath("$.data.accountDisplayMask").value("a***"))
                .andExpect(jsonPath("$.data.siteProfile.mode").value("mfa"))
                .andExpect(jsonPath("$.data.credential").doesNotExist());

        ArgumentCaptor<CreateExternalSiteAccountCommand> captor = ArgumentCaptor.forClass(CreateExternalSiteAccountCommand.class);
        verify(externalSiteAccountService).create(captor.capture());
        assertThat(captor.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(captor.getValue().credentialId()).isEqualTo(41L);
    }

    @Test
    void accountCreateRequiresExplicitRegisteredOwner() throws Exception {
        when(externalSiteAccountService.create(any())).thenReturn(publicAccountView());

        mockMvc.perform(post("/api/v1/external-site-accounts")
                        .header("Authorization", "Bearer " + token(externalAdminContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"ownerType":"SYS_USER","ownerId":"1001","siteCode":"mock","accountAlias":"公共账号","loginId":"alice",
                                 "authMode":"PASSWORD","credentialId":"41","siteProfile":{}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ownerId").value("1001"));

        ArgumentCaptor<CreateExternalSiteAccountCommand> captor = ArgumentCaptor.forClass(CreateExternalSiteAccountCommand.class);
        verify(externalSiteAccountService).create(captor.capture());
        assertThat(captor.getValue().owner().ownerId()).isEqualTo(1001L);
    }

    @Test
    void accountListPassesTypedOwnerAndSiteFilters() throws Exception {
        when(externalSiteAccountService.list(any(), any(), any(Integer.class), any(Integer.class)))
                .thenReturn(new ExternalSiteAccountPage(List.of(accountView()), 1L));

        mockMvc.perform(get("/api/v1/external-site-accounts")
                        .param("ownerType", "CUSTOMER")
                        .param("ownerId", "5001")
                        .param("siteCode", "mock")
                        .param("pageNo", "1")
                        .param("pageSize", "20")
                        .header("Authorization", "Bearer " + token(externalAdminContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].accountId").value("2001"))
                .andExpect(jsonPath("$.data.items[0].siteProfile.mode").value("mfa"));

        ArgumentCaptor<ExternalSiteAccountFilter> captor = ArgumentCaptor.forClass(ExternalSiteAccountFilter.class);
        verify(externalSiteAccountService).list(any(), captor.capture(), any(Integer.class), any(Integer.class));
        assertThat(captor.getValue().owner().ownerId()).isEqualTo(5001L);
        assertThat(captor.getValue().siteCode()).isEqualTo("mock");
    }

    @Test
    void accountUpdateAcceptsSiteProfileJsonNullAndNestedValues() throws Exception {
        when(externalSiteAccountService.update(any())).thenReturn(accountView());

        mockMvc.perform(put("/api/v1/external-site-accounts/2001")
                        .header("Authorization", "Bearer " + token(externalAdminContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"accountAlias":"test1","siteProfile":{"1":"1","2":3,"4":true,"5":null,"6":{"6-1":""},"7":["1","2"]}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        ArgumentCaptor<UpdateExternalSiteAccountCommand> captor = ArgumentCaptor.forClass(UpdateExternalSiteAccountCommand.class);
        verify(externalSiteAccountService).update(captor.capture());
        assertThat(captor.getValue().siteProfile()).containsEntry("5", null);
        assertThat(captor.getValue().siteProfile()).containsEntry("6", Map.of("6-1", ""));
        assertThat(captor.getValue().siteProfile()).containsEntry("7", List.of("1", "2"));
    }

    @Test
    void accountActivatePassesCurrentTenantAndReturnsAccountSummary() throws Exception {
        when(externalSiteAccountService.activate(any(), eq(2001L))).thenReturn(accountView());

        mockMvc.perform(post("/api/v1/external-site-accounts/2001/activate")
                        .header("Authorization", "Bearer " + token(externalAdminContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.accountId").value("2001"))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));

        ArgumentCaptor<SecurityContext> captor = ArgumentCaptor.forClass(SecurityContext.class);
        verify(externalSiteAccountService).activate(captor.capture(), eq(2001L));
        assertThat(captor.getValue().tenantId()).isEqualTo(1L);
    }

    @Test
    void accountDeletePassesCurrentTenantAndReturnsEmptySuccess() throws Exception {
        mockMvc.perform(delete("/api/v1/external-site-accounts/2001")
                        .header("Authorization", "Bearer " + token(externalAdminContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").doesNotExist());

        ArgumentCaptor<SecurityContext> captor = ArgumentCaptor.forClass(SecurityContext.class);
        verify(externalSiteAccountService).delete(captor.capture(), eq(2001L));
        assertThat(captor.getValue().tenantId()).isEqualTo(1L);
    }

    @Test
    void scaffoldRejectsCustomerBearerWithoutBusinessAuthenticationAdapter() throws Exception {
        when(externalAuthChallengeService.answer(any(), any(), any(), anyBoolean())).thenReturn(challengeView());

        mockMvc.perform(post("/api/v1/external-auth-challenges/7001/response")
                        .header("Authorization", "Bearer " + tokenWithoutContextResolver(externalCustomerContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"123456\",\"confirmed\":true}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_UNAUTHORIZED"));
    }

    private static ExternalSiteAccountView accountView() {
        return new ExternalSiteAccountView(2001L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), "mock", "主账号", "a***", ExternalAuthMode.PASSWORD, Map.of("mode", "mfa"), ExternalSiteAccountStatus.ACTIVE, 41L, 301L, 1L, new io.saasforge.externalautomation.core.CredentialIdentity(41L, 1, 1), null, false, 1L, Instant.parse("2026-07-12T00:00:00Z"), Instant.parse("2026-07-12T00:00:00Z"));
    }

    private static ExternalSiteAccountView publicAccountView() {
        return new ExternalSiteAccountView(2002L, new io.saasforge.externalautomation.core.ExternalAccountOwner("SYS_USER", 1001L), "mock", "公共账号", "a***", ExternalAuthMode.PASSWORD, Map.of(), ExternalSiteAccountStatus.ACTIVE, 41L, 301L, 1L, new io.saasforge.externalautomation.core.CredentialIdentity(41L, 1, 1), null, false, 1L, Instant.parse("2026-07-12T00:00:00Z"), Instant.parse("2026-07-12T00:00:00Z"));
    }

    private static ExternalAuthChallengeView challengeView() {
        return new ExternalAuthChallengeView(7001L, 2001L, 9001L, ExternalAuthChallengeType.SMS, ExternalAuthChallengeStatus.ANSWERED,
                Instant.parse("2026-07-12T00:05:00Z"), 1, Instant.parse("2026-07-12T00:00:00Z"), Instant.parse("2026-07-12T00:00:01Z"));
    }

    private static SecurityContext externalAdminContext() {
        return new SecurityContext(tenantContext(),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L), new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN), Set.of(SecurityRoles.SUPER_ADMIN),
                List.of(new SecurityDataScope("external-automation:account", DataScopeType.ALL, null)), "trace-test");
    }

    private static SecurityContext externalCustomerContext() {
        return new SecurityContext(tenantContext(),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L), new io.saasforge.security.SecurityActor(PrincipalType.CUSTOMER, 5001L, "Customer", null),
                Set.of(), Set.of(), List.of(), "trace-test");
    }

    private static TenantContext tenantContext() {
        return new TenantContext(1L, "platform-default", "PLATFORM", "Default Platform Tenant", 1L);
    }
}

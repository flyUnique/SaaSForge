package io.saasforge.app.credential.web;

import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialKind;
import io.saasforge.credential.core.model.CredentialPage;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.model.CredentialTarget;
import io.saasforge.credential.core.oauth.model.OAuthBrowserPolicy;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.core.service.OAuthTokenService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.credential.port.oauth.OAuthRepository;
import io.saasforge.error.ErrorType;
import io.saasforge.externalautomation.application.ExternalAutomationException;
import io.saasforge.externalautomation.application.ExternalSiteAccountService;
import io.saasforge.externalautomation.application.ExternalSiteAccountView;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(useDefaultFilters = false, includeFilters = @ComponentScan.Filter(
        type = FilterType.REGEX, pattern = "io\\.saasforge\\.app\\.credential\\.web\\.(CredentialController|AppCredentialController|PlatformCredentialController)"))
@Import({CredentialConsoleConfiguration.class, CredentialInputAdvice.class, CredentialWorkspaceWebMvcTest.Console.class})
class CredentialWorkspaceWebMvcTest extends AbstractWebMvcSliceTest {
    private static final String APP = "/api/v1/app-credentials";
    private static final String PLATFORM = "/api/v1/platform-credentials";
    private static final String TENANT = "/api/v1/credentials";
    private static final long ID = 9007199254740993L;
    private static final String MATERIAL = "{\"kind\":\"BEARER_TOKEN\",\"token\":\"synthetic-material\"}";
    private static final String CREATE = "{\"code\":\"sample\",\"name\":\"Sample\",\"material\":" + MATERIAL + "}";
    private static final Instant NOW = Instant.parse("2026-11-09T00:00:00Z");
    private static final CredentialScope APP_ONE = CredentialScope.app(11L);
    private static final CredentialScope GLOBAL = CredentialScope.global();
    private static final String FIXTURE_CONNECTION = "FIXTURE_CONNECTION";

    @MockitoBean CredentialManagementService records;
    @MockitoBean OAuthBrowserPolicy oauthBrowser;
    @MockitoBean CredentialBindingRepository bindings;
    @MockitoBean ExternalSiteAccountService accounts;
    @MockitoBean CredentialRepository repository;
    @MockitoBean CredentialBindingService bindingService;
    @MockitoBean CredentialUnitOfWork transactions;
    @MockitoBean OAuthTokenService oauthTokens;
    @MockitoBean OAuthRepository oauth;
    @MockitoBean FixtureConnectionRead connectionRead;

    @BeforeEach
    void setupRecords() {
        when(records.page(any(), any())).thenAnswer(invocation -> {
            var query = invocation.getArgument(1, io.saasforge.credential.core.model.CredentialQuery.class);
            return new CredentialPage(List.of(record(query.scope(), 0)), 1, 1, 20);
        });
        when(records.page(any(io.saasforge.credential.core.model.CredentialQuery.class)))
                .thenReturn(new CredentialPage(List.of(), 0, 1, 20));
        when(records.get(any(), any(), eq(ID))).thenAnswer(invocation -> {
            var scope = invocation.getArgument(1, CredentialScope.class);
            if (!scope.equals(APP_ONE) && !scope.equals(GLOBAL)) {
                throw new CredentialException(ErrorType.NOT_FOUND, "CREDENTIAL_NOT_FOUND");
            }
            return record(scope, 0);
        });
        when(records.create(any(), any())).thenAnswer(invocation -> record(
                invocation.getArgument(1, io.saasforge.credential.core.service.CreateCredentialCommand.class).scope(), 0));
        when(records.rotate(any(), any())).thenAnswer(invocation -> {
            var command = invocation.getArgument(1, io.saasforge.credential.core.service.RotateCredentialCommand.class);
            if (command.expectedVersion() != 0) throw new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_CAS_CONFLICT");
            return record(command.scope(), 1);
        });
    }

    @Test
    void appAdminCreatesAndRotatesWithTrustedAppAndStringCas() throws Exception {
        String token = bearer(user(11L, "ADMIN", false, "credential:app-record:read",
                "credential:app-record:write", "credential:app-record:rotate"));
        mockMvc.perform(post(APP).header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(CREATE))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value(Long.toString(ID)))
                .andExpect(jsonPath("$.data.versionNo").value("0")).andExpect(jsonPath("$.data.material").doesNotExist());
        mockMvc.perform(post(APP + "/" + ID + "/versions").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"versionNo\":\"0\",\"material\":" + MATERIAL + "}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.versionNo").value("1"));
        mockMvc.perform(post(APP + "/" + ID + "/versions").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"versionNo\":0,\"material\":" + MATERIAL + "}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post(APP + "/" + ID + "/versions").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"versionNo\":\"1\",\"material\":" + MATERIAL + "}"))
                .andExpect(status().isConflict());
        org.mockito.Mockito.verify(records).create(any(), org.mockito.ArgumentMatchers.argThat(command -> command.scope().equals(APP_ONE)));
    }

    @Test
    void malformedNativeMaterialNeverEchoesAValueFromTheRequest() throws Exception {
        String token = bearer(user(11L, "ADMIN", false, "credential:app-record:read", "credential:app-record:write"));
        String invalid = """
                {"code":"invalid-cloud","name":"Invalid cloud","material":{"kind":"CLOUD_ACCESS_KEY",
                 "vendor":"ALIYUN","accessKeyId":"synthetic-access-id","secretAccessKey":"synthetic-secret-key",
                 "sessionToken":"synthetic-session-token","expiresAt":"synthetic-malformed-value"}}
                """;
        var response = mockMvc.perform(post(APP).header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content(invalid))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.message").value("凭据请求格式无效"))
                .andReturn().getResponse().getContentAsString();
        org.assertj.core.api.Assertions.assertThat(response)
                .doesNotContain("synthetic-access-id", "synthetic-secret-key", "synthetic-session-token", "synthetic-malformed-value");
    }

    @Test
    void nativeAesMaterialIsWriteOnlyAndRequiresAnExactKey() throws Exception {
        String token = bearer(user(11L, "ADMIN", false, "credential:app-record:write"));
        String keyBase64 = java.util.Base64.getEncoder().encodeToString(new byte[32]);
        String request = """
                {"code":"aes-test","name":"AES test","material":{"kind":"AES_256_GCM_KEY","keyBase64":"%s"}}
                """;
        var response = mockMvc.perform(post(APP).header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content(request.formatted(keyBase64)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.material").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        org.assertj.core.api.Assertions.assertThat(response).doesNotContain(keyBase64, "keyBase64");
        org.mockito.Mockito.verify(records).create(any(), org.mockito.ArgumentMatchers.argThat(command ->
                command.scope().equals(APP_ONE)
                        && command.material() instanceof io.saasforge.credential.core.model.CredentialMaterial.Aes256GcmKey aes
                        && keyBase64.equals(aes.keyBase64())));

        String invalid = "synthetic-invalid-aes-material";
        var error = mockMvc.perform(post(APP).header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content(request.formatted(invalid)))
                .andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString();
        org.assertj.core.api.Assertions.assertThat(error).doesNotContain(invalid);
    }

    @Test
    void scopeRestrictionsAreIndependentAndProtectGuessedIds() throws Exception {
        String ordinary = bearer(user(11L, "ORGANIZATION", false, "credential:app-record:read"));
        mockMvc.perform(get(APP).header("Authorization", ordinary)).andExpect(status().isForbidden());
        String appAdmin = bearer(user(11L, "ADMIN", false, "credential:app-record:read", "credential:platform-record:read"));
        mockMvc.perform(get(APP + "/" + ID).header("Authorization", appAdmin)).andExpect(status().isOk());
        mockMvc.perform(get(PLATFORM).header("Authorization", appAdmin)).andExpect(status().isForbidden());
        String otherApp = bearer(user(12L, "ADMIN", false, "credential:app-record:read"));
        mockMvc.perform(get(APP + "/" + ID).header("Authorization", otherApp)).andExpect(status().isNotFound());
        String platformAdmin = bearer(user(11L, "ADMIN", true));
        mockMvc.perform(get(PLATFORM + "/" + ID).header("Authorization", platformAdmin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value(Long.toString(ID)));
        mockMvc.perform(post(PLATFORM).header("Authorization", platformAdmin).contentType(MediaType.APPLICATION_JSON).content(CREATE))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value(Long.toString(ID)));
        org.mockito.Mockito.verify(records).create(any(), org.mockito.ArgumentMatchers.argThat(command -> command.scope().equals(GLOBAL)));
        mockMvc.perform(get(TENANT).header("Authorization", bearer(user(11L, "ORGANIZATION", false, "credential:record:read"))))
                .andExpect(status().isOk());
    }

    @Test
    void apiKeysOwnerOverridesAndSharedOauthAreRejectedBeforeWriting() throws Exception {
        String appAdmin = bearer(user(11L, "ADMIN", false, "credential:app-record:read", "credential:app-record:write"));
        mockMvc.perform(get(APP).header("X-API-Key", "unused")).andExpect(status().isForbidden());
        mockMvc.perform(get(APP).header("Authorization", appAdmin).param("appId", "12")).andExpect(status().isBadRequest());
        for (String field : List.of("appId", "tenantId", "ownerScope", "actorId")) {
            mockMvc.perform(post(APP).header("Authorization", appAdmin).contentType(MediaType.APPLICATION_JSON)
                            .content(CREATE.substring(0, CREATE.length() - 1) + ",\"" + field + "\":\"12\"}"))
                    .andExpect(status().isBadRequest());
        }
        mockMvc.perform(post(APP).header("Authorization", appAdmin).contentType(MediaType.APPLICATION_JSON)
                        .content(CREATE.replace(MATERIAL, "{\"kind\":\"OAUTH2_CLIENT\",\"authentication\":\"NONE\"}")))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(APP + "/" + ID + "/oauth-registration").header("Authorization", appAdmin))
                .andExpect(status().isNotFound());
        verifyNoInteractions(records);
    }

    @Test
    void tenantBindingReferencesRequireActualSiteAccessAndKeepTheirLegacyWireShape() throws Exception {
        var owner = new CredentialScope(11L, 21L);
        var actor = MetadataMaintenanceActor.from(user(11L, "ORGANIZATION", false));
        var site = new CredentialBinding(51L, owner, ID, new CredentialConsumerRef("EXTERNAL_SITE_ACCOUNT", 71L),
                "EXTERNAL_LOGIN", "https://partner.example:443", CredentialAuthenticationScheme.USERNAME_PASSWORD,
                1, 1, null, Set.of(), null, CredentialBinding.Status.ACTIVE, 0, actor, NOW, null, null);
        when(records.get(owner, ID)).thenReturn(record(owner, 0));
        when(bindings.forCredential(owner, ID)).thenReturn(List.of(site));
        String path = TENANT + "/" + ID + "/bindings";
        String recordOnly = bearer(user(11L, "ORGANIZATION", false, "credential:record:read"));
        mockMvc.perform(get(path).header("Authorization", recordOnly)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
        verifyNoInteractions(accounts);

        String recordAndSite = bearer(user(11L, "ORGANIZATION", false,
                "credential:record:read", "external-automation:account:read"));
        when(accounts.get(any(), eq(71L))).thenThrow(new ExternalAutomationException(ErrorType.FORBIDDEN,
                "EXTERNAL_ACCOUNT_NOT_OWNED", "fixture account is not owned"));
        mockMvc.perform(get(path).header("Authorization", recordAndSite)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));

        org.mockito.Mockito.doReturn(mock(ExternalSiteAccountView.class)).when(accounts).get(any(), eq(71L));
        mockMvc.perform(get(path).header("Authorization", recordAndSite)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].consumer.id").value("71"))
                .andExpect(jsonPath("$.data[0].targetOrigin").value("https://partner.example:443"))
                .andExpect(jsonPath("$.data[0].targetKind").doesNotExist())
                .andExpect(jsonPath("$.data[0].consumerScope").doesNotExist());
    }

    @Test
    void appBindingReadHidesForeignTenantAndUnregisteredSameOwnerReferences() throws Exception {
        var foreignTenant = scopedBinding(51L, APP_ONE, new CredentialScope(11L, 21L), FIXTURE_CONNECTION, 71L,
                new CredentialTarget(CredentialTarget.Kind.HTTPS, "https://partner.example:443"));
        var sameOwner = scopedBinding(52L, APP_ONE, APP_ONE, "UNREGISTERED_CONNECTION", 72L,
                new CredentialTarget(CredentialTarget.Kind.BROKER, "a".repeat(64)));
        when(bindings.forCredential(APP_ONE, ID)).thenReturn(List.of(foreignTenant, sameOwner));
        when(connectionRead.mayRead(any(), any(), any())).thenReturn(true);
        String token = bearer(user(11L, "ADMIN", false, "credential:app-record:read", "credential:app-binding:write"));
        mockMvc.perform(get(APP + "/" + ID + "/bindings").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(0));
        verifyNoInteractions(connectionRead);
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(APP + "/" + ID + "/bindings/51")
                .header("Authorization", token)).andExpect(status().isNotFound());
    }

    @Test
    void sharedBindingsExposeMetadataOnlyAfterTheExactOwningResourceReadIsApproved() throws Exception {
        var target = new CredentialTarget(CredentialTarget.Kind.BROKER, "a".repeat(64));
        var approved = scopedBinding(51L, APP_ONE, APP_ONE, FIXTURE_CONNECTION, 71L, target);
        var denied = scopedBinding(52L, APP_ONE, APP_ONE, FIXTURE_CONNECTION, 72L, target);
        when(bindings.forCredential(APP_ONE, ID)).thenReturn(List.of(approved, denied));
        String token = bearer(user(11L, "ADMIN", false, "credential:app-record:read",
                "credential:app-binding:write", "credential:app-material:use"));
        String path = APP + "/" + ID + "/bindings";
        mockMvc.perform(get(path).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(0));

        when(connectionRead.mayRead(argThat(context -> context.appId().equals(11L) && context.tenantId().equals(20L)
                        && context.actor().actorId().equals(101L) && context.sessionId() != null), eq(APP_ONE), eq(71L)))
                .thenReturn(true);
        mockMvc.perform(get(path).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].consumer.id").value("71"))
                .andExpect(jsonPath("$.data[0].targetKind").value("BROKER"))
                .andExpect(jsonPath("$.data[0].fixedMaterialVersion").value("1"))
                .andExpect(jsonPath("$.data[0].target.identity").doesNotExist())
                .andExpect(jsonPath("$.data[0].consumerPolicy").doesNotExist());
    }

    @Test
    void platformBindingReadHidesUnregisteredGlobalReferencesEvenFromSuperAdmin() throws Exception {
        var global = scopedBinding(51L, GLOBAL, GLOBAL, "UNREGISTERED_CONNECTION", 72L,
                new CredentialTarget(CredentialTarget.Kind.HTTPS, "https://partner.example:443"));
        when(bindings.forCredential(GLOBAL, ID)).thenReturn(List.of(global));
        mockMvc.perform(get(PLATFORM + "/" + ID + "/bindings").header("Authorization", bearer(user(11L, "ADMIN", true))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(0));
    }

    @Test
    void tenantBindingReadPreservesHistoricalNonSiteShapeButRequiresAuthorizationForTypedRows() throws Exception {
        var owner = new CredentialScope(11L, 21L);
        var actor = MetadataMaintenanceActor.from(user(11L, "ORGANIZATION", false));
        var legacy = new CredentialBinding(51L, owner, ID, new CredentialConsumerRef("HTTP_ENDPOINT_PROFILE", 71L),
                "HTTP_AUTH", "https://legacy.example:443", CredentialAuthenticationScheme.BEARER,
                1, 1, null, Set.of(), null, CredentialBinding.Status.ACTIVE, 0, actor, NOW, null, null);
        var typed = scopedBinding(52L, owner, owner, "UNREGISTERED_CONNECTION", 72L,
                new CredentialTarget(CredentialTarget.Kind.HTTPS, "https://partner.example:443"));
        when(records.get(owner, ID)).thenReturn(record(owner, 0));
        when(bindings.forCredential(owner, ID)).thenReturn(List.of(legacy, typed));
        mockMvc.perform(get(TENANT + "/" + ID + "/bindings")
                        .header("Authorization", bearer(user(11L, "ORGANIZATION", false, "credential:record:read"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value("51"))
                .andExpect(jsonPath("$.data[0].consumer.id").value("71"))
                .andExpect(jsonPath("$.data[0].targetOrigin").value("https://legacy.example:443"))
                .andExpect(jsonPath("$.data[0].consumerScope").doesNotExist());
    }

    private static CredentialBinding scopedBinding(long id, CredentialScope materialOwner, CredentialScope consumerOwner,
            String consumerType, long consumerId, CredentialTarget target) {
        var actor = MetadataMaintenanceActor.from(user(11L, "ADMIN", false));
        return new CredentialBinding(id, materialOwner, ID, new CredentialConsumerRef(consumerType, consumerId),
                "PUBLISH", target, CredentialAuthenticationScheme.BEARER, 1, 2, null, Set.of(), null,
                CredentialBinding.Status.ACTIVE, 3, actor, NOW, null, null, consumerOwner,
                new CredentialConsumerPolicy(target, 8, "b".repeat(64)), 1L);
    }

    private static SecurityContext user(long appId, String tenantType, boolean superAdmin, String... permissions) {
        return new SecurityContext(new TenantContext("ADMIN".equals(tenantType) ? 20L : 21L, "fixture", tenantType, "Fixture", 0L),
                new AppContext(appId, "app-" + appId, "Fixture App", 0L),
                new SecurityActor(PrincipalType.SYS_USER, 101L, "Fixture Operator", "INTERNAL"),
                superAdmin ? Set.of("SUPER_ADMIN") : Set.of(), Set.of(permissions), List.of(), "test");
    }

    private static CredentialRecord record(CredentialScope scope, long version) {
        var actor = MetadataMaintenanceActor.from(user(11L, "ADMIN", true));
        return new CredentialRecord(ID, scope, "sample", "Sample", CredentialKind.BEARER_TOKEN,
                CredentialStatus.ACTIVE, 1 + version, 1, version, null, actor, NOW, actor, NOW);
    }

    @TestConfiguration
    static class Console {
        @Bean CurrentCredentialUser users(RefreshSessionService sessions, IamAuthenticationService iam, AppContextResolver apps) {
            return new CurrentCredentialUser(sessions, iam, apps);
        }
        @Bean CredentialBindingReferenceReader fixtureConnectionReader(FixtureConnectionRead connectionRead) {
            return new CredentialBindingReferenceReader() {
                @Override public String consumerType() {
                    return FIXTURE_CONNECTION;
                }

                @Override public boolean mayRead(SecurityContext context, CredentialScope owner, Long consumerId) {
                    return connectionRead.mayRead(context, owner, consumerId);
                }
            };
        }
    }

    interface FixtureConnectionRead {
        boolean mayRead(SecurityContext context, CredentialScope owner, Long consumerId);
    }
}

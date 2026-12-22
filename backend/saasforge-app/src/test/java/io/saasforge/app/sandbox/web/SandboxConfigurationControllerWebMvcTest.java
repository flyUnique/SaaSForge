package io.saasforge.app.sandbox.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.sandbox.application.config.SandboxConfigurationService;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.PublishProfileCommand;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.PublishProviderRouteCommand;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.PublishTemplateCommand;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.SandboxConfigActor;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.SandboxConfigCatalogView;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.SandboxProfileConfigView;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.SandboxProviderRouteConfigView;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.SandboxTemplateConfigView;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = SandboxConfigurationController.class,
        properties = "saasforge.sandbox.enabled=true"
)
class SandboxConfigurationControllerWebMvcTest extends AbstractWebMvcSliceTest {

    private static final Instant NOW = Instant.parse("2026-09-04T03:00:00Z");
    private static final String DIGEST = "sha256:" + "a".repeat(64);
    private static final String ROUTE_DIGEST = "sha256:" + "b".repeat(64);

    @MockitoBean
    private SandboxConfigurationService service;

    @Test
    void listsProviderDirectoryAndChecksRouteUsingTrustedScope() throws Exception {
        when(service.providers()).thenReturn(List.of(new SandboxConfigurationService.ProviderView("cloud-function", "v1",
                List.of("APP"),
                List.of(new io.saasforge.sandbox.provider.SandboxProvider.RouteField("functionCode", "托管函数编码", true)),
                "{\"functionCode\":\"sandbox.dispatch\"}", List.of("SANDBOX_CREATE"))));
        when(service.checkRoute(any(), any(), any(), any(), org.mockito.ArgumentMatchers.anyInt(), any(), any(), any(),
                org.mockito.ArgumentMatchers.eq(true), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.isNull()))
                .thenReturn(new SandboxConfigurationService.RouteCheckResult(true, false, "连接失败"));
        mockMvc.perform(get("/api/v1/sandbox/config/providers").header("Authorization", bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].routeFields[0].name").value("functionCode"));
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                        "/api/v1/sandbox/config/provider-routes/test-connection")
                        .header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"metadataScope\":\"APP\",\"templateScope\":\"GLOBAL\",\"templateCode\":\"python\","
                                + "\"templateVersion\":\"1\",\"providerCode\":\"cloud-function\","
                                + "\"protocolVersion\":\"v1\",\"routeSnapshot\":\"{}\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.valid").value(true))
                .andExpect(jsonPath("$.data.healthy").value(false));
        var scope = ArgumentCaptor.forClass(io.saasforge.sandbox.core.scope.SandboxRuntimeScope.class);
        verify(service).checkRoute(scope.capture(), org.mockito.ArgumentMatchers.eq(MetadataScope.APP),
                org.mockito.ArgumentMatchers.eq(MetadataScope.GLOBAL), org.mockito.ArgumentMatchers.eq("python"),
                org.mockito.ArgumentMatchers.eq(1), org.mockito.ArgumentMatchers.eq("cloud-function"),
                org.mockito.ArgumentMatchers.eq("v1"), org.mockito.ArgumentMatchers.eq("{}"),
                org.mockito.ArgumentMatchers.eq(true), any(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.isNull());
        assertThat(scope.getValue().sourceAppId()).isEqualTo(1L);
    }

    @Test
    void requiresConfigManagePermissionForConnectionProbe() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                        "/api/v1/sandbox/config/provider-routes/test-connection")
                        .header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"metadataScope\":\"APP\",\"templateScope\":\"GLOBAL\",\"templateCode\":\"python\","
                                + "\"templateVersion\":\"1\",\"providerCode\":\"cloud-function\","
                                + "\"protocolVersion\":\"v1\",\"routeSnapshot\":\"{}\"}"))
                .andExpect(status().isForbidden());
        org.mockito.Mockito.verifyNoInteractions(service);
    }

    @Test
    void listsSandboxConfigurationCatalogForCurrentApp() throws Exception {
        when(service.catalog(1L)).thenReturn(new SandboxConfigCatalogView(
                List.of(template()),
                List.of(profile()),
                List.of(providerRoute())
        ));

        mockMvc.perform(get("/api/v1/sandbox/config/catalog")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.templates[0].id").value("7101"))
                .andExpect(jsonPath("$.data.templates[0].metadataScope").value("GLOBAL"))
                .andExpect(jsonPath("$.data.templates[0].appId").doesNotExist())
                .andExpect(jsonPath("$.data.templates[0].code").value("file-parse-python"))
                .andExpect(jsonPath("$.data.templates[0].version").value(1))
                .andExpect(jsonPath("$.data.profiles[0].ttlSeconds").value("600"))
                .andExpect(jsonPath("$.data.profiles[0].networkAllowed").value(false))
                .andExpect(jsonPath("$.data.providerRoutes[0].providerCode").value("cloud-function"))
                .andExpect(jsonPath("$.data.providerRoutes[0].routeSnapshot").value("{}"))
                .andExpect(jsonPath("$.data.providerRoutes[0].updatedById").value("1001"));

        verify(service).catalog(1L);
    }

    @Test
    void rejectsCatalogReadWithoutSandboxConfigReadPermission() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));

        mockMvc.perform(get("/api/v1/sandbox/config/catalog")
                        .header("Authorization", bearer()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));
    }

    @Test
    void publishesTemplateWithExplicitGlobalScopeAndCurrentUserActor() throws Exception {
        when(service.publishTemplate(any())).thenReturn(template("python-worker", 2, 0L));
        ArgumentCaptor<PublishTemplateCommand> command = ArgumentCaptor.forClass(PublishTemplateCommand.class);

        mockMvc.perform(put("/api/v1/sandbox/config/templates/python-worker/versions/2")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "metadataScope": "GLOBAL",
                                  "templateSnapshot": "{\\\"runtimeContract\\\":\\\"saasforge-sandbox-runtime-v1\\\",\\\"runtimeFamily\\\":\\\"PYTHON\\\"}",
                                  "enabled": true
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.metadataScope").value("GLOBAL"))
                .andExpect(jsonPath("$.data.appId").doesNotExist())
                .andExpect(jsonPath("$.data.versionNo").value("0"));

        verify(service).publishTemplate(command.capture());
        assertThat(command.getValue()).satisfies(value -> {
            assertThat(value.appId()).isEqualTo(1L);
            assertThat(value.scope()).isEqualTo(MetadataScope.GLOBAL);
            assertThat(value.code()).isEqualTo("python-worker");
            assertThat(value.version()).isEqualTo(2);
            assertThat(value.templateSnapshot()).contains("saasforge-sandbox-runtime-v1");
            assertThat(value.expectedVersionNo()).isNull();
            assertThat(value.actor()).isEqualTo(new SandboxConfigActor(PrincipalType.SYS_USER, 1001L));
        });
    }

    @Test
    void publishesProfileWithVersionedBody() throws Exception {
        when(service.publishProfile(any())).thenReturn(profile("file-parse-medium", 3, 8L, 900L, true, false));
        ArgumentCaptor<PublishProfileCommand> command = ArgumentCaptor.forClass(PublishProfileCommand.class);

        mockMvc.perform(put("/api/v1/sandbox/config/profiles/file-parse-medium/versions/3")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "metadataScope": "GLOBAL",
                                  "ttlSeconds": "900",
                                  "networkAllowed": true,
                                  "backgroundProcessAllowed": false,
                                  "enabled": true,
                                  "expectedVersionNo": "7"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ttlSeconds").value("900"))
                .andExpect(jsonPath("$.data.versionNo").value("8"));

        verify(service).publishProfile(command.capture());
        assertThat(command.getValue().ttlSeconds()).isEqualTo(900L);
        assertThat(command.getValue().expectedVersionNo()).isEqualTo(7L);
        assertThat(command.getValue().networkAllowed()).isTrue();
    }

    @Test
    void publishesProviderRouteWithoutManagedFunctionFields() throws Exception {
        when(service.publishProviderRoute(any())).thenReturn(providerRoute(
                "file-parse-default",
                2,
                4L,
                "{\"functionCode\":\"sandbox.protocol.dispatch\"}"
        ));
        ArgumentCaptor<PublishProviderRouteCommand> command =
                ArgumentCaptor.forClass(PublishProviderRouteCommand.class);

        mockMvc.perform(put("/api/v1/sandbox/config/provider-routes/file-parse-default/versions/2")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "metadataScope": "APP",
                                  "templateScope": "GLOBAL",
                                  "templateCode": "file-parse-python",
                                  "templateVersion": "1",
                                  "providerCode": "cloud-function",
                                  "protocolVersion": "saasforge-cloud-function-v3",
                                  "routeSnapshot": "{\\"functionCode\\":\\"sandbox.protocol.dispatch\\"}",
                                  "enabled": true,
                                  "expectedVersionNo": "3"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.providerCode").value("cloud-function"))
                .andExpect(jsonPath("$.data.protocolVersion").value("saasforge-cloud-function-v3"))
                .andExpect(jsonPath("$.data.routeSnapshot").value("{\"functionCode\":\"sandbox.protocol.dispatch\"}"));

        verify(service).publishProviderRoute(command.capture());
        assertThat(command.getValue()).satisfies(value -> {
            assertThat(value.providerCode()).isEqualTo("cloud-function");
            assertThat(value.scope()).isEqualTo(MetadataScope.APP);
            assertThat(value.templateScope()).isEqualTo(MetadataScope.GLOBAL);
            assertThat(value.templateCode()).isEqualTo("file-parse-python");
            assertThat(value.protocolVersion()).isEqualTo("saasforge-cloud-function-v3");
            assertThat(value.routeSnapshot()).isEqualTo("{\"functionCode\":\"sandbox.protocol.dispatch\"}");
            assertThat(value.expectedVersionNo()).isEqualTo(3L);
        });
    }

    private static SandboxTemplateConfigView template() {
        return template("file-parse-python", 1, 0L);
    }

    private static SandboxTemplateConfigView template(String code, int version, long versionNo) {
        return new SandboxTemplateConfigView(
                7101L,
                MetadataScope.GLOBAL,
                null,
                code,
                version,
                DIGEST,
                "{\"runtimeContract\":\"saasforge-sandbox-runtime-v1\",\"runtimeFamily\":\"PYTHON\"}",
                true,
                NOW,
                NOW,
                NOW,
                versionNo,
                PrincipalType.SYSTEM,
                null,
                PrincipalType.SYS_USER,
                1001L
        );
    }

    private static SandboxProfileConfigView profile() {
        return profile("file-parse-small", 1, 0L, 600L, false, false);
    }

    private static SandboxProfileConfigView profile(
            String code,
            int version,
            long versionNo,
            long ttlSeconds,
            boolean networkAllowed,
            boolean backgroundProcessAllowed
    ) {
        return new SandboxProfileConfigView(
                7201L,
                MetadataScope.GLOBAL,
                null,
                code,
                version,
                DIGEST,
                ttlSeconds,
                networkAllowed,
                backgroundProcessAllowed,
                true,
                NOW,
                NOW,
                NOW,
                versionNo,
                PrincipalType.SYSTEM,
                null,
                PrincipalType.SYS_USER,
                1001L
        );
    }

    private static SandboxProviderRouteConfigView providerRoute() {
        return providerRoute("file-parse-default", 1, 0L, "{}");
    }

    private static SandboxProviderRouteConfigView providerRoute(
            String code,
            int version,
            long versionNo,
            String routeSnapshot
    ) {
        return new SandboxProviderRouteConfigView(
                7301L,
                MetadataScope.GLOBAL,
                null,
                code,
                version,
                MetadataScope.GLOBAL,
                null,
                "file-parse-python",
                1,
                DIGEST,
                "cloud-function",
                "saasforge-cloud-function-v3",
                ROUTE_DIGEST,
                routeSnapshot,
                true,
                NOW,
                NOW,
                NOW,
                versionNo,
                PrincipalType.SYSTEM,
                null,
                PrincipalType.SYS_USER,
                1001L
        );
    }
}

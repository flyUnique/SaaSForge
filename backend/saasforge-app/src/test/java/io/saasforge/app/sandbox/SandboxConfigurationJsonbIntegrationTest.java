package io.saasforge.app.sandbox;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.sandbox.web.SandboxConfigurationController;
import io.saasforge.sandbox.application.config.SandboxConfigurationService;
import io.saasforge.sandbox.application.config.SandboxConfigurationContentConflictException;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.PublishProviderRouteCommand;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.SandboxConfigActor;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.sandbox.port.SandboxConfigurationConflictException;
import io.saasforge.sandbox.port.SandboxConfigurationRepository;
import io.saasforge.sandbox.port.SandboxConfigurationRepository.SandboxProviderRouteDraft;
import io.saasforge.sandbox.port.SandboxConfigurationRepository.SandboxProviderRouteRow;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(classes = SaaSForgeApplication.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "saasforge.redis.enabled=false", "saasforge.messaging.enabled=false",
                "saasforge.ocr.enabled=false", "saasforge.ai.enabled=false", "saasforge.sandbox.enabled=true", "saasforge.sandbox.opensandbox.enabled=true",
                "saasforge.sandbox.credentials.active-key-version=v1",
                "saasforge.sandbox.credentials.keys-by-version.v1="
                        + "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY="
        })
@Import(SandboxApplicationTestConfiguration.class)
class SandboxConfigurationJsonbIntegrationTest {

    private static final AtomicLong IDS = new AtomicLong(9_800_000L);
    private static final String SNAPSHOT = "{\"port\":8080,\"headers\":{\"x-b\":\"b\",\"x-a\":\"a\"}}";
    private static final String DIGEST = "sha256:" + "d".repeat(64);

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private SandboxConfigurationService service;

    @Autowired
    private SandboxConfigurationRepository repository;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean(name = "sandboxDeliveryExecutor")
    private ThreadPoolTaskExecutor sandboxDeliveryExecutor;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clear();
    }

    @Test
    @Transactional
    void catalogToControllerDisablePreservesJsonbSnapshotDigestAndOtherScopes() throws Exception {
        String code = "jsonb-roundtrip";
        var original = seed(MetadataScope.APP, 201L, code);
        var otherApp = seed(MetadataScope.APP, 202L, code);
        var global = seed(MetadataScope.GLOBAL, null, code);
        assertThat(original.routeSnapshot()).isNotEqualTo(SNAPSHOT);
        assertThat(objectMapper.readTree(original.routeSnapshot()).path("port").asInt()).isEqualTo(8080);

        // The existing MVC permission suite covers authentication; here only the verified context is supplied.
        SecurityContextHolder.setContext(new SecurityContext(
                new TenantContext(101L, "config-test", "BUSINESS", "Config test", 1L),
                new AppContext(201L, "config-app-a", "Config app A", 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 901L, "Config actor", "INTERNAL"),
                Set.of(), Set.of(), List.of(), "jsonb-config-roundtrip"));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new SandboxConfigurationController(service, objectMapper))
                .setMessageConverters(new JacksonJsonHttpMessageConverter((tools.jackson.databind.json.JsonMapper) objectMapper)).build();
        String catalog = mvc.perform(get("/api/v1/sandbox/config/catalog")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode catalogRoute = null;
        for (JsonNode route : objectMapper.readTree(catalog).path("data").path("providerRoutes")) {
            if (route.path("id").asLong() == original.id()) {
                catalogRoute = route;
            }
        }
        assertThat(catalogRoute).isNotNull();
        assertThat(catalogRoute.path("routeSnapshot").asText()).isEqualTo(original.routeSnapshot());

        mvc.perform(put("/api/v1/sandbox/config/provider-routes/{code}/versions/1", code)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "metadataScope", "APP", "providerCode", original.providerCode(),
                                "templateScope", original.templateScope().name(),
                                "templateCode", original.templateCode(),
                                "templateVersion", String.valueOf(original.templateVersion()),
                                "protocolVersion", original.protocolVersion(),
                                "routeSnapshot", catalogRoute.path("routeSnapshot").asText(),
                                "enabled", false, "expectedVersionNo", String.valueOf(original.versionNo())))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.enabled").value(false))
                .andExpect(jsonPath("$.data.routeDigest").value(original.routeDigest()));

        var disabled = repository.findProviderRoute(MetadataScope.APP, 201L, code, 1).orElseThrow();
        assertThat(disabled.enabled()).isFalse();
        assertThat(disabled.routeSnapshot()).isEqualTo(original.routeSnapshot());
        assertThat(disabled.routeDigest()).isEqualTo(original.routeDigest());
        assertThat(disabled.providerCode()).isEqualTo(original.providerCode());
        assertThat(disabled.protocolVersion()).isEqualTo(original.protocolVersion());
        assertThat(disabled.versionNo()).isEqualTo(original.versionNo() + 1);
        assertThat(disabled.updatedById()).isEqualTo(901L);
        assertThat(repository.findProviderRoute(MetadataScope.APP, 202L, code, 1)).contains(otherApp);
        assertThat(repository.findProviderRoute(MetadataScope.GLOBAL, null, code, 1)).contains(global);
        assertThatThrownBy(() -> service.publishProviderRoute(disable(201L, code, original.providerCode(),
                original.protocolVersion(), SNAPSHOT, original.versionNo())))
                .isInstanceOf(SandboxConfigurationConflictException.class);
    }

    @Test
    @Transactional
    void refusesConfigMutationOrMissingAppInsteadOfFallingBackToGlobal() {
        String code = "jsonb-protected";
        var original = seed(MetadataScope.APP, 201L, code);
        var global = seed(MetadataScope.GLOBAL, null, code);
        var attempts = List.of(
                disable(201L, code, "other-provider", original.protocolVersion(), SNAPSHOT, 0L),
                disable(201L, code, original.providerCode(), "other-protocol", SNAPSHOT, 0L),
                disable(201L, code, original.providerCode(), original.protocolVersion(),
                        "{\"port\":8080,\"headers\":{\"x-b\":\"changed\",\"x-a\":\"a\"}}", 0L),
                disable(202L, code, original.providerCode(), original.protocolVersion(), SNAPSHOT, 0L));

        for (var command : attempts) {
            assertThatThrownBy(() -> service.publishProviderRoute(command))
                    .isInstanceOfAny(IllegalArgumentException.class, SandboxConfigurationContentConflictException.class);
        }

        assertThat(repository.findProviderRoute(MetadataScope.APP, 201L, code, 1)).contains(original);
        assertThat(repository.findProviderRoute(MetadataScope.APP, 202L, code, 1)).isEmpty();
        assertThat(repository.findProviderRoute(MetadataScope.GLOBAL, null, code, 1)).contains(global);
    }

    private SandboxProviderRouteRow seed(MetadataScope scope, Long appId, String code) {
        repository.upsertProviderRoute(new SandboxProviderRouteDraft(IDS.incrementAndGet(), scope, appId, code, 1,
                scope, appId, "template", 1, DIGEST,
                "unavailable-provider", "unavailable-v1", DIGEST, SNAPSHOT, true, Instant.now(),
                PrincipalType.SYS_USER, 900L), null);
        return repository.findProviderRoute(scope, appId, code, 1).orElseThrow();
    }

    private static PublishProviderRouteCommand disable(long appId, String code, String provider, String protocol,
            String snapshot, long versionNo) {
        return new PublishProviderRouteCommand(appId, MetadataScope.APP, code, 1,
                MetadataScope.APP, "template", 1, provider, protocol, snapshot,
                false, versionNo, new SandboxConfigActor(PrincipalType.SYS_USER, 901L));
    }
}

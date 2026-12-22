package io.saasforge.app.workflow.designer;


import io.saasforge.sandbox.core.metadata.SandboxProfile;
import io.saasforge.sandbox.core.metadata.SandboxProviderRoute;
import io.saasforge.sandbox.core.metadata.SandboxTemplate;
import io.saasforge.sandbox.core.scope.SandboxAppMetadataScope;
import io.saasforge.sandbox.core.scope.SandboxGlobalMetadataScope;
import io.saasforge.sandbox.port.SandboxProfileRepository;
import io.saasforge.sandbox.port.SandboxProviderRouteRepository;
import io.saasforge.sandbox.port.SandboxTemplateRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.workflow.core.runtime.WorkflowLoopReducerRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WorkflowDesignerCatalogServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-30T01:00:00Z");
    private static final String DIGEST = "sha256:" + "a".repeat(64);

    private final SandboxTemplateRepository templates = mock(SandboxTemplateRepository.class);
    private final SandboxProfileRepository profiles = mock(SandboxProfileRepository.class);
    private final SandboxProviderRouteRepository routes = mock(SandboxProviderRouteRepository.class);
    private final ObjectProvider<SandboxTemplateRepository> templateProvider = provider(templates);
    private final ObjectProvider<SandboxProfileRepository> profileProvider = provider(profiles);
    private final ObjectProvider<SandboxProviderRouteRepository> routeProvider = provider(routes);
    private final WorkflowLoopReducerRegistry reducers = WorkflowLoopReducerRegistry.from(Map.of(
            "collect-results", TestWorkflowLoopReducers.declared("collect-results", context -> Map.of())
    ));
    private final ObjectProvider<WorkflowLoopReducerRegistry> reducerProvider = provider(reducers);
    private final WorkflowDesignerCatalogService service = new WorkflowDesignerCatalogService(
            templateProvider,
            profileProvider,
            routeProvider,
            reducerProvider
    );

    @Test
    void combinesOnlyTheTrustedAppAndExplicitGlobalCatalogs() {
        SandboxAppMetadataScope appScope = new SandboxAppMetadataScope(201L);
        when(templates.listEnabledAppTemplates(appScope)).thenReturn(List.of(new SandboxTemplate(
                1L, appScope, "python", 2, DIGEST, templateSnapshot(), true, NOW
        )));
        when(templates.listEnabledGlobalTemplates()).thenReturn(List.of(new SandboxTemplate(
                2L, new SandboxGlobalMetadataScope(), "python", 1, DIGEST, templateSnapshot(), true, NOW
        )));
        when(profiles.listAppProfiles(appScope)).thenReturn(List.of(new SandboxProfile(
                3L, appScope, "standard", 1, DIGEST, Duration.ofHours(1), false, false, true, NOW
        )));
        when(profiles.listGlobalProfiles()).thenReturn(List.of());
        when(routes.listEnabledAppRoutes(appScope)).thenReturn(List.of());
        when(routes.listEnabledGlobalRoutes()).thenReturn(List.of(new SandboxProviderRoute(
                4L,
                new SandboxGlobalMetadataScope(),
                "default-route",
                1,
                new SandboxGlobalMetadataScope(),
                "python",
                1,
                DIGEST,
                "local",
                "v1",
                DIGEST,
                "{\"secret\":\"must-not-leak\"}",
                true,
                NOW
        )));

        WorkflowDesignerCatalogService.WorkflowDesignerCatalog catalog = service.catalog(context(201L), io.saasforge.metadata.MetadataScope.TENANT);

        assertThat(catalog.sandboxTemplates())
                .extracting(
                        WorkflowDesignerCatalogService.CatalogReference::scope,
                        WorkflowDesignerCatalogService.CatalogReference::code,
                        WorkflowDesignerCatalogService.CatalogReference::version
                )
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("GLOBAL", "python", 1),
                        org.assertj.core.groups.Tuple.tuple("APP", "python", 2)
                );
        assertThat(catalog.sandboxProfiles()).singleElement()
                .extracting(WorkflowDesignerCatalogService.CatalogReference::scope)
                .isEqualTo("APP");
        assertThat(catalog.sandboxProviderRoutes()).singleElement()
                .satisfies(reference -> assertThat(reference.toString())
                        .doesNotContain("sha256", "secret", "local"));
        assertThat(catalog.loopReducerKeys()).containsExactly("collect-results");

        verify(templates).listEnabledAppTemplates(appScope);
        verify(profiles).listAppProfiles(appScope);
        verify(routes).listEnabledAppRoutes(appScope);
    }

    @Test
    void returnsEmptySectionsWhenOptionalDesignerCatalogsAreNotInstalled() {
        WorkflowDesignerCatalogService optionalService = new WorkflowDesignerCatalogService(
                emptyProvider(),
                emptyProvider(),
                emptyProvider(),
                emptyProvider()
        );

        WorkflowDesignerCatalogService.WorkflowDesignerCatalog catalog = optionalService.catalog(context(201L), io.saasforge.metadata.MetadataScope.TENANT);

        assertThat(catalog.sandboxTemplates()).isEmpty();
        assertThat(catalog.sandboxProfiles()).isEmpty();
        assertThat(catalog.sandboxProviderRoutes()).isEmpty();
        assertThat(catalog.loopReducerKeys()).isEmpty();
    }

    private static SecurityContext context(Long appId) {
        return new SecurityContext(
                new TenantContext(101L, "tenant", "BUSINESS", "Tenant", 1L),
                new AppContext(appId, "app-" + appId, "App " + appId, 1L),
                Set.of(101L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 901L, "Designer", "INTERNAL"),
                Set.of("ADMIN"),
                Set.of("workflow:template:edit"),
                List.of(),
                null,
                Set.of(),
                Set.of(),
                "trace-catalog",
                AuthenticationMethod.BEARER
        );
    }

    private static String templateSnapshot() {
        return "{\"runtimeContract\":\"saasforge-sandbox-runtime-v1\",\"runtimeFamily\":\"PYTHON\"}";
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T value) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(value);
        return provider;
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> emptyProvider() {
        return mock(ObjectProvider.class);
    }
}

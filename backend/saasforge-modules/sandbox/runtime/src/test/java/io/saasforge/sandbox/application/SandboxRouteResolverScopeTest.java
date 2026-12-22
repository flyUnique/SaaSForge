package io.saasforge.sandbox.application;


import io.saasforge.sandbox.core.metadata.SandboxProfile;
import io.saasforge.sandbox.core.metadata.SandboxProviderRoute;
import io.saasforge.sandbox.core.metadata.SandboxTemplate;
import io.saasforge.sandbox.core.scope.SandboxAppMetadataScope;
import io.saasforge.sandbox.core.scope.SandboxGlobalMetadataScope;
import io.saasforge.sandbox.core.scope.SandboxMetadataScope;
import io.saasforge.sandbox.core.scope.SandboxResourceScopes;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.sandbox.port.SandboxProfileRepository;
import io.saasforge.sandbox.port.SandboxProviderRouteRepository;
import io.saasforge.sandbox.port.SandboxTemplateRepository;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SandboxRouteResolverScopeTest {
    private static final String DIGEST = "sha256:" + "a".repeat(64);
    private final SandboxTemplateRepository templates = mock(SandboxTemplateRepository.class);
    private final SandboxProfileRepository profiles = mock(SandboxProfileRepository.class);
    private final SandboxProviderRouteRepository routes = mock(SandboxProviderRouteRepository.class);
    private final SandboxRouteResolver resolver = new SandboxRouteResolver(templates, profiles, routes);

    @Test
    void exactGlobalAndAppSelectionsChooseDifferentRowsWithIdenticalCodeAndVersionForTwoApps() {
        seed(new SandboxGlobalMetadataScope(), 100L);
        seed(new SandboxAppMetadataScope(202L), 200L);
        seed(new SandboxAppMetadataScope(303L), 300L);
        for (Long app : List.of(202L, 303L)) {
            var global = resolve(app, MetadataScope.GLOBAL);
            var own = resolve(app, MetadataScope.APP);
            assertThat(global.templateId()).isEqualTo(100L);
            assertThat(global.profileId()).isEqualTo(101L);
            assertThat(global.providerRouteId()).isEqualTo(102L);
            assertThat(own.templateId()).isEqualTo(app == 202L ? 200L : 300L);
            assertThat(own.profileId()).isEqualTo(app == 202L ? 201L : 301L);
            assertThat(own.providerRouteId()).isEqualTo(app == 202L ? 202L : 302L);
            assertThat(resolver.resolve(new SandboxRuntimeScope(10L, app), "same", 1, "same", 1, "same", 1))
                    .isEqualTo(own);
        }
    }

    @Test
    void exactAppNeverFallsBackToGlobalOrAnotherApp() {
        seed(new SandboxGlobalMetadataScope(), 100L);
        seed(new SandboxAppMetadataScope(202L), 200L);
        assertThatThrownBy(() -> resolve(303L, MetadataScope.APP)).hasMessageContaining("unavailable");
        when(templates.findAppTemplateByCodeVersion(new SandboxAppMetadataScope(303L), "same", 1))
                .thenReturn(Optional.of(new SandboxTemplate(200L, new SandboxAppMetadataScope(202L), "same", 1,
                        DIGEST, templateSnapshot(), true, Instant.EPOCH)));
        assertThatThrownBy(() -> resolve(303L, MetadataScope.APP)).hasMessageContaining("unavailable");
        assertThat(resolve(303L, MetadataScope.GLOBAL).templateId()).isEqualTo(100L);
    }

    @Test
    void rejectsDisabledProfile() {
        SandboxAppMetadataScope scope = new SandboxAppMetadataScope(202L);
        var template = new SandboxTemplate(1L, scope, "same", 1, DIGEST, templateSnapshot(), true, Instant.EPOCH);
        var profile = new SandboxProfile(2L, scope, "same", 1, DIGEST, Duration.ofMinutes(5),
                false, false, false, Instant.EPOCH);
        var route = new SandboxProviderRoute(3L, scope, "same", 1, scope, "same", 1, DIGEST,
                "local", "v1", DIGEST, "{}", true, Instant.EPOCH);
        when(templates.findAppTemplateByCodeVersion(scope, "same", 1)).thenReturn(Optional.of(template));
        when(profiles.findAppProfileByCodeVersion(scope, "same", 1)).thenReturn(Optional.of(profile));
        when(routes.findAppRouteByCodeVersion(scope, "same", 1)).thenReturn(Optional.of(route));

        assertThatThrownBy(() -> resolve(202L, MetadataScope.APP))
                .isInstanceOf(io.saasforge.sandbox.core.runtime.SandboxProtocolException.class)
                .hasMessageContaining("profile is disabled");
    }

    @Test
    void rejectsRouteBoundToAnotherTemplateDigest() {
        SandboxAppMetadataScope scope = new SandboxAppMetadataScope(202L);
        var template = new SandboxTemplate(1L, scope, "same", 1, DIGEST, templateSnapshot(), true, Instant.EPOCH);
        var profile = new SandboxProfile(2L, scope, "same", 1, DIGEST, Duration.ofMinutes(5),
                false, false, true, Instant.EPOCH);
        var route = new SandboxProviderRoute(3L, scope, "same", 1, scope, "same", 1,
                "sha256:" + "b".repeat(64), "local", "v1", DIGEST, "{}", true, Instant.EPOCH);
        when(templates.findAppTemplateByCodeVersion(scope, "same", 1)).thenReturn(Optional.of(template));
        when(profiles.findAppProfileByCodeVersion(scope, "same", 1)).thenReturn(Optional.of(profile));
        when(routes.findAppRouteByCodeVersion(scope, "same", 1)).thenReturn(Optional.of(route));

        assertThatThrownBy(() -> resolve(202L, MetadataScope.APP))
                .isInstanceOf(io.saasforge.sandbox.core.runtime.SandboxProtocolException.class)
                .hasMessageContaining("template binding");
    }

    private SandboxResolvedRoute resolve(Long app, MetadataScope selection) {
        return resolver.resolve(new CreateSandboxCommand(new SandboxRuntimeScope(10L, app), SandboxActorRef.sysUser(99L),
                "WORKFLOW_NODE", "run-1", "same", 1, "same", 1, "same", 1, "key",
                new SandboxResourceScopes(selection, selection, selection)));
    }

    private void seed(SandboxMetadataScope scope, long id) {
        var template = new SandboxTemplate(id, scope, "same", 1, DIGEST, templateSnapshot(), true, Instant.EPOCH);
        var profile = new SandboxProfile(id + 1, scope, "same", 1, DIGEST, Duration.ofMinutes(5),
                false, false, true, Instant.EPOCH);
        var route = new SandboxProviderRoute(id + 2, scope, "same", 1, scope, "same", 1, DIGEST,
                "local", "v1", DIGEST, "{}", true, Instant.EPOCH);
        if (scope instanceof SandboxAppMetadataScope app) {
            when(templates.findAppTemplateByCodeVersion(app, "same", 1)).thenReturn(Optional.of(template));
            when(profiles.findAppProfileByCodeVersion(app, "same", 1)).thenReturn(Optional.of(profile));
            when(routes.findAppRouteByCodeVersion(app, "same", 1)).thenReturn(Optional.of(route));
        } else {
            when(templates.findGlobalTemplateByCodeVersion("same", 1)).thenReturn(Optional.of(template));
            when(profiles.findGlobalProfileByCodeVersion("same", 1)).thenReturn(Optional.of(profile));
            when(routes.findGlobalRouteByCodeVersion("same", 1)).thenReturn(Optional.of(route));
        }
    }

    private static String templateSnapshot() {
        return "{\"runtimeContract\":\"saasforge-sandbox-runtime-v1\",\"runtimeFamily\":\"GENERIC\"}";
    }
}

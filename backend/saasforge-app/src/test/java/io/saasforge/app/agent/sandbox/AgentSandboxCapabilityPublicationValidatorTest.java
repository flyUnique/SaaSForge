package io.saasforge.app.agent.sandbox;

import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.sandbox.application.SandboxResolvedRoute;
import io.saasforge.sandbox.application.SandboxRouteResolver;
import io.saasforge.sandbox.core.scope.SandboxResourceScopes;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxProviderRegistry;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AgentSandboxCapabilityPublicationValidatorTest {
    private final SandboxRouteResolver routes = mock(SandboxRouteResolver.class);
    private final SandboxProviderRegistry providers = mock(SandboxProviderRegistry.class);
    private final AgentSandboxCapabilityPublicationValidator validator =
            new AgentSandboxCapabilityPublicationValidator(routes, providers);

    @Test
    void validatesExactResourceScopesUsingTheAuthenticatedAppForTwoApps() {
        for (long app : new long[] {22L, 33L}) {
            var context = context(app);
            var version = version(app);
            var route = mock(SandboxResolvedRoute.class);
            when(route.providerCode()).thenReturn("opensandbox");
            when(route.protocolVersion()).thenReturn("pinned-protocol");
            when(routes.resolveScoped(eq(new SandboxRuntimeScope(11L, app)), eq("python"), eq(1),
                    eq("small"), eq(1), eq("local"), eq(1), any())).thenReturn(route);
            validator.validate(context, version);
            verify(routes).resolveScoped(new SandboxRuntimeScope(11L, app), "python", 1, "small", 1,
                    "local", 1, new SandboxResourceScopes(MetadataScope.GLOBAL, MetadataScope.APP, MetadataScope.APP));
        }
        verify(providers, org.mockito.Mockito.times(2)).require("opensandbox", "pinned-protocol");
    }

    @Test
    void rejectsCrossAppBeforeResolvingResources() {
        assertThatThrownBy(() -> validator.validate(context(33L), version(22L))).isInstanceOf(RuntimeException.class);
        verifyNoInteractions(routes, providers);
    }

    @Test
    void rejectsMissingScopeUnknownExecutableFieldsAndInvalidPathsBeforeResolvingResources() {
        for (String mutation : new String[] {"scope", "actorId", "path", "wildcardOutput"}) {
            var version = version(22L);
            ObjectNode schema = (ObjectNode) version.inputSchema();
            ObjectNode config = (ObjectNode) schema.path("x-saasforge-sandbox");
            if (mutation.equals("scope")) ((ObjectNode) config.path("template")).remove("scope");
            if (mutation.equals("actorId")) ((ObjectNode) config.path("process")).put("actorId", "1");
            if (mutation.equals("path")) ((ObjectNode) config.path("request")).put("path", "../escape");
            if (mutation.equals("wildcardOutput")) config.putArray("outputPaths").add("workspace/*.json");
            when(version.inputSchema()).thenReturn(schema);
            assertThatThrownBy(() -> validator.validate(context(22L), version)).isInstanceOf(RuntimeException.class);
        }
        verifyNoInteractions(routes, providers);
    }

    @Test
    void rejectsUnavailableRoutesAndWaitsLongerThanTheCapabilityTimeout() {
        when(routes.resolveScoped(any(), any(), eq(1), any(), eq(1), any(), eq(1), any()))
                .thenThrow(new IllegalArgumentException("disabled"));
        assertThatThrownBy(() -> validator.validate(context(22L), version(22L))).isInstanceOf(RuntimeException.class);
        var version = version(22L);
        when(version.timeoutMillis()).thenReturn(1000L);
        assertThatThrownBy(() -> validator.validate(context(22L), version)).isInstanceOf(RuntimeException.class);
        verifyNoInteractions(providers);
    }

    private static SecurityContext context(long app) {
        var context = mock(SecurityContext.class);
        when(context.appId()).thenReturn(app);
        when(context.tenantId()).thenReturn(11L);
        return context;
    }

    private static AgentCapabilityVersion version(long app) {
        var version = mock(AgentCapabilityVersion.class);
        when(version.scope()).thenReturn(MetadataOwner.tenant(app, 11L));
        when(version.timeoutMillis()).thenReturn(60_000L);
        when(version.inputSchema()).thenReturn(new tools.jackson.databind.json.JsonMapper().readTree("""
                {"type":"object","x-saasforge-sandbox":{
                  "template":{"scope":"GLOBAL","code":"python","version":1},
                  "profile":{"scope":"APP","code":"small","version":1},
                  "providerRoute":{"scope":"APP","code":"local","version":1},
                  "process":{"executable":"python3","args":["-c","print(1)"],"limits":{
                    "cpuCount":1,"memoryBytes":134217728,"outputBytes":1024,"wallClockTimeoutMillis":15000}},
                  "request":{"path":"workspace/request.json"},"outputPaths":["workspace/result.json"],
                  "waitTimeoutMillis":30000}}
                """));
        return version;
    }
}

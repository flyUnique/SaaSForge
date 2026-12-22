package io.saasforge.agent.adapter.agentscope;

import io.saasforge.agent.core.scope.AgentMetadataLookup;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;

import io.saasforge.agent.adapter.agentscope.model.AgentScopeModelFactory;
import io.saasforge.agent.adapter.agentscope.model.AgentScopeModelObservation;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;
import io.saasforge.ai.autoconfigure.AiProperties;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.security.SecurityContext;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.List;
import java.util.Set;

class AgentScopeModelFactoryTest {
    @Test
    void configuredContextBudgetSurvivesAllGovernedModelCopiesWithoutOpeningAnAttempt() {
        var profiles = mock(AiModelProfileRegistry.class);
        when(profiles.resolve(21L, "native"))
                .thenReturn(new AiModelProfile("native", "fixture", "test", 16000, 4096));
        var releases = mock(AgentReleaseRepository.class);
        var release = mock(io.saasforge.agent.core.definition.AgentRelease.class);
        var content = mock(io.saasforge.agent.core.definition.AgentReleaseContent.class);
        when(release.content()).thenReturn(content);
        when(content.modelProfileCode()).thenReturn("native");
        when(content.requiredProviderCapabilities()).thenReturn(Set.of());
        var schema = new tools.jackson.databind.json.JsonMapper().createObjectNode().put("type", "string");
        when(content.outputSchema()).thenReturn(schema);
        when(releases.findVisibleById(any(io.saasforge.agent.core.scope.AgentMetadataLookup.class), eq(1L))).thenReturn(java.util.Optional.of(release));
        var invocation = mock(io.saasforge.agent.core.session.AgentScopeInvocation.class);
        var run = mock(io.saasforge.agent.core.run.AgentRun.class);
        when(invocation.run()).thenReturn(run);
        var current = context();
        when(invocation.securityContext()).thenReturn(current);
        when(run.scope()).thenReturn(new io.saasforge.agent.core.scope.AgentRuntimeScope(11L, 21L));
        when(run.agentReleaseId()).thenReturn(1L);
        var observations = mock(AgentScopeModelObservation.Factory.class);
        var factory = new AgentScopeModelFactory(properties(), profiles, releases, () -> observations,
                mock(AgentSessionLeaseRepository.class), () -> mock(AgentCurrentSecurityContextResolver.class),
                Clock.systemUTC(), () -> mock(io.saasforge.agent.port.context.AgentSessionSourcePolicy.class), registration());
        var model = (io.saasforge.agent.adapter.agentscope.model.GovernedAgentScopeModel) factory.create(invocation);
        for (var copy : List.of(model, model.withFinalSchema(schema), model.withSourceGuard(() -> {}),
                model.withPurpose(io.saasforge.agent.adapter.agentscope.model.AgentScopeModelPurpose.COMPACTION))) {
            assertThat(copy.inputTokenLimit()).isEqualTo(16000);
            assertThat(copy.getContextWindowSize()).isEqualTo(20096);
        }
        verifyNoInteractions(observations);
    }

    @Test
    void onlyTheExplicitServerRouteCanSupplyNativeModels() {
        var properties = properties();
        var factory = factory(properties);
        assertThatCode(
                        () ->
                                factory.requireCompatible(
                                        context(),
                                        "native",
                                        Set.of(
                                                AiProviderCapability.MULTI_MESSAGE,
                                                AiProviderCapability.NATIVE_TOOL_CALLING,
                                                AiProviderCapability.STRUCTURED_OUTPUT)))
                .doesNotThrowAnyException();
        assertThatThrownBy(
                        () ->
                                factory.requireCompatible(
                                        context(), "foreign", Set.of()))
                .hasMessage("AGENT_MODEL_PROFILE_UNSUPPORTED");
        properties.setProtocol(AiProperties.PROTOCOL_MANAGED_FUNCTION);
        assertThatThrownBy(
                        () ->
                                factory.requireCompatible(
                                        context(), "native", Set.of()))
                .hasMessage("AGENT_MODEL_PROFILE_UNSUPPORTED");
    }

    @Test
    void bufferedNativeTransportCannotAdvertiseTokenStreaming() {
        assertThatThrownBy(
                        () ->
                                factory(properties())
                                        .requireCompatible(
                                                context(),
                                                "native",
                                                Set.of(AiProviderCapability.TOKEN_STREAMING)))
                .hasMessage("AGENT_MODEL_PROFILE_UNSUPPORTED");
    }

    @Test
    void environmentConfiguredGatewaySupportsNativeModelsWithoutRegistration() {
        var properties = properties();
        properties.getOpenaiCompatible().setProviderId(null);
        properties.getOpenaiCompatible().setApiKey("synthetic-agent-secret");

        assertThatCode(() -> factory(properties).requireCompatible(
                context(), "native", Set.of(AiProviderCapability.MULTI_MESSAGE))).doesNotThrowAnyException();
    }

    @Test
    void missingExplicitCredentialsNeverFallBackToSdkEnvironment() {
        var properties = properties();
        var factory = factory(properties);
        properties.getOpenaiCompatible().setProviderId(null);
        assertThatThrownBy(
                        () ->
                                factory.requireCompatible(
                                        context(), "native", Set.of()))
                .hasMessage("AGENT_MODEL_PROFILE_UNSUPPORTED");
        properties.getOpenaiCompatible().setProviderId(1L);
        properties.getOpenaiCompatible().setBaseUrl("file:///private");
        assertThatThrownBy(
                        () ->
                                factory.requireCompatible(
                                        context(), "native", Set.of()))
                .hasMessage("AGENT_MODEL_PROFILE_UNSUPPORTED");
    }

    static io.saasforge.common.http.ProviderHttpCredentials registration() {
        var credentials = mock(io.saasforge.common.http.ProviderHttpCredentials.class);
        when(credentials.requireRoute(org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyLong(),
                any(), any(), any())).thenAnswer(call -> new io.saasforge.common.http.ProviderHttpCredentials.Route(
                        call.getArgument(0), call.getArgument(1), io.saasforge.metadata.MetadataOwner.global(),
                        call.getArgument(2), call.getArgument(3), call.getArgument(4)));
        return credentials;
    }

    private static SecurityContext context() {
        var context = mock(SecurityContext.class);
        when(context.appId()).thenReturn(21L);
        return context;
    }

    private static AiProperties properties() {
        var p = new AiProperties();
        p.setEnabled(true);
        p.setProvider("fixture");
        p.getOpenaiCompatible().setBaseUrl("http://127.0.0.1:1234/v1");
        p.getOpenaiCompatible().setProviderId(1L);
        return p;
    }

    private static AgentScopeModelFactory factory(AiProperties p) {
        AiModelProfileRegistry registry =
                new AiModelProfileRegistry() {
                    public AiModelProfile resolve(Long appId, String code) {
                        return new AiModelProfile(
                                code,
                                code.equals("native") ? "fixture" : "foreign",
                                "test",
                                64000,
                                4096);
                    }

                    public List<AiModelProfile> listAvailable(Long appId) {
                        return List.of(resolve(appId, "native"));
                    }
                };
        return new AgentScopeModelFactory(
                p,
                registry,
                mock(AgentReleaseRepository.class),
                () -> mock(AgentScopeModelObservation.Factory.class),
                mock(AgentSessionLeaseRepository.class),
                () -> mock(AgentCurrentSecurityContextResolver.class),
                Clock.systemUTC(), () -> mock(io.saasforge.agent.port.context.AgentSessionSourcePolicy.class), registration());
    }
}

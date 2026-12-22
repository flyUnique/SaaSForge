package io.saasforge.agent.application.catalog;

import io.saasforge.agent.adapter.agentscope.model.AgentScopeModelFactory;
import io.saasforge.agent.adapter.agentscope.model.AgentScopeModelObservation;
import io.saasforge.agent.port.context.AgentSessionSourcePolicy;
import io.saasforge.agent.port.metadata.AgentModelProfileCompatibilityPort;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;
import io.saasforge.ai.autoconfigure.AiProperties;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AgentModelProfileScopeTest {
    private final Map<Long, AiModelProfile> profiles = Map.of(
            11L, new AiModelProfile("shared-code", "company-gateway", "model-a", 8000, 1000),
            22L, new AiModelProfile("shared-code", "company-gateway", "model-b", 32000, 4000));

    private AiModelProfileRegistry registry() {
        return mock(AiModelProfileRegistry.class, call -> {
            Object[] arguments = call.getArguments();
            Long appId = arguments.length > 0 && arguments[0] instanceof Long value ? value : null;
            AiModelProfile profile = appId == null ? null : profiles.get(appId);
            return switch (call.getMethod().getName()) {
                case "listAvailable" -> profile == null ? List.of() : List.of(profile);
                case "resolve" -> profile;
                default -> org.mockito.Answers.RETURNS_DEFAULTS.answer(call);
            };
        });
    }

    @Test
    void catalogReadsModelsForEachTrustedAppInsteadOfGlobalDirectory() {
        var service = new AgentModelProfileCatalogQueryService(registry(), () -> mock(AgentModelProfileCompatibilityPort.class));
        assertThat(service.listAvailable(context(11L))).singleElement()
                .satisfies(model -> assertThat(model.maxInputTokens()).isEqualTo(8000));
        assertThat(service.listAvailable(context(22L))).singleElement()
                .satisfies(model -> assertThat(model.maxInputTokens()).isEqualTo(32000));
    }

    @Test
    void nativeModelCompatibilityResolvesTheTrustedApp() {
        var properties = new AiProperties();
        properties.setEnabled(true);
        properties.setProvider("company-gateway");
        properties.getOpenaiCompatible().setBaseUrl("https://gateway.example.test/v1");
        properties.getOpenaiCompatible().setProviderId(1L);
        var factory = new AgentScopeModelFactory(properties, registry(), mock(AgentReleaseRepository.class),
                () -> mock(AgentScopeModelObservation.Factory.class), mock(AgentSessionLeaseRepository.class),
                () -> mock(AgentCurrentSecurityContextResolver.class), Clock.systemUTC(),
                () -> mock(AgentSessionSourcePolicy.class), mock(io.saasforge.common.http.ProviderHttpCredentials.class));
        assertThatCode(() -> factory.requireCompatible(context(11L), "shared-code", Set.of())).doesNotThrowAnyException();
        assertThatCode(() -> factory.requireCompatible(context(22L), "shared-code", Set.of())).doesNotThrowAnyException();
    }

    private static SecurityContext context(Long appId) {
        SecurityContext context = mock(SecurityContext.class);
        when(context.appId()).thenReturn(appId);
        return context;
    }
}

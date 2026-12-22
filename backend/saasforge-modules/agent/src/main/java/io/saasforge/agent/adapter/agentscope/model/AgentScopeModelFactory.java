package io.saasforge.agent.adapter.agentscope.model;


import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.port.metadata.AgentModelProfileCompatibilityPort;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;
import io.saasforge.ai.autoconfigure.AiProperties;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.SecurityContext;

import io.agentscope.core.model.ExecutionConfig;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.transport.HttpTransport;
import io.saasforge.common.http.ProviderHttpCredentials;
import io.agentscope.extensions.model.openai.OpenAIChatModel;

import java.net.URI;
import java.time.Clock;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/** Only the explicitly configured, tested native provider protocol can construct SDK models. */
public final class AgentScopeModelFactory {
    private static final Set<AiProviderCapability> SUPPORTED =
            Set.of(
                    AiProviderCapability.MULTI_MESSAGE,
                    AiProviderCapability.NATIVE_TOOL_CALLING,
                    AiProviderCapability.STRUCTURED_OUTPUT);
    private final AiProperties properties;
    private final AiModelProfileRegistry profiles;
    private final AgentReleaseRepository releases;
    private final Supplier<AgentScopeModelObservation.Factory> observations;
    private final AgentSessionLeaseRepository leases;
    private final Supplier<AgentCurrentSecurityContextResolver> security;
    private final Clock clock;
    private final ProviderHttpCredentials credentials;
    private final Supplier<io.saasforge.agent.port.context.AgentSessionSourcePolicy> sources;
    private final AgentModelProfileCompatibilityPort compatibility = this::requireCompatible;

    public AgentScopeModelFactory(
            AiProperties properties, AiModelProfileRegistry profiles, AgentReleaseRepository releases,
            Supplier<AgentScopeModelObservation.Factory> observations, AgentSessionLeaseRepository leases,
            Supplier<AgentCurrentSecurityContextResolver> security, Clock clock,
            Supplier<io.saasforge.agent.port.context.AgentSessionSourcePolicy> sources,
            ProviderHttpCredentials credentials) {
        this.sources = Objects.requireNonNull(sources);
        this.properties = Objects.requireNonNull(properties);
        this.profiles = Objects.requireNonNull(profiles);
        this.releases = Objects.requireNonNull(releases);
        this.observations = Objects.requireNonNull(observations);
        this.leases = Objects.requireNonNull(leases);
        this.security = Objects.requireNonNull(security);
        this.clock = Objects.requireNonNull(clock);
        this.credentials = credentials;
    }

    public void requireCompatible(
            SecurityContext context, String code, Set<AiProviderCapability> required) {
        Objects.requireNonNull(context, "context");
        route(context.appId(), code);
        if (!SUPPORTED.containsAll(required)) throw unsupported();
    }

    public Model create(AgentScopeInvocation invocation) {
        return create(invocation, AgentScopeModelPurpose.PRIMARY);
    }

    public Model create(AgentScopeInvocation invocation, AgentScopeModelPurpose purpose) {
        var scope = invocation.run().scope();
        var release =
                releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(
                                        scope.sourceAppId(), scope.tenantId())),
                                invocation.run().agentReleaseId())
                        .orElseThrow(AgentScopeModelFactory::unsupported);
        String code = release.content().modelProfileCode();
        compatibility.requireCompatible(invocation.securityContext(), release.content());
        if (!Objects.equals(scope.sourceAppId(), invocation.securityContext().appId())) throw unsupported();
        var profile = route(scope.sourceAppId(), code);
        return new GovernedAgentScopeModel(
                        invocation,
                        observation -> nativeModel(profile, observation),
                        observations.get(),
                        leases,
                        security.get(),
                        clock,
                        purpose,
                        profile.modelName())
                .withContextBudget(profile.maxInputTokens(), profile.maxOutputTokens())
                .withInputProfile(profile)
                .withFinalSchema(release.content().outputSchema())
                .withSourceGuard(
                        new io.saasforge.agent.adapter.agentscope.context.AgentScopeSourceGuard(
                                invocation, sources.get(), security.get()));
    }

    private Model nativeModel(AiModelProfile profile, AgentScopeModelObservation observation) {
        var endpoint = properties.getOpenaiCompatible();
        return OpenAIChatModel.builder()
                .apiKey("managed-by-saasforge")
                .baseUrl(endpoint.getBaseUrl())
                .modelName(profile.modelName())
                .stream(false)
                .httpTransport(nativeTransport(profile, observation))
                .formatter(new AgentScopeOpenAiFormatter())
                .generateOptions(
                        GenerateOptions.builder()
                                .parallelToolCalls(false)
                                .executionConfig(
                                        ExecutionConfig.builder()
                                                .maxAttempts(1)
                                                .timeout(properties.getRequestTimeout())
                                                .build())
                                .build())
                .build();
    }

    private AiModelProfile route(Long appId, String code) {
        try {
            if (appId == null || appId <= 0) throw unsupported();
            var profile = profiles.resolve(appId, code);
            var endpoint = properties.getOpenaiCompatible();
            if (!properties.isEnabled()
                    || !AiProperties.PROTOCOL_OPENAI_COMPATIBLE.equals(properties.getProtocol())
                    || !profile.providerCode().equals(properties.getProvider())
                    || endpoint == null
                    || endpoint.getBaseUrl() == null) throw unsupported();
            URI uri = URI.create(endpoint.getBaseUrl());
            if ((!"https".equalsIgnoreCase(uri.getScheme())
                            && !"http".equalsIgnoreCase(uri.getScheme()))
                    || uri.getHost() == null
                    || uri.getUserInfo() != null
                    || uri.getFragment() != null
                    || uri.getQuery() != null) throw unsupported();
            if (properties.environmentGateway() == null) {
                if (endpoint.getProviderId() == null) throw unsupported();
                requireRegistration();
            }
            return profile;
        } catch (RuntimeException ex) {
            throw unsupported();
        }
    }

    private HttpTransport nativeTransport(AiModelProfile profile, AgentScopeModelObservation observation) {
        var gateway = properties.environmentGateway();
        if (gateway != null) return new AgentScopeOpenAiHttpTransport(gateway, profile, properties.getRequestTimeout());
        return new AgentScopeOpenAiHttpTransport(credentials, requireRegistration(), observation.httpAttempt(),
                profile, properties.getRequestTimeout());
    }

    private ProviderHttpCredentials.Route requireRegistration() {
        if (credentials == null) throw unsupported();
        return properties.openAiSelection(true).resolve(credentials);
    }

    private static ApplicationException unsupported() {
        return new ApplicationException(
                ErrorType.BUSINESS,
                "AGENT_MODEL_PROFILE_UNSUPPORTED",
                "AGENT_MODEL_PROFILE_UNSUPPORTED");
    }
}

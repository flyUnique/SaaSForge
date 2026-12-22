package io.saasforge.ai.autoconfigure;

import io.saasforge.ai.adapter.provider.openaicompatible.OpenAiEnvironmentGateway;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.http.ProviderHttpCredentials;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

@ConfigurationProperties(prefix = "saasforge.ai")
public class AiProperties {

    public static final String PROTOCOL_OPENAI_COMPATIBLE = "openai-compatible";
    public static final String PROTOCOL_MANAGED_FUNCTION = "managed-function";

    private boolean enabled;
    /**
     * Vendor / gateway identity used for audit and invocation records (e.g. {@code oneapi}, {@code azure}).
     */
    private String provider;
    /**
     * Wire protocol / adapter type. Supported: {@link #PROTOCOL_OPENAI_COMPATIBLE},
     * {@link #PROTOCOL_MANAGED_FUNCTION}.
     */
    private String protocol = PROTOCOL_OPENAI_COMPATIBLE;
    private Duration requestTimeout = Duration.ofSeconds(60);
    private int maxAttempts = 3;
    private OpenaiCompatible openaiCompatible = new OpenaiCompatible();
    private ManagedFunction managedFunction = new ManagedFunction();
    private Map<String, ModelProfile> modelProfiles = new LinkedHashMap<>();
    private Duration governedResponseRetention = Duration.ofDays(30);

    public void validate() {
        if (!enabled) {
            return;
        }
        if (getProvider() == null || getProvider().isBlank()) {
            throw new IllegalArgumentException("AI provider (vendor) must not be blank");
        }
        if (!PROTOCOL_OPENAI_COMPATIBLE.equals(protocol) && !PROTOCOL_MANAGED_FUNCTION.equals(protocol)) {
            throw new IllegalArgumentException(
                    "unsupported AI protocol: " + protocol
                            + " (supported: " + PROTOCOL_OPENAI_COMPATIBLE + ", " + PROTOCOL_MANAGED_FUNCTION + ")");
        }
        if (requestTimeout == null || requestTimeout.isZero() || requestTimeout.isNegative()) {
            throw new IllegalArgumentException("AI requestTimeout must be positive");
        }
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("AI maxAttempts must be at least 1");
        }
        if (modelProfiles.values().stream().anyMatch(profile -> profile == null || profile.isConfigured() && profile.isInvalid())) {
            throw new IllegalArgumentException("AI model profile is invalid");
        }
        if (governedResponseRetention == null || governedResponseRetention.isZero() || governedResponseRetention.isNegative()) {
            throw new IllegalArgumentException("AI governedResponseRetention must be positive");
        }
        if (PROTOCOL_OPENAI_COMPATIBLE.equals(protocol)) {
            validateOpenaiCompatibleRoute();
            return;
        }
        validateManagedFunction();
    }

    public io.saasforge.common.http.ProviderHttpCredentials.Selection openAiSelection(boolean agent) {
        if (!enabled || !PROTOCOL_OPENAI_COMPATIBLE.equals(protocol) || openaiCompatible == null
                || openaiCompatible.baseUrl == null || openaiCompatible.baseUrl.isBlank()) {
            throw new io.saasforge.common.http.ProviderHttpCredentials.Denied();
        }
        var base = URI.create(openaiCompatible.baseUrl);
        var ordinary = io.saasforge.ai.adapter.provider.openaicompatible.OpenAiCompatibleModelProvider.chatCompletionsUri(base);
        var endpoint = agent ? io.saasforge.ai.adapter.provider.openaicompatible.OpenAiCompatibleModelProvider.agentScopeChatCompletionsUri(base) : ordinary;
        boolean explicitAgent = agent && openaiCompatible.agentProviderId != null;
        Long id = explicitAgent ? openaiCompatible.agentProviderId : agent && !endpoint.equals(ordinary) ? null : openaiCompatible.providerId;
        long revision = explicitAgent ? openaiCompatible.agentProviderRevision : openaiCompatible.providerRevision;
        return new io.saasforge.common.http.ProviderHttpCredentials.Selection(id, revision,
                io.saasforge.common.http.ProviderHttpCredentials.Protocol.OPENAI_COMPATIBLE, provider, endpoint);
    }

    public io.saasforge.common.http.ProviderHttpCredentials.Selection localOpenAiSelection() {
        if (!enabled || !PROTOCOL_MANAGED_FUNCTION.equals(protocol) || openaiCompatible == null
                || openaiCompatible.baseUrl == null || openaiCompatible.baseUrl.isBlank()
                || managedFunction.localProviderId == null) {
            throw new io.saasforge.common.http.ProviderHttpCredentials.Denied();
        }
        var base = URI.create(openaiCompatible.baseUrl);
        if (!"https".equalsIgnoreCase(base.getScheme())) {
            throw new io.saasforge.common.http.ProviderHttpCredentials.Denied();
        }
        var endpoint = io.saasforge.ai.adapter.provider.openaicompatible.OpenAiCompatibleModelProvider.chatCompletionsUri(base);
        return new io.saasforge.common.http.ProviderHttpCredentials.Selection(managedFunction.localProviderId,
                managedFunction.localProviderRevision,
                io.saasforge.common.http.ProviderHttpCredentials.Protocol.MANAGED_FUNCTION_OPENAI, provider, endpoint);
    }

    public OpenAiEnvironmentGateway environmentGateway() {
        return usesEnvironmentApiKey() ? new OpenAiEnvironmentGateway(openaiCompatible.baseUrl, openaiCompatible.apiKey) : null;
    }

    private boolean usesEnvironmentApiKey() {
        return enabled && PROTOCOL_OPENAI_COMPATIBLE.equals(protocol) && openaiCompatible != null
                && openaiCompatible.providerId == null && openaiCompatible.apiKey != null && !openaiCompatible.apiKey.isBlank();
    }

    public Optional<String> gatewayModelCatalogKey() {
        try {
            var gateway = environmentGateway();
            if (gateway != null) return Optional.of(gatewayModelCatalogKey(getProvider(), gateway.models()));
            var selection = openAiSelection(false);
            return Optional.of(gatewayModelCatalogKey(selection.code(), modelsEndpoint(selection)));
        } catch (ProviderHttpCredentials.Denied | IllegalArgumentException unavailable) {
            return Optional.empty();
        }
    }

    public static String gatewayModelCatalogKey(String providerCode, URI modelsEndpoint) {
        return Sha256Digests.framed(providerCode, modelsEndpoint.toASCIIString());
    }

    public ProviderHttpCredentials.Selection gatewayModelCatalogSelection() {
        var inference = openAiSelection(false);
        return new ProviderHttpCredentials.Selection(openaiCompatible.modelsProviderId,
                openaiCompatible.modelsProviderRevision, ProviderHttpCredentials.Protocol.OPENAI_COMPATIBLE_MODELS,
                inference.code(), modelsEndpoint(inference));
    }

    private static URI modelsEndpoint(ProviderHttpCredentials.Selection inference) {
        return inference.endpoint().resolve("../models");
    }

    private void validateOpenaiCompatibleRoute() {
        if (openaiCompatible == null || openaiCompatible.baseUrl == null || openaiCompatible.baseUrl.isBlank()) {
            throw new IllegalArgumentException("AI baseUrl is required");
        }
        if (environmentGateway() != null) return;
        URI endpoint = URI.create(openaiCompatible.baseUrl);
        String scheme = endpoint.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            throw new IllegalArgumentException("AI baseUrl must use http or https");
        }
        if (openaiCompatible.providerId == null || openaiCompatible.providerId < 1 || openaiCompatible.providerRevision < 1) {
            throw new IllegalArgumentException("AI gateway API key or HTTP provider registration is required");
        }
    }

    private void validateManagedFunction() {
        if (managedFunction == null || managedFunction.functionCode == null || managedFunction.functionCode.isBlank()) {
            throw new IllegalArgumentException("AI managed-function function-code must not be blank");
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getProvider() {
        return (provider == null || provider.isBlank()) && usesEnvironmentApiKey() ? PROTOCOL_OPENAI_COMPATIBLE : provider;
    }

    public void setProvider(String provider) {
        this.provider = provider;
    }

    public String getProtocol() {
        return protocol;
    }

    public void setProtocol(String protocol) {
        this.protocol = protocol;
    }

    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public void setMaxAttempts(int maxAttempts) {
        this.maxAttempts = maxAttempts;
    }

    public OpenaiCompatible getOpenaiCompatible() {
        return openaiCompatible;
    }

    public void setOpenaiCompatible(OpenaiCompatible openaiCompatible) {
        this.openaiCompatible = openaiCompatible;
    }

    public ManagedFunction getManagedFunction() {
        return managedFunction;
    }

    public void setManagedFunction(ManagedFunction managedFunction) {
        this.managedFunction = managedFunction == null ? new ManagedFunction() : managedFunction;
    }

    public Map<String, ModelProfile> getModelProfiles() {
        return modelProfiles;
    }

    public void setModelProfiles(Map<String, ModelProfile> modelProfiles) {
        this.modelProfiles = modelProfiles == null ? new LinkedHashMap<>() : new LinkedHashMap<>(modelProfiles);
    }

    public Duration getGovernedResponseRetention() {
        return governedResponseRetention;
    }

    public void setGovernedResponseRetention(Duration governedResponseRetention) {
        this.governedResponseRetention = governedResponseRetention;
    }

    public static class ManagedFunction {

        private String functionCode = "ai.chat-completion";
        private Long localProviderId;
        private long localProviderRevision = 1L;

        public Long getLocalProviderId() { return localProviderId; }
        public void setLocalProviderId(Long value) { localProviderId = value; }
        public long getLocalProviderRevision() { return localProviderRevision; }
        public void setLocalProviderRevision(long value) { localProviderRevision = value; }

        public String getFunctionCode() {
            return functionCode;
        }

        public void setFunctionCode(String functionCode) {
            this.functionCode = functionCode;
        }
    }

    public static class OpenaiCompatible {

        private String baseUrl;
        private String apiKey;
        private Long providerId;
        private long providerRevision = 1;
        private Long agentProviderId;
        private long agentProviderRevision = 1;
        private Long modelsProviderId;
        private long modelsProviderRevision = 1;

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getApiKey() { return apiKey; }
        public void setApiKey(String value) { apiKey = value; }
        public Long getProviderId() { return providerId; }
        public void setProviderId(Long value) { providerId = value; }
        public Long getAgentProviderId() { return agentProviderId; }
        public void setAgentProviderId(Long value) { agentProviderId = value; }
        public long getAgentProviderRevision() { return agentProviderRevision; }
        public void setAgentProviderRevision(long value) { agentProviderRevision = value; }
        public long getProviderRevision() { return providerRevision; }
        public void setProviderRevision(long value) { providerRevision = value; }
        public Long getModelsProviderId() { return modelsProviderId; }
        public void setModelsProviderId(Long value) { modelsProviderId = value; }
        public long getModelsProviderRevision() { return modelsProviderRevision; }
        public void setModelsProviderRevision(long value) { modelsProviderRevision = value; }
    }

    public static class ModelProfile {

        private String model;
        private int maxInputTokens;
        private int maxOutputTokens;
        private java.util.Set<io.saasforge.ai.core.AiInputModality> inputModalities =
                java.util.Set.of(io.saasforge.ai.core.AiInputModality.TEXT);
        private int imageInputTokenReserve = 4096;
        private int audioInputTokenReserve = 8192;

        /** A blank model leaves a deployment preset template unconfigured. */
        public boolean isConfigured() {
            return model != null && !model.isBlank();
        }

        public boolean isInvalid() {
            return model == null || model.isBlank() || maxInputTokens < 1 || maxOutputTokens < 1
                    || inputModalities == null
                    || !inputModalities.contains(io.saasforge.ai.core.AiInputModality.TEXT)
                    || inputModalities.stream().anyMatch(java.util.Objects::isNull)
                    || imageInputTokenReserve < 1 || audioInputTokenReserve < 1;
        }

        public java.util.Set<io.saasforge.ai.core.AiInputModality> getInputModalities() {
            return inputModalities;
        }

        public void setInputModalities(java.util.Set<io.saasforge.ai.core.AiInputModality> value) {
            inputModalities = value;
        }

        public int getImageInputTokenReserve() { return imageInputTokenReserve; }
        public void setImageInputTokenReserve(int value) { imageInputTokenReserve = value; }
        public int getAudioInputTokenReserve() { return audioInputTokenReserve; }
        public void setAudioInputTokenReserve(int value) { audioInputTokenReserve = value; }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public int getMaxInputTokens() {
            return maxInputTokens;
        }

        public void setMaxInputTokens(int maxInputTokens) {
            this.maxInputTokens = maxInputTokens;
        }

        public int getMaxOutputTokens() {
            return maxOutputTokens;
        }

        public void setMaxOutputTokens(int maxOutputTokens) {
            this.maxOutputTokens = maxOutputTokens;
        }
    }

}

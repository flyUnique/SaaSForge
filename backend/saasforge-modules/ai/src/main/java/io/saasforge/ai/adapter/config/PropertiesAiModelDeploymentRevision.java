package io.saasforge.ai.adapter.config;

import io.saasforge.ai.autoconfigure.AiProperties;
import io.saasforge.ai.port.AiModelDeploymentRevisionPort;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.http.ProviderHttpCredentials;
import java.util.function.Supplier;
import java.util.Objects;

public final class PropertiesAiModelDeploymentRevision implements AiModelDeploymentRevisionPort {
    private final AiProperties properties;
    private final Supplier<ProviderHttpCredentials> credentials;

    public PropertiesAiModelDeploymentRevision(AiProperties properties) {
        this(properties, () -> null);
    }

    public PropertiesAiModelDeploymentRevision(AiProperties properties, Supplier<ProviderHttpCredentials> credentials) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.credentials = Objects.requireNonNull(credentials);
    }
    @Override
    public String revision(Long sourceAppId, Long tenantId, String modelProfileCode) {
        return revision(sourceAppId, tenantId, modelProfileCode, false);
    }

    @Override
    public String agentRevision(Long sourceAppId, Long tenantId, String modelProfileCode) {
        return revision(sourceAppId, tenantId, modelProfileCode, true);
    }

    private String revision(Long sourceAppId, Long tenantId, String modelProfileCode, boolean agent) {
        if (sourceAppId == null || sourceAppId < 1 || tenantId == null || tenantId < 1 || modelProfileCode == null || modelProfileCode.isBlank() || !properties.isEnabled())
            throw new IllegalArgumentException("AI_MODEL_DEPLOYMENT_UNAVAILABLE");
        properties.validate();
        String target = switch (properties.getProtocol()) {
            case AiProperties.PROTOCOL_OPENAI_COMPATIBLE -> properties.getOpenaiCompatible().getBaseUrl();
            case AiProperties.PROTOCOL_MANAGED_FUNCTION -> properties.getManagedFunction().getFunctionCode();
            default -> throw new IllegalArgumentException("AI_MODEL_DEPLOYMENT_UNAVAILABLE");
        };
        String predecessor = Sha256Digests.framed(properties.getProvider(), properties.getProtocol(), target,
                properties.getRequestTimeout().toString(), Integer.toString(properties.getMaxAttempts()));
        if (!AiProperties.PROTOCOL_OPENAI_COMPATIBLE.equals(properties.getProtocol())) return predecessor;
        if (properties.environmentGateway() != null) return Sha256Digests.framed(predecessor, "environment-api-key");
        try {
            var port = credentials.get();
            var ordinary = properties.openAiSelection(false);
            String revision = fingerprint(port, ordinary, predecessor, sourceAppId, tenantId);
            if (!agent) return revision;
            if (port == null) throw new ProviderHttpCredentials.Denied();
            var sdk = properties.openAiSelection(true);
            String sdkRevision = port.agentDeploymentRevision(sdk, predecessor, sourceAppId, tenantId);
            if (ordinary.equals(sdk) || revision.equals(predecessor) && sdkRevision.equals(predecessor)) return sdkRevision;
            return Sha256Digests.framed(revision, sdkRevision);
        } catch (ProviderHttpCredentials.Denied unavailable) {
            throw new IllegalArgumentException("AI_MODEL_DEPLOYMENT_UNAVAILABLE");
        }
    }

    private static String fingerprint(ProviderHttpCredentials credentials, ProviderHttpCredentials.Selection selection, String predecessor,
            Long sourceAppId, Long tenantId) {
        return credentials == null
                ? selection.fingerprint(predecessor)
                : credentials.deploymentRevision(selection, predecessor, sourceAppId, tenantId);
    }
}

package io.saasforge.ai.port;

/** Safe deployment revision. Credentials and endpoint details stay in the target environment. */
public interface AiModelDeploymentRevisionPort {
    String revision(Long sourceAppId, Long tenantId, String modelProfileCode);

    default String agentRevision(Long sourceAppId, Long tenantId, String modelProfileCode) {
        throw new IllegalArgumentException("AI_MODEL_DEPLOYMENT_UNAVAILABLE");
    }
}

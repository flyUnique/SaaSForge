package io.saasforge.fileparsing.application.scheduling;

/** Explicit server registration can bind actual routes to a shared authorized GLOBAL credential pool. */
public record FileParseResourceRegistration(String kind, String providerCode, String executionProfile,
        Long appId, FileParseResourcePolicy policy) {
    public FileParseResourceRegistration {
        if (kind == null || providerCode == null || executionProfile == null || policy == null
                || policy.global() && appId != null || !policy.global() && (appId == null || appId < 1)) {
            throw new IllegalArgumentException("resource registration requires exact server-owned route and scope");
        }
    }
    public boolean matches(Long sourceAppId, String actualKind, String actualProvider, String actualProfile) {
        return kind.equals(actualKind) && providerCode.equals(actualProvider) && executionProfile.equals(actualProfile)
                && (policy.global() || appId.equals(sourceAppId));
    }
}

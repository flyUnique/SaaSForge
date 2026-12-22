package io.saasforge.app.auth.external;

import io.saasforge.app.auth.token.AuthTokenException;
import io.saasforge.iam.core.directory.DirectorySourceKey;

import java.util.List;

/** Resolves the policy matching the persisted App, client and external directory source. */
public final class ExternalLoginPolicyResolver {
    private final List<ExternalLoginPolicySource> sources;

    public ExternalLoginPolicyResolver(List<ExternalLoginPolicySource> sources) {
        this.sources = List.copyOf(sources);
    }

    public ExternalLoginPolicy require(Long appId, String clientCode, DirectorySourceKey sourceKey) {
        return sources.stream()
                .map(source -> source.find(appId, clientCode, sourceKey))
                .flatMap(java.util.Optional::stream)
                .findFirst()
                .orElseThrow(() -> new AuthTokenException("External login policy is unavailable"));
    }

    public ExternalLoginPolicy require(Long appId, Long tenantId, String clientCode, DirectorySourceKey sourceKey) {
        return sources.stream()
                .map(source -> source.find(appId, tenantId, clientCode, sourceKey))
                .flatMap(java.util.Optional::stream)
                .findFirst()
                .orElseThrow(() -> new AuthTokenException("External login policy is unavailable"));
    }
}

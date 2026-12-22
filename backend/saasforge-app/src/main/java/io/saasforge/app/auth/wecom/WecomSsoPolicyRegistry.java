package io.saasforge.app.auth.wecom;

import io.saasforge.app.auth.client.AppClientContext;
import io.saasforge.app.auth.external.ExternalLoginPolicySource;
import io.saasforge.app.auth.token.AuthTokenException;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.iam.core.directory.DirectorySourceKey;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class WecomSsoPolicyRegistry implements ExternalLoginPolicySource {
    private record ClientKey(Long appId, String clientCode, String loginEntryCode) { }
    private final Map<ClientKey, WecomSsoPolicy> policies;

    public WecomSsoPolicyRegistry(List<WecomSsoPolicy> policies) {
        var byClient = new HashMap<ClientKey, WecomSsoPolicy>();
        for (var policy : policies) {
            if (byClient.putIfAbsent(new ClientKey(policy.appId(), policy.clientCode(), policy.loginEntryCode()), policy) != null) {
                throw new IllegalArgumentException("Enterprise WeChat login entry must be unique per client");
            }
        }
        this.policies = Map.copyOf(byClient);
    }

    public Optional<WecomSsoPolicy> find(AppClientContext client) {
        return java.util.Set.of(RefreshClientType.ADMIN_WEB, RefreshClientType.BUSINESS_WEB).contains(client.refreshClientType())
                ? find(client.appContext().appId(), client.clientCode()) : Optional.empty();
    }

    public Optional<WecomSsoPolicy> find(Long appId, String clientCode) {
        return policies.entrySet().stream().filter(entry -> entry.getKey().appId().equals(appId)
                && entry.getKey().clientCode().equals(clientCode)).map(Map.Entry::getValue).findFirst();
    }

    public Optional<WecomSsoPolicy> find(Long appId, String clientCode, String loginEntryCode) {
        return Optional.ofNullable(policies.get(new ClientKey(appId, clientCode, loginEntryCode)));
    }

    public java.util.List<WecomSsoPolicy> entries(Long appId, String clientCode) {
        return policies.entrySet().stream().filter(entry -> entry.getKey().appId().equals(appId)
                && entry.getKey().clientCode().equals(clientCode)).map(Map.Entry::getValue)
                .sorted(java.util.Comparator.comparing(WecomSsoPolicy::loginEntryCode)).toList();
    }

    @Override
    public Optional<WecomSsoPolicy> find(Long appId, String clientCode, DirectorySourceKey sourceKey) {
        return policies.values().stream()
                .filter(policy -> policy.appId().equals(appId)
                        && policy.clientCode().equals(clientCode)
                        && policy.sourceKey().equals(sourceKey))
                .findFirst();
    }

    @Override
    public Optional<WecomSsoPolicy> find(Long appId, Long tenantId, String clientCode, DirectorySourceKey sourceKey) {
        return policies.values().stream()
                .filter(policy -> policy.appId().equals(appId)
                        && policy.tenantId().equals(tenantId)
                        && policy.clientCode().equals(clientCode)
                        && policy.sourceKey().equals(sourceKey))
                .findFirst();
    }

    public WecomSsoPolicy require(AppClientContext client) {
        return find(client).filter(policy -> entries(client.appContext().appId(), client.clientCode()).size() == 1)
                .orElseThrow(WecomSsoPolicyRegistry::unavailable);
    }

    public WecomSsoPolicy require(AppClientContext client, String loginEntryCode) {
        if (loginEntryCode == null || loginEntryCode.isBlank()) {
            return require(client);
        }
        return find(client.appContext().appId(), client.clientCode(), loginEntryCode)
                .orElseThrow(WecomSsoPolicyRegistry::unavailable);
    }

    private static AuthTokenException unavailable() {
        return new AuthTokenException("Enterprise WeChat login is unavailable for this client");
    }
}

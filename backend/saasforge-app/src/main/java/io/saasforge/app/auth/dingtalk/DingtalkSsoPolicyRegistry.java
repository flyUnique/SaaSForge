package io.saasforge.app.auth.dingtalk;

import io.saasforge.app.auth.client.AppClientContext;
import io.saasforge.app.auth.token.AuthTokenException;
import io.saasforge.authsession.domain.RefreshClientType;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class DingtalkSsoPolicyRegistry {
    private record ClientKey(Long appId, String clientCode) { }
    private final Map<ClientKey, DingtalkSsoPolicy> policies;
    public DingtalkSsoPolicyRegistry(List<DingtalkSsoPolicy> policies) {
        var byClient = new HashMap<ClientKey, DingtalkSsoPolicy>();
        for (var policy : policies) {
            if (byClient.putIfAbsent(new ClientKey(policy.appId(), policy.clientCode()), policy) != null) {
                throw new IllegalArgumentException("One SSO source binding per registered client is required");
            }

        }
        this.policies = Map.copyOf(byClient);
    }
    public Optional<DingtalkSsoPolicy> find(AppClientContext client) {
        return java.util.Set.of(RefreshClientType.ADMIN_WEB, RefreshClientType.BUSINESS_WEB).contains(client.refreshClientType())
                ? find(client.appContext().appId(), client.clientCode()) : Optional.empty();
    }
    public Optional<DingtalkSsoPolicy> find(Long appId, String clientCode) { return Optional.ofNullable(policies.get(new ClientKey(appId, clientCode))); }
    public DingtalkSsoPolicy require(AppClientContext client) { return find(client).orElseThrow(DingtalkSsoPolicyRegistry::unavailable); }
    public DingtalkSsoPolicy require(Long appId, String clientCode) { return find(appId, clientCode).orElseThrow(DingtalkSsoPolicyRegistry::unavailable); }
    private static AuthTokenException unavailable() { return new AuthTokenException("DingTalk login is unavailable for this client"); }
}

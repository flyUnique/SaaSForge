package io.saasforge.cache.autoconfigure;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import java.time.Duration;

@ConfigurationProperties("saasforge.cache")
public record CacheProperties(@DefaultValue("5s") Duration checkInterval, @DefaultValue("60s") Duration maximumStale,
        @DefaultValue("5s") Duration sourceTimeout, @DefaultValue("32") int maximumSourceLoads,
        @DefaultValue("67108864") long localBudgetBytes, @DefaultValue("4096") int maximumScopes,
        @DefaultValue("16384") int maximumPolicies,
        @DefaultValue("5") int policyLoadTimeoutSeconds) {
    public CacheProperties {
        if (checkInterval.toMillis() < 100 || maximumStale.compareTo(checkInterval) < 0 || sourceTimeout.isNegative() || sourceTimeout.isZero()
                || policyLoadTimeoutSeconds < 1 || policyLoadTimeoutSeconds > 60
                || maximumSourceLoads < 1 || maximumSourceLoads > 1024 || localBudgetBytes < 256 || maximumScopes < 1 || maximumPolicies < 1) throw new IllegalArgumentException("Invalid cache bootstrap limits");
    }
}

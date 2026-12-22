package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.im.ImChannelCredentialPolicy;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImRules;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/** Offline reader for the prior exact App, tenant, reference and destination deployment grants. */
public final class EnvironmentImSecretResolver {
    private final List<Grant> grants;
    private final Function<String, String> environment;
    public EnvironmentImSecretResolver(List<Grant> grants, Function<String, String> environment) {
        this.grants = List.copyOf(grants); this.environment = Objects.requireNonNull(environment);
    }
    public byte[] resolve(ImScope scope,String reference,String destination) {
        Grant grant = grants.stream().filter(candidate -> candidate.reference().equals(reference)
                && candidate.appId().equals(scope.sourceAppId()) && candidate.tenantId().equals(scope.tenantId())
                && candidate.destination().equals(destination)).findFirst()
                .orElseThrow(() -> new ImException("IM_SECRET_GRANT_DENIED"));
        String value = environment.apply(grant.environmentVariable());
        ImRules.require(value != null && value.length() <= 512, "IM_SECRET_UNAVAILABLE");
        try {
            byte[] key = Base64.getDecoder().decode(value);
            if (!ImChannelCredentialPolicy.keyLengthAllowed(key.length)) {
                java.util.Arrays.fill(key, (byte) 0);
                throw new ImException("IM_SECRET_UNAVAILABLE");
            }
            return key;
        } catch (IllegalArgumentException exception) { throw new ImException("IM_SECRET_UNAVAILABLE"); }
    }
    public record Grant(String reference, Long appId, Long tenantId, String destination, String environmentVariable) {
        public Grant {
            ImRules.id(appId); ImRules.id(tenantId); ImRules.text(reference, 256); ImRules.text(destination, 2048);
            ImRules.require(environmentVariable != null && environmentVariable.matches("[A-Z][A-Z0-9_]{0,127}"), "IM_SECRET_GRANT_INVALID");
        }
    }
}

package io.saasforge.app.credential.external;

import io.saasforge.common.http.HttpsOrigins;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.error.ErrorType;
import io.saasforge.externalautomation.core.ExternalAuthMode;
import io.saasforge.externalautomation.port.ExternalSiteCredentialPolicyPort;
import io.saasforge.security.AppContextResolver;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Mechanism-only deployment registration. Empty means no site has been authorized. */
public final class ExternalSiteCredentialPolicies implements ExternalSiteCredentialPolicyPort {
    @ConfigurationProperties("saasforge.external-automation.credentials")
    public record Properties(List<Registration> sites) {
        public Properties { sites = sites == null ? List.of() : List.copyOf(sites); }
    }
    public record Registration(String appCode, String siteCode, URI origin, Set<ExternalAuthMode> modes, Set<String> scopes, String audience) {
        public Registration {
            if (appCode == null || appCode.isBlank() || siteCode == null || !siteCode.matches("[a-z0-9][a-z0-9._-]{0,63}")) throw new IllegalArgumentException("EXTERNAL_SITE_REGISTRATION_INVALID");
            HttpsOrigins.requireOrigin(origin);
            modes = Set.copyOf(modes);
            scopes = scopes == null ? Set.of() : Set.copyOf(scopes);
            if (modes.isEmpty()) throw new IllegalArgumentException("EXTERNAL_SITE_AUTH_MODE_REQUIRED");
        }
    }
    private record Key(Long appId, String siteCode, ExternalAuthMode mode) { }
    private final Map<Key,Policy> registered;
    public ExternalSiteCredentialPolicies(Properties properties, io.saasforge.iam.port.IamAppRepository catalog, AppContextResolver apps) {
        var values = new HashMap<Key,Policy>();
        for (var entry : properties.sites()) {
            var matches = catalog.findActiveApps().stream().filter(app -> entry.appCode().equals(app.appCode())).toList();
            if (matches.size() != 1) throw new IllegalArgumentException("EXTERNAL_SITE_APP_NOT_REGISTERED");
            var app = apps.requireAppContext(matches.getFirst().appId());
            for (var mode : entry.modes()) {
                if (values.putIfAbsent(new Key(app.appId(), entry.siteCode(), mode), new Policy(entry.siteCode(), entry.origin(), mode, mode == ExternalAuthMode.OAUTH ? entry.scopes() : Set.of(), mode == ExternalAuthMode.OAUTH ? entry.audience() : null)) != null) {
                    throw new IllegalArgumentException("EXTERNAL_SITE_REGISTRATION_DUPLICATE");
                }
            }
        }
        registered = Map.copyOf(values);
    }
    @Override public Policy require(Long appId, String siteCode, ExternalAuthMode mode) {
        var value = registered.get(new Key(appId, siteCode, mode));
        if (value == null) throw new CredentialException(ErrorType.FORBIDDEN, "EXTERNAL_SITE_CREDENTIAL_POLICY_MISSING");
        return value;
    }
}

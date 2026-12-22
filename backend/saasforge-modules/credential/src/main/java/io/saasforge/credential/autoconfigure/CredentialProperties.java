package io.saasforge.credential.autoconfigure;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Map;
import java.net.URI;

@ConfigurationProperties("saasforge.credential")
public record CredentialProperties(Keyring keyring, OAuth oauth) {
    public CredentialProperties {
        keyring = keyring == null ? new Keyring(null, Map.of()) : keyring;
        oauth = oauth == null ? new OAuth(null, false) : oauth;
    }

    public record Keyring(String activeVersion, Map<String, String> keys) {
        public Keyring { keys = keys == null ? Map.of() : Map.copyOf(keys); }
        @Override public String toString() { return "Keyring[REDACTED]"; }
    }
    public record OAuth(URI publicOrigin, boolean queryLoggingSanitized) { }
}

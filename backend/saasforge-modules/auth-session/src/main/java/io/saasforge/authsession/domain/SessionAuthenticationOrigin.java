package io.saasforge.authsession.domain;
import java.util.Objects;
public record SessionAuthenticationOrigin(Type type, String sourceCode, Long externalIdentityId, Long authenticationVersion) {
    public enum Type { NATIVE, EXTERNAL_IDENTITY }
    public SessionAuthenticationOrigin {
        Objects.requireNonNull(type, "authentication origin");
        if (type == Type.NATIVE && (sourceCode != null || externalIdentityId != null || authenticationVersion != null)
                || type == Type.EXTERNAL_IDENTITY && (sourceCode == null || sourceCode.length() > 64
                        || !sourceCode.matches("[a-z][a-z0-9-]*") || externalIdentityId == null || externalIdentityId <= 0 || authenticationVersion == null || authenticationVersion < 0)) {
            throw new IllegalArgumentException("Invalid session authentication origin");
        }
    }
    public static SessionAuthenticationOrigin nativeAuthentication() { return new SessionAuthenticationOrigin(Type.NATIVE, null, null, null); }
    public static SessionAuthenticationOrigin externalIdentity(String sourceCode, Long identityId, long authenticationVersion) {
        return new SessionAuthenticationOrigin(Type.EXTERNAL_IDENTITY, sourceCode, identityId, authenticationVersion);
    }
    public boolean external() { return type == Type.EXTERNAL_IDENTITY; }
}

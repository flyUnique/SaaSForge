package io.saasforge.httpclient.core.model;

public record HttpAuthenticationBinding(Long credentialBindingId, Long tlsBindingId, HttpAuthOptions options) {
    public HttpAuthenticationBinding {
        if (credentialBindingId != null && credentialBindingId <= 0 || tlsBindingId != null && tlsBindingId <= 0) {
            throw new IllegalArgumentException("HTTP_CREDENTIAL_BINDING_INVALID");
        }
        options = options == null ? HttpAuthOptions.empty() : options;
    }

    public static HttpAuthenticationBinding empty() { return new HttpAuthenticationBinding(null, null, HttpAuthOptions.empty()); }

    public void validateFor(HttpAuthType type) {
        if (type == HttpAuthType.NONE && credentialBindingId != null || type != HttpAuthType.NONE && credentialBindingId == null) {
            throw new IllegalArgumentException("HTTP_CREDENTIAL_BINDING_REQUIRED");
        }
        options.validateFor(type);
    }
}

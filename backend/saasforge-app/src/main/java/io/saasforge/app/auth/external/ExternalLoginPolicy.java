package io.saasforge.app.auth.external;

import io.saasforge.iam.core.directory.DirectorySourceKey;

import java.net.URI;

/** Server-owned binding between an external login provider and a registered web client. */
public interface ExternalLoginPolicy {
    String providerCode();

    Long appId();

    String clientCode();

    DirectorySourceKey sourceKey();

    URI callbackBaseUri();

    URI frontendCallbackUri();

    Long tenantId();

    default String tenantCode() { return null; }

    default String loginEntryCode() { return null; }
}

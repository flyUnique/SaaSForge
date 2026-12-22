package io.saasforge.sandbox.opensandbox;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.opensandbox.OpenSandboxProviderBindingCodec.OpenSandboxBinding;
import io.saasforge.sandbox.opensandbox.OpenSandboxSessionMaterialCodec.OpenSandboxSessionMaterial;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Instant;
import java.util.Objects;

public final class OpenSandboxRuntimeEndpointResolver {

    public OpenSandboxSessionMaterial resolve(
            OpenSandboxBinding binding,
            OpenSandboxSdkAdapter.RemoteEndpoint endpoint,
            OpenSandboxSdkAdapter.RemoteSandbox sandbox,
            SandboxRuntimeScope scope,
            String runtimeBearerToken,
            long generation,
            Instant accessExpiresAt
    ) {
        Objects.requireNonNull(binding, "binding must not be null");
        Objects.requireNonNull(endpoint, "endpoint must not be null");
        Objects.requireNonNull(sandbox, "sandbox must not be null");
        Objects.requireNonNull(scope, "scope must not be null");
        return new OpenSandboxSessionMaterial(
                sandbox.id(),
                operationsEndpoint(endpoint.endpoint(), binding.apiBaseUri()),
                endpoint.headers(),
                runtimeBearerToken,
                sandbox.state(),
                generation,
                sandbox.expiresAt(),
                Objects.requireNonNull(accessExpiresAt, "accessExpiresAt must not be null"),
                "cf-session-" + binding.logicalSandboxId(),
                binding.bindingDigest(),
                scope.tenantId(),
                scope.sourceAppId(),
                binding.logicalSandboxId());
    }

    private static URI operationsEndpoint(URI endpoint, URI controlPlaneEndpoint) {
        Objects.requireNonNull(endpoint, "endpoint URI must not be null");
        Objects.requireNonNull(controlPlaneEndpoint, "controlPlaneEndpoint must not be null");
        URI absoluteEndpoint = endpoint.toASCIIString().contains("://")
                ? endpoint
                : URI.create(controlPlaneEndpoint.getScheme() + "://" + endpoint.toASCIIString());
        String path = absoluteEndpoint.getRawPath() == null ? "" : absoluteEndpoint.getRawPath();
        if (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        if (!path.endsWith("/operations")) {
            path += "/operations";
        }
        try {
            return new URI(
                    absoluteEndpoint.getScheme(),
                    absoluteEndpoint.getRawUserInfo(),
                    absoluteEndpoint.getHost(),
                    absoluteEndpoint.getPort(),
                    path,
                    absoluteEndpoint.getRawQuery(),
                    null);
        } catch (URISyntaxException exception) {
            throw new IllegalArgumentException("OpenSandbox signed endpoint is invalid", exception);
        }
    }
}

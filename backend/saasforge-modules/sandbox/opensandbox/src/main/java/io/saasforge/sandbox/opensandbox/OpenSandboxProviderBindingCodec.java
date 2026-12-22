package io.saasforge.sandbox.opensandbox;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import io.saasforge.sandbox.core.runtime.SandboxLeaseLostException;
import io.saasforge.sandbox.core.runtime.SandboxProtocolException;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxContentDigests;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderCredentialDeriver;
import io.saasforge.sandbox.provider.SandboxProviderPreparationContext;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest;

import java.net.URI;
import java.util.Map;
import java.util.Objects;

public final class OpenSandboxProviderBindingCodec {

    private static final String RUNTIME_CREDENTIAL_PURPOSE = "opensandbox-runtime-v1";

    public static final String PROVIDER_CODE = "opensandbox";
    public static final String PROTOCOL_VERSION = "opensandbox-1.0.19-server-v0.2.2-runtime-v2";
    public static final String FORMAT = "opensandbox-binding-v2";

    private final ObjectMapper objectMapper;
    private final OpenSandboxMetadataTagCodec tagCodec;
    private final SandboxProviderCredentialDeriver credentialDeriver;

    public OpenSandboxProviderBindingCodec(
            ObjectMapper objectMapper,
            OpenSandboxMetadataTagCodec tagCodec,
            SandboxProviderCredentialDeriver credentialDeriver
    ) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null").rebuild()
                .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
                .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();
        this.tagCodec = Objects.requireNonNull(tagCodec, "tagCodec must not be null");
        this.credentialDeriver = Objects.requireNonNull(credentialDeriver, "credentialDeriver must not be null");
    }

    public SandboxPreparedProviderBinding prepare(
            SandboxProviderPreparationContext context,
            SandboxCreateProviderRequest request,
            Map<String, String> route
    ) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(route, "route must not be null");
        if (!context.sandboxId().equals(request.sandboxId())) {
            throw new IllegalArgumentException("binding sandbox does not match create request");
        }
        OpenSandboxRoute validated = validateRoute(route);
        URI apiBaseUri = validated.apiBaseUri();
        OpenSandboxControlAuthMode authMode = validated.authMode();
        String credentialReference = validated.credentialReference();
        String runtimeProfile = validated.runtimeProfile();
        String runtimeImageDigest = validated.runtimeImageDigest();
        int runtimePort = validated.runtimePort();
        String namespace = validated.namespace();
        String scopeTag = tagCodec.scopeTag(context.scope(), context.sandboxId());
        SandboxProviderCredentialDeriver.DerivedCredential runtimeCredential = credentialDeriver.deriveActive(
                RUNTIME_CREDENTIAL_PURPOSE,
                context.scope(),
                context.sandboxId(),
                context.operationId(),
                context.providerRouteDigest());
        BindingDocument document = new BindingDocument(
                apiBaseUri.toASCIIString(),
                authMode,
                credentialReference,
                runtimeProfile,
                runtimeImageDigest,
                runtimePort,
                namespace,
                runtimeCredential.keyVersion(),
                runtimeCredential.value(),
                scopeTag,
                context.providerRouteDigest(),
                context.scope().tenantId(),
                context.scope().sourceAppId(),
                context.sandboxId());
        byte[] bytes = write(document);
        return new SandboxPreparedProviderBinding(
                PROVIDER_CODE,
                PROTOCOL_VERSION,
                FORMAT,
                bytes,
                SandboxContentDigests.sha256(bytes),
                scopeTag, java.util.Set.of("runtimeBearerToken"));
    }

    public static OpenSandboxRoute validateRoute(Map<String, String> route) {
        Objects.requireNonNull(route, "route must not be null");
        URI apiBaseUri = apiBaseUri(required(route, "apiBaseUri"));
        if ("http".equalsIgnoreCase(apiBaseUri.getScheme()) && !isLoopback(apiBaseUri.getHost())) {
            throw new IllegalArgumentException("OpenSandbox HTTP routes must use a loopback host");
        }
        OpenSandboxControlAuthMode authMode = OpenSandboxControlAuthMode.parse(required(route, "authMode"));
        if (authMode == OpenSandboxControlAuthMode.NONE && !isLoopback(apiBaseUri.getHost())) {
            throw new IllegalArgumentException("OpenSandbox no-auth routes must use a loopback host");
        }
        return new OpenSandboxRoute(
                apiBaseUri,
                authMode,
                credentialReference(route, authMode),
                identifier(required(route, "runtimeProfile"), "runtimeProfile"),
                digest(required(route, "runtimeImageDigest"), "runtimeImageDigest"),
                port(required(route, "runtimePort")),
                identifier(required(route, "namespace"), "namespace"));
    }

    public OpenSandboxBinding decode(
            SandboxPreparedProviderBinding prepared,
            SandboxRuntimeScope scope,
            Long sandboxId
    ) {
        Objects.requireNonNull(prepared, "prepared must not be null");
        Objects.requireNonNull(scope, "scope must not be null");
        if (!PROVIDER_CODE.equals(prepared.providerCode())
                || !PROTOCOL_VERSION.equals(prepared.protocolVersion())
                || !FORMAT.equals(prepared.format())) {
            throw new SandboxProtocolException("OpenSandbox provider binding identity is invalid");
        }
        if (!SandboxContentDigests.sha256(prepared.canonicalPayload()).equals(prepared.digest())) {
            throw new SandboxProtocolException("OpenSandbox provider binding digest is invalid");
        }
        BindingDocument document = read(prepared.canonicalPayload());
        if (!scope.tenantId().equals(document.tenantId())
                || !scope.sourceAppId().equals(document.sourceAppId())
                || !sandboxId.equals(document.logicalSandboxId())
                || !prepared.providerScopeTag().equals(document.scopeTag())
                || !tagCodec.scopeTag(scope, sandboxId).equals(document.scopeTag())) {
            throw new SandboxLeaseLostException("OpenSandbox binding does not belong to the trusted sandbox scope");
        }
        return new OpenSandboxBinding(
                apiBaseUri(document.apiBaseUri()),
                Objects.requireNonNull(document.authMode(), "authMode must not be null"),
                bindingCredentialReference(document.credentialReference(), document.authMode()),
                identifier(document.runtimeProfile(), "runtimeProfile"),
                digest(document.runtimeImageDigest(), "runtimeImageDigest"),
                document.runtimePort(),
                identifier(document.namespace(), "namespace"),
                identifier(document.runtimeCredentialKeyVersion(), "runtimeCredentialKeyVersion"),
                runtimeBearerToken(document.runtimeBearerToken()),
                document.scopeTag(),
                digest(document.bindingDigest(), "bindingDigest"),
                document.tenantId(),
                document.sourceAppId(),
                document.logicalSandboxId());
    }

    private byte[] write(BindingDocument document) {
        try {
            return objectMapper.writeValueAsBytes(document);
        } catch (JacksonException exception) {
            throw new IllegalStateException("Cannot encode OpenSandbox provider binding", exception);
        }
    }

    private BindingDocument read(byte[] bytes) {
        try {
            return objectMapper.readValue(bytes, BindingDocument.class);
        } catch (JacksonException exception) {
            throw new SandboxProtocolException("OpenSandbox provider binding payload is invalid");
        }
    }

    public static io.saasforge.sandbox.port.SandboxProviderCredentialPort.Target controlTarget(
            URI endpoint, String profile, String image, int port, String namespace) {
        return new io.saasforge.sandbox.port.SandboxProviderCredentialPort.Target(
                OpenSandboxSdkAdapter.sdkBaseUri(endpoint),
                String.join("\n", profile, image, Integer.toString(port), namespace));
    }

    private static URI apiBaseUri(String value) {
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("apiBaseUri must be an absolute HTTP(S) URI", exception);
        }
        if (!uri.isAbsolute() || uri.getHost() == null || uri.getRawUserInfo() != null
                || uri.getRawFragment() != null || uri.getRawQuery() != null
                || !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))) {
            throw new IllegalArgumentException("apiBaseUri must be an absolute HTTP(S) URI without credentials, query or fragment");
        }
        OpenSandboxSdkAdapter.sdkBaseUri(uri);
        return uri;
    }

    private static int port(String value) {
        try {
            int port = Integer.parseInt(value);
            if (port <= 0 || port > 65535) {
                throw new IllegalArgumentException("runtimePort must be a valid port");
            }
            return port;
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("runtimePort must be a valid port", exception);
        }
    }

    private static String digest(String value, String name) {
        if (value == null || !value.matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException(name + " must be a sha256 digest");
        }
        return value;
    }

    private static String identifier(String value, String name) {
        if (value == null || !value.matches("^[A-Za-z0-9][A-Za-z0-9._:/-]{0,255}$")) {
            throw new IllegalArgumentException(name + " is invalid");
        }
        return value;
    }

    private static String runtimeBearerToken(String value) {
        if (value == null || !value.matches("^[A-Za-z0-9_-]{43}$")) {
            throw new SandboxProtocolException("OpenSandbox runtime bearer token is invalid");
        }
        return value;
    }

    private static String required(Map<String, String> route, String name) {
        String value = route.get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("OpenSandbox route is missing " + name);
        }
        return value;
    }

    private static String credentialReference(
            Map<String, String> route,
            OpenSandboxControlAuthMode authMode
    ) {
        if (authMode == OpenSandboxControlAuthMode.NONE) {
            String value = route.get("credentialRef");
            if (value != null && !value.isBlank()) {
                throw new IllegalArgumentException("credentialRef must be empty when authMode is NONE");
            }
            return null;
        }
        return identifier(required(route, "credentialRef"), "credentialRef");
    }

    private static String bindingCredentialReference(
            String credentialReference,
            OpenSandboxControlAuthMode authMode
    ) {
        if (authMode == OpenSandboxControlAuthMode.NONE) {
            if (credentialReference != null && !credentialReference.isBlank()) {
                throw new SandboxProtocolException("OpenSandbox no-auth binding contains a credential reference");
            }
            return null;
        }
        return identifier(credentialReference, "credentialReference");
    }

    static boolean isLoopback(String host) {
        String value = host.toLowerCase(java.util.Locale.ROOT);
        if (value.startsWith("[") && value.endsWith("]")) {
            value = value.substring(1, value.length() - 1);
        }
        return "localhost".equals(value) || "127.0.0.1".equals(value) || "::1".equals(value);
    }

    public record OpenSandboxRoute(
            URI apiBaseUri,
            OpenSandboxControlAuthMode authMode,
            String credentialReference,
            String runtimeProfile,
            String runtimeImageDigest,
            int runtimePort,
            String namespace
    ) {
    }

    public record OpenSandboxBinding(
            URI apiBaseUri,
            OpenSandboxControlAuthMode authMode,
            String credentialReference,
            String runtimeProfile,
            String runtimeImageDigest,
            int runtimePort,
            String namespace,
            String runtimeCredentialKeyVersion,
            String runtimeBearerToken,
            String scopeTag,
            String bindingDigest,
            Long tenantId,
            Long sourceAppId,
            Long logicalSandboxId
    ) {
    }

    private record BindingDocument(
            String apiBaseUri,
            OpenSandboxControlAuthMode authMode,
            String credentialReference,
            String runtimeProfile,
            String runtimeImageDigest,
            int runtimePort,
            String namespace,
            String runtimeCredentialKeyVersion,
            String runtimeBearerToken,
            String scopeTag,
            String bindingDigest,
            Long tenantId,
            Long sourceAppId,
            Long logicalSandboxId
    ) {
    }
}

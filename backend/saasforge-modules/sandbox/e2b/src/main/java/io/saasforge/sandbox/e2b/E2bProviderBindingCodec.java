package io.saasforge.sandbox.e2b;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import io.saasforge.sandbox.core.runtime.SandboxLeaseLostException;
import io.saasforge.sandbox.core.runtime.SandboxProtocolException;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxContentDigests;
import io.saasforge.sandbox.provider.SandboxExecutionPolicy;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderPreparationContext;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.sandbox.provider.SandboxProviderResourceAttempt;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest;
import io.saasforge.sandbox.provider.SandboxRecoveryMetadataCodec;
import io.saasforge.sandbox.provider.SandboxRouteConfiguration;

import java.net.URI;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class E2bProviderBindingCodec {

    public static final String FORMAT = "e2b-binding-v3";
    public static final Set<String> ROUTE_FIELDS = Set.of("controlBaseUri", "apiKeyReference", "templateId");

    private final ObjectMapper objectMapper;
    private final E2bSandboxProperties properties;
    private final SandboxRecoveryMetadataCodec recoveryMetadata = new SandboxRecoveryMetadataCodec();

    public E2bProviderBindingCodec(ObjectMapper objectMapper, E2bSandboxProperties properties) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null").rebuild()
                .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
                .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.properties.validate();
    }

    public SandboxPreparedProviderBinding prepareCreateBinding(
            SandboxProviderPreparationContext context,
            SandboxCreateProviderRequest request
    ) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(request, "request must not be null");
        if (!context.sandboxId().equals(request.sandboxId())) {
            throw new IllegalArgumentException("binding sandbox does not match create request");
        }
        Map<String, String> route = SandboxRouteConfiguration.parse(
                context.providerRouteSnapshot(), ROUTE_FIELDS, true);
        URI controlBaseUri = controlBaseUri(route);
        String apiKeyReference = identifier(required(route, "apiKeyReference"), "apiKeyReference");
        String templateId = identifier(required(route, "templateId"), "templateId");
        BindingDocument document = new BindingDocument(
                properties.getProviderCode(), properties.getProtocolVersion(),
                controlBaseUri.toASCIIString(), templateId, apiKeyReference,
                context.providerRouteDigest(), context.scope().tenantId(), context.scope().sourceAppId(),
                context.sandboxId(), request.executionPolicy());
        byte[] bytes = write(document);
        String digest = SandboxContentDigests.sha256(bytes);
        String scopeTag = recoveryMetadata.scopeTag(context.scope(), context.sandboxId());
        return new SandboxPreparedProviderBinding(
                properties.getProviderCode(), properties.getProtocolVersion(), FORMAT, bytes, digest, scopeTag, java.util.Set.of());
    }

    public ValidatedBinding validate(SandboxProviderRequestContext context) {
        Objects.requireNonNull(context, "context must not be null");
        SandboxPreparedProviderBinding prepared = context.preparedBinding();
        if (!properties.getProviderCode().equals(prepared.providerCode())
                || !properties.getProtocolVersion().equals(prepared.protocolVersion())
                || !FORMAT.equals(prepared.format())) {
            throw new SandboxProtocolException("provider binding does not match the pinned E2B provider");
        }
        if (!SandboxContentDigests.sha256(prepared.canonicalPayload()).equals(prepared.digest())) {
            throw new SandboxProtocolException("E2B provider binding digest is invalid");
        }
        BindingDocument document = read(prepared.canonicalPayload());
        if (!properties.getProviderCode().equals(document.providerCode())
                || !properties.getProtocolVersion().equals(document.protocolVersion())) {
            throw new SandboxProtocolException("E2B provider binding configuration is stale");
        }
        URI controlBaseUri = validatedControlBaseUri(document.controlBaseUri());
        if (!context.scope().tenantId().equals(document.tenantId())
                || !context.scope().sourceAppId().equals(document.sourceAppId())
                || !context.operationIdentity().sandboxId().equals(document.logicalSandboxId())) {
            throw new SandboxLeaseLostException("E2B provider binding does not belong to the request scope");
        }
        String expected = recoveryMetadata.scopeTag(context.scope(), document.logicalSandboxId());
        if (!expected.equals(prepared.providerScopeTag())) {
            throw new SandboxLeaseLostException("E2B provider binding scope tag is invalid");
        }
        return new ValidatedBinding(
                controlBaseUri, identifier(document.templateId(), "templateId"),
                identifier(document.apiKeyReference(), "apiKeyReference"), document.logicalSandboxId(),
                prepared.digest(), document);
    }

    public void validateRoute(String snapshot) {
        Map<String, String> route = SandboxRouteConfiguration.parse(snapshot, ROUTE_FIELDS, false);
        controlBaseUri(route);
        identifier(required(route, "apiKeyReference"), "apiKeyReference");
        identifier(required(route, "templateId"), "templateId");
    }

    public ValidatedRoute validatedRoute(String snapshot) {
        Map<String, String> route = SandboxRouteConfiguration.parse(snapshot, ROUTE_FIELDS, false);
        return new ValidatedRoute(
                controlBaseUri(route),
                identifier(required(route, "apiKeyReference"), "apiKeyReference"),
                identifier(required(route, "templateId"), "templateId")
        );
    }

    public static io.saasforge.sandbox.port.SandboxProviderCredentialPort.Target controlTarget(URI uri, String templateId) {
        return new io.saasforge.sandbox.port.SandboxProviderCredentialPort.Target(
                GeneratedE2bControlPlaneClient.controlUri(uri), identifier(templateId, "templateId"));
    }

    private URI controlBaseUri(Map<String, String> route) {
        return validatedControlBaseUri(required(route, "controlBaseUri"));
    }

    private URI validatedControlBaseUri(String value) {
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("controlBaseUri must be a valid URI", exception);
        }
        properties.validateControlUri(uri);
        return uri;
    }

    public String resourceAttemptTag(
            SandboxRuntimeScope scope,
            Long logicalSandboxId,
            String bindingDigest,
            SandboxProviderResourceAttempt attempt
    ) {
        requireDigest(bindingDigest, "bindingDigest");
        Objects.requireNonNull(attempt, "attempt must not be null");
        return recoveryMetadata.attemptTag(
                scope, logicalSandboxId, attempt.operationId(), attempt.canonicalRequestDigest());
    }

    public Map<String, String> recoveryMetadata(
            SandboxRuntimeScope scope,
            Long logicalSandboxId,
            String bindingDigest,
            SandboxProviderResourceAttempt attempt
    ) {
        return recoveryMetadata.metadata(
                recoveryMetadata.scopeTag(scope, logicalSandboxId),
                resourceAttemptTag(scope, logicalSandboxId, bindingDigest, attempt),
                attempt.canonicalRequestDigest(),
                bindingDigest);
    }

    private byte[] write(BindingDocument document) {
        try {
            return objectMapper.writeValueAsBytes(document);
        } catch (JacksonException exception) {
            throw new IllegalStateException("failed to encode E2B provider binding", exception);
        }
    }

    private BindingDocument read(byte[] bytes) {
        try {
            return objectMapper.readValue(bytes, BindingDocument.class);
        } catch (JacksonException exception) {
            throw new SandboxProtocolException("E2B provider binding payload is invalid");
        }
    }

    private static String required(Map<String, String> route, String name) {
        String value = route.get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("E2B route is missing " + name);
        }
        return value;
    }

    private static String identifier(String value, String name) {
        if (value == null || !value.matches("^[A-Za-z0-9][A-Za-z0-9._:/-]{0,255}$")) {
            throw new IllegalArgumentException(name + " is invalid");
        }
        return value;
    }

    private static String requireDigest(String value, String name) {
        if (value == null || !value.matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException(name + " must be a sha256 digest");
        }
        return value;
    }

    public record ValidatedBinding(
            URI controlBaseUri,
            String templateId,
            String apiKeyReference,
            Long logicalSandboxId,
            String bindingDigest,
            BindingDocument canonicalPayload
    ) {
        public ValidatedBinding {
            Objects.requireNonNull(controlBaseUri, "controlBaseUri must not be null");
            identifier(templateId, "templateId");
            identifier(apiKeyReference, "apiKeyReference");
            if (logicalSandboxId == null || logicalSandboxId <= 0) {
                throw new IllegalArgumentException("logicalSandboxId must be positive");
            }
            if (bindingDigest == null || !bindingDigest.matches("^sha256:[0-9a-f]{64}$")) {
                throw new IllegalArgumentException("bindingDigest must be a sha256 digest");
            }
            Objects.requireNonNull(canonicalPayload, "canonicalPayload must not be null");
        }
    }

    public record ValidatedRoute(URI controlBaseUri, String apiKeyReference, String templateId) {
        public ValidatedRoute {
            Objects.requireNonNull(controlBaseUri, "controlBaseUri must not be null");
            identifier(apiKeyReference, "apiKeyReference");
            identifier(templateId, "templateId");
        }
    }

    public record BindingDocument(
            String providerCode,
            String protocolVersion,
            String controlBaseUri,
            String templateId,
            String apiKeyReference,
            String providerRouteDigest,
            Long tenantId,
            Long sourceAppId,
            Long logicalSandboxId,
            SandboxExecutionPolicy executionPolicy
    ) {
        public BindingDocument {
            Objects.requireNonNull(executionPolicy, "executionPolicy must not be null");
        }
    }
}

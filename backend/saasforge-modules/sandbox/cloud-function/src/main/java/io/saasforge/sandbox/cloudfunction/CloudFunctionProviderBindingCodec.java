package io.saasforge.sandbox.cloudfunction;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import io.saasforge.managedfunction.application.ManagedFunctionRouteBinding;
import io.saasforge.managedfunction.application.ManagedFunctionRouteBindingService;
import io.saasforge.managedfunction.application.ManagedFunctionRouteReference;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.domain.ManagedFunctionSessionRoutingType;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.sandbox.core.runtime.SandboxLeaseLostException;
import io.saasforge.sandbox.core.runtime.SandboxProtocolException;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxContentDigests;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderPreparationContext;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest;
import io.saasforge.sandbox.provider.SandboxRecoveryMetadataCodec;

import java.util.Map;
import java.util.Objects;

public final class CloudFunctionProviderBindingCodec {

    public static final String PROVIDER_CODE = "cloud-function";
    public static final String PROTOCOL_VERSION = "saasforge-cloud-function-v3";
    public static final String FORMAT = "cloud-function-binding-v3";

    private final ObjectMapper objectMapper;
    private final ManagedFunctionRouteBindingService routeBindingService;
    private final CloudFunctionCredentials managedCredentials;
    private final SandboxRecoveryMetadataCodec recoveryMetadata = new SandboxRecoveryMetadataCodec();

    public CloudFunctionProviderBindingCodec(
            ObjectMapper objectMapper,
            ManagedFunctionRouteBindingService routeBindingService
    ) {
        this(objectMapper, routeBindingService, null);
    }

    public CloudFunctionProviderBindingCodec(ObjectMapper objectMapper, ManagedFunctionRouteBindingService routeBindingService,
            CloudFunctionCredentials managedCredentials) {
        this.managedCredentials = managedCredentials;
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null").rebuild().build()
                .rebuild().findAndAddModules()
                .disable(tools.jackson.databind.cfg.DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
                .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
                .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();
        this.routeBindingService = Objects.requireNonNull(
                routeBindingService,
                "routeBindingService must not be null");
    }

    public SandboxPreparedProviderBinding prepare(
            SandboxProviderPreparationContext context,
            SandboxCreateProviderRequest request,
            Map<String, String> route
    ) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(request, "request must not be null");
        if (!context.sandboxId().equals(request.sandboxId())) {
            throw new IllegalArgumentException("binding sandbox does not match create request");
        }
        String functionCode = functionCode(route);
        String runtimeCredentialReference = identifier(
                route.get("runtimeCredentialReference"), "runtimeCredentialReference");
        String workspaceBinding = identifier(route.get("workspaceBinding"), "workspaceBinding");
        String scopeTag = recoveryMetadata.scopeTag(context.scope(), context.sandboxId());
        ManagedFunctionRouteBinding managedFunction = routeBindingService.bind(
                ManagedFunctionRouteReference.app(context.scope().sourceAppId()),
                functionCode,
                scopeTag);
        validateTarget(managedFunction);
        CloudFunctionProviderBinding document = new CloudFunctionProviderBinding(
                managedFunction,
                context.providerRouteDigest(),
                runtimeCredentialReference,
                workspaceBinding,
                scopeTag,
                context.scope().tenantId(),
                context.scope().sourceAppId(),
                context.sandboxId());
        if (managedCredentials != null) managedCredentials.requirePrepared(context, document);
        byte[] bytes = write(document);
        return new SandboxPreparedProviderBinding(
                PROVIDER_CODE,
                PROTOCOL_VERSION,
                FORMAT,
                bytes,
                SandboxContentDigests.sha256(bytes),
                scopeTag, java.util.Set.of());
    }

    public CloudFunctionProviderBinding decode(
            SandboxPreparedProviderBinding prepared,
            SandboxRuntimeScope scope,
            Long sandboxId
    ) {
        Objects.requireNonNull(prepared, "prepared must not be null");
        Objects.requireNonNull(scope, "scope must not be null");
        if (!PROVIDER_CODE.equals(prepared.providerCode())
                || !PROTOCOL_VERSION.equals(prepared.protocolVersion())
                || !FORMAT.equals(prepared.format())) {
            throw new SandboxProtocolException("cloud-function provider binding identity is invalid");
        }
        if (!SandboxContentDigests.sha256(prepared.canonicalPayload()).equals(prepared.digest())) {
            throw new SandboxProtocolException("cloud-function provider binding digest is invalid");
        }
        CloudFunctionProviderBinding decoded = read(prepared.canonicalPayload());
        String expectedScopeTag = recoveryMetadata.scopeTag(scope, sandboxId);
        if (!scope.tenantId().equals(decoded.tenantId())
                || !scope.sourceAppId().equals(decoded.sourceAppId())
                || !sandboxId.equals(decoded.logicalSandboxId())
                || !expectedScopeTag.equals(prepared.providerScopeTag())
                || !expectedScopeTag.equals(decoded.providerScopeTag())
                || !expectedScopeTag.equals(decoded.managedFunction().affinityKey())
                || decoded.managedFunction().routeReference().scope()
                != io.saasforge.metadata.MetadataScope.APP
                || !scope.sourceAppId().equals(decoded.managedFunction().routeReference().appId())) {
            throw new SandboxLeaseLostException("cloud-function binding does not belong to the trusted sandbox scope");
        }
        validateTarget(decoded.managedFunction());
        return decoded;
    }

    ManagedFunctionRouteBinding bindRoute(
            ManagedFunctionRouteReference reference,
            String functionCode,
            String affinityKey
    ) {
        return routeBindingService.bind(reference, functionCode, affinityKey);
    }

    public static void validateTarget(ManagedFunctionRouteBinding binding) {
        Objects.requireNonNull(binding, "binding must not be null");
        var target = binding.target();
        if (target.platform() != ManagedFunctionPlatform.ALIYUN_FC
                && target.platform() != ManagedFunctionPlatform.TENCENT_SCF) {
            throw new IllegalArgumentException("cloud sandbox target must support native sessions");
        }
        if (!target.enabled()
                || target.transport() != ManagedFunctionTransport.DIRECT_HTTP
                || target.invocationMode() != InvocationMode.SYNC
                || target.sessionRouting().type() == ManagedFunctionSessionRoutingType.NONE) {
            throw new IllegalArgumentException(
                    "cloud sandbox target must be enabled SYNC Direct HTTP with Session Header or Cookie routing");
        }
        if (target.controlPlaneProfileCode() == null
                || target.region() == null
                || target.functionName() == null
                || target.qualifier() == null
                || target.endpoint() == null
                || !"https".equalsIgnoreCase(target.endpoint().getScheme())) {
            throw new IllegalArgumentException(
                    "cloud sandbox target requires profile, region, function, qualifier and HTTPS endpoint");
        }
    }

    private byte[] write(CloudFunctionProviderBinding document) {
        try {
            return objectMapper.writeValueAsBytes(document);
        } catch (JacksonException exception) {
            throw new IllegalStateException("Cannot encode cloud-function provider binding", exception);
        }
    }

    private CloudFunctionProviderBinding read(byte[] bytes) {
        try {
            return objectMapper.readValue(bytes, CloudFunctionProviderBinding.class);
        } catch (JacksonException exception) {
            throw new SandboxProtocolException("cloud-function provider binding payload is invalid");
        }
    }

    private static String functionCode(Map<String, String> route) {
        Objects.requireNonNull(route, "route must not be null");
        String value = route.get("functionCode");
        if (value == null || !value.matches("^[A-Za-z][A-Za-z0-9._-]{0,127}$")) {
            throw new IllegalArgumentException("cloud-function route functionCode is invalid");
        }
        return value;
    }

    private static String identifier(String value, String name) {
        if (value == null || !value.matches("^[A-Za-z0-9][A-Za-z0-9._:/-]{0,255}$")) {
            throw new IllegalArgumentException("cloud-function route " + name + " is invalid");
        }
        return value;
    }

}

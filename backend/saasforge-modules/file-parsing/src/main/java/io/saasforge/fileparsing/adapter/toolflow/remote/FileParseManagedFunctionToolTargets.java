package io.saasforge.fileparsing.adapter.toolflow.remote;

import io.saasforge.fileparsing.core.toolflow.remote.FileParseRemoteToolSourceSnapshot;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicies;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceRegistration;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding;
import io.saasforge.fileparsing.core.toolflow.remote.FileParseToolCompletion;
import io.saasforge.fileparsing.core.toolflow.remote.FileParseToolInvocation;
import io.saasforge.fileparsing.core.toolflow.remote.VerifiedRemoteExecution;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.transform.FileParseImplementationDigests;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeTargetSource;
import io.saasforge.fileparsing.port.toolflow.FileParseRemoteTool;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import io.saasforge.fileparsing.port.toolflow.FileParseToolFunctionDefinitionProvider;
import io.saasforge.managedfunction.adapter.envelope.ManagedFunctionEnvelopeCodec;
import io.saasforge.managedfunction.application.FunctionDefinition;
import io.saasforge.managedfunction.application.FunctionDefinitionRegistry;
import io.saasforge.managedfunction.application.ManagedFunctionNativeInvocationService;
import io.saasforge.managedfunction.application.ManagedFunctionRouteSource;
import io.saasforge.managedfunction.application.ManagedFunctionService;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.RemoteFunctionInvoker;
import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.springframework.util.ClassUtils;

/** Metadata-only qualification of explicitly declared Tool-v1 functions and exact App-owned HTTP routes. */
public final class FileParseManagedFunctionToolTargets implements FileParseFlowNativeTargetSource {
    private record Definition(FunctionDefinition value, FileParseToolFunctionDefinitionProvider provider) { }
    public record Resolved(FileParseFlowToolTargetBinding binding, FunctionDefinition definition, ManagedFunctionTargetSnapshot target,
            FileParseResourcePolicy resource, Duration timeout, int maximumInputBytes, int maximumOutputBytes, Optional<URI> callbackBase) { }
    private final Map<String, Definition> definitions;
    private final ManagedFunctionRouteSource routes;
    private final List<RemoteFunctionInvoker> invokers;
    private final List<FileParseResourceRegistration> resources;
    private final FileParsingProperties properties;
    private final Optional<URI> callbackBase;

    public FileParseManagedFunctionToolTargets(FunctionDefinitionRegistry registry, List<FileParseToolFunctionDefinitionProvider> providers,
            ManagedFunctionRouteSource routes, List<RemoteFunctionInvoker> invokers, List<FileParseResourceRegistration> resources,
            FileParsingProperties properties, Optional<URI> callbackBase) {
        Objects.requireNonNull(registry); this.routes = Objects.requireNonNull(routes); this.invokers = List.copyOf(invokers);
        this.resources = List.copyOf(resources); this.properties = Objects.requireNonNull(properties); this.callbackBase = Objects.requireNonNull(callbackBase);
        callbackBase.ifPresent(uri -> require(uri.isAbsolute() && uri.getHost() != null && Set.of("http", "https").contains(uri.getScheme())
                && uri.getUserInfo() == null && uri.getQuery() == null && uri.getFragment() == null));
        var actual = new LinkedHashMap<String, Definition>();
        for (var provider : providers) for (var definition : List.copyOf(provider.definitions())) {
            require(registry.find(definition.functionCode()).filter(definition::equals).isPresent() && provider.implementation() != null);
            require(actual.putIfAbsent(definition.functionCode(), new Definition(definition, provider)) == null);
        }
        definitions = Map.copyOf(actual);
    }

    @Override public boolean supports(FileParseTool tool) {
        return tool instanceof FileParseRemoteTool remote && remote.producer() == VerifiedRemoteExecution.Producer.MANAGED_FUNCTION;
    }

    @Override public FileParseFlowToolTargetBinding qualify(FileParseFlowCompileRequest request, FileParseFlowNodeDefinition.Tool definition, FileParseTool tool) {
        require(request.scope() instanceof ExpressionScopeKey.App && tool instanceof FileParseRemoteTool);
        return resolve(((ExpressionScopeKey.App) request.scope()).appId(), definition.parameters(), (FileParseRemoteTool) tool).binding();
    }

    public Resolved resolve(Long appId, Map<String, Object> parameters, FileParseRemoteTool tool) {
        require(appId != null && appId > 0 && supports(tool) && tool.descriptor().effectClass() == FileParseToolDescriptor.EffectClass.EXTERNAL_CALL
                && tool.descriptor().portGrants().contains(FileParseToolDescriptor.PortGrant.REMOTE_TOOL));
        require(tool.outputContentTypes().keySet().equals(tool.descriptor().outputRoles()));
        tool.outputContentTypes().forEach((role,type)->require(io.saasforge.fileparsing.core.stage.FileParseStageOutputArtifactPolicy.forRole(role).allowedContentTypes().contains(type)));
        var profile = JsonContractSupport.strictMapper().valueToTree(parameters.get("executionProfile"));
        require(profile.isObject() && profile.size() == 3 && profile.path("code").isString() && profile.path("version").isString() && profile.path("targetCode").isString());
        String code = profile.path("code").asString(), version = profile.path("version").asString(), targetCode = profile.path("targetCode").asString();
        require(!version.equalsIgnoreCase("latest"));
        var declared = definitions.get(code); require(declared != null);
        var definition = declared.value();
        var candidates = routes.targetSnapshots(appId, code).stream().filter(target -> target.enabled() && target.code().equals(targetCode)
                && target.routeConfigVersion().equals(version)).toList();
        require(candidates.size() == 1); var target = candidates.getFirst();
        require(definition.allowedModes().contains(target.invocationMode()) && definition.allowedTransports().contains(target.transport())
                && target.transport() == ManagedFunctionTransport.DIRECT_HTTP && (target.invocationMode() != InvocationMode.ASYNC || callbackBase.isPresent()));
        var installed = invokers.stream().filter(invoker -> invoker.transport() == target.transport()).toList(); require(installed.size() == 1);
        long seconds = Math.min(tool.descriptor().resourceLimits().timeoutSeconds(), Math.min(300, Math.min(definition.timeout().toSeconds(), target.timeout().toSeconds())));
        require(seconds >= 1);
        var resource = FileParseResourcePolicies.resolve(appId, "managed-function", target.code(), code + "." + version, resources, properties);
        var providerImplementation = declared.provider().implementation();
        var implementation = new ExpressionImplementationManifest(Map.of(
                "managed-function-tool-runtime", "sha256:" + FileParseImplementationDigests.of(FileParseManagedFunctionToolTargets.class, FileParseRemoteToolInvocation.class,
                        ManagedFunctionToolExecutor.class, ManagedFunctionToolSource.class, FileParseRemoteToolSourceSnapshot.class, FileParseToolEnvelopeCodec.class,
                        FileParseManagedFunctionToolExecution.class,FileParseProductionRemoteBindings.class,FileParseRemoteToolInputs.class,FileParseRemoteToolFiles.class,FileParseRemoteArtifacts.class,FileParseRemoteToolProjection.class,FileParseRemoteToolOutcomes.class,
                        io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome.class,io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowNativeProofVerifier.class,
                        io.saasforge.file.application.InternalArtifactApplicationService.class,io.saasforge.file.application.VerifiedInternalArtifactUpload.class,io.saasforge.file.application.FileApplicationService.class,
                        FileParseToolInvocation.class, FileParseToolCompletion.class, ManagedFunctionNativeInvocationService.class, ManagedFunctionService.class,
                        ManagedFunctionEnvelopeCodec.class, FunctionDefinitionRegistry.class),
                "managed-function-invoker", "sha256:" + FileParseImplementationDigests.of(ClassUtils.getUserClass(installed.getFirst())),
                "managed-function-definition-provider", "sha256:" + FileParseImplementationDigests.of(ClassUtils.getUserClass(declared.provider())),
                "remote-software-tool", "sha256:" + tool.descriptor().implementationDigest(),
                "remote-software-runtime", "sha256:" + FileParseImplementationDigests.of(ClassUtils.getUserClass(tool))),
                Map.of("declared-tool-function", providerImplementation.digest(), "java-runtime", "sha256:" + digest(Map.of(
                        "version", Runtime.version().toString(), "vendor", System.getProperty("java.vendor", "unknown")))), Map.of());
        var snapshot = new LinkedHashMap<String, Object>();
        snapshot.put("consumerAppId", appId); snapshot.put("functionCode", definition.functionCode());
        snapshot.put("modes", definition.allowedModes().stream().map(Enum::name).sorted().toList());
        snapshot.put("transports", definition.allowedTransports().stream().map(Enum::name).sorted().toList());
        snapshot.put("functionTimeout", definition.timeout().toString()); snapshot.put("maximumInputBytes", definition.maxInputBytes());
        snapshot.put("maximumOutputBytes", definition.maxOutputBytes()); snapshot.put("target", target); snapshot.put("implementation", implementation.digest());
        snapshot.put("callbackBase", target.invocationMode() == InvocationMode.ASYNC ? callbackBase.orElseThrow().toString() : "");
        String definitionDigest = digest(snapshot); snapshot.put("resourcePolicy", Map.of("digest", resource.digest(), "generation", resource.generation())); snapshot.put("effectiveTimeoutSeconds", seconds);
        var binding = new FileParseFlowToolTargetBinding(appId, tool.descriptor().code(), tool.descriptor().version(), digest(parameters),
                FileParseFlowToolTargetBinding.Kind.REMOTE_TOOL, code, version, definitionDigest, digest(snapshot), implementation);
        return new Resolved(binding, definition, target, resource, Duration.ofSeconds(seconds),
                Math.min(1048576, Math.min(definition.maxInputBytes(), tool.descriptor().resourceLimits().maximumInputBytes())),
                Math.min(1048576, definition.maxOutputBytes()), callbackBase);
    }

    private static String digest(Object value) { return CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(value)); }
    private static void require(boolean valid) { if (!valid) throw new IllegalArgumentException("FLOW_MANAGED_TOOL_TARGET_UNAVAILABLE"); }
}

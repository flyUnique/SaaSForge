package io.saasforge.app.sandbox.fileparsing;

import io.saasforge.app.sandbox.execution.SandboxProcessExecutionConfigParser;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.fileparsing.adapter.toolflow.remote.FileParseToolEnvelopeCodec;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicies;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceRegistration;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.stage.FileParseStageOutputArtifactPolicy;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding;
import io.saasforge.fileparsing.core.toolflow.remote.VerifiedRemoteExecution;
import io.saasforge.fileparsing.core.transform.FileParseImplementationDigests;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeTargetSource;
import io.saasforge.fileparsing.port.toolflow.FileParseRemoteTool;
import io.saasforge.fileparsing.port.toolflow.FileParseRemoteToolExecutionProvider;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.sandbox.application.execution.ExecuteSandboxProcessCommand;
import io.saasforge.sandbox.application.execution.SandboxExecutionAuthority;
import io.saasforge.sandbox.application.execution.SandboxExecutionFacade;
import io.saasforge.sandbox.application.execution.SandboxInlineInputArtifact;
import io.saasforge.sandbox.application.execution.SandboxNativeExecutionCall;
import io.saasforge.sandbox.application.execution.SandboxNativeExecutionReferences;
import io.saasforge.sandbox.application.execution.SandboxNativeExecutionService;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxConfigurationRepository;
import io.saasforge.sandbox.port.SandboxNativeExecutionRepository;
import io.saasforge.sandbox.provider.SandboxContentDigests;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.util.ClassUtils;

/** Exact metadata qualification plus the actual owner/native execution adapter; resolution has no File/provider IO. */
public final class FileParsingSandboxToolTargets implements FileParseFlowNativeTargetSource, FileParseRemoteToolExecutionProvider {
    private final List<FileParsingSandboxToolProfileProvider> providers;
    private final SandboxConfigurationRepository metadata;
    private final SandboxExecutionFacade facade;
    private final SandboxNativeExecutionRepository facts;
    private final SandboxNativeExecutionService service;
    private final FileParsingProperties properties;
    private final List<FileParseResourceRegistration> resources;
    private final FileParseToolEnvelopeCodec codec = new FileParseToolEnvelopeCodec(JsonContractSupport.strictMapper());
    public FileParsingSandboxToolTargets(List<FileParsingSandboxToolProfileProvider> providers, SandboxConfigurationRepository metadata,
            SandboxExecutionFacade facade, SandboxNativeExecutionRepository facts, SandboxNativeExecutionService service,
            FileParsingProperties properties, List<FileParseResourceRegistration> resources) {
        this.providers = List.copyOf(providers); this.metadata = Objects.requireNonNull(metadata); this.facade = Objects.requireNonNull(facade);
        this.facts = Objects.requireNonNull(facts); this.service = Objects.requireNonNull(service);
        this.properties = Objects.requireNonNull(properties); this.resources = List.copyOf(resources);
    }
    @Override public VerifiedRemoteExecution.Producer producer() { return VerifiedRemoteExecution.Producer.SANDBOX; }
    @Override public boolean supports(FileParseTool tool) { return tool instanceof FileParseRemoteTool remote && remote.producer() == producer(); }
    @Override public FileParseFlowToolTargetBinding qualify(FileParseFlowCompileRequest request, FileParseFlowNodeDefinition.Tool definition, FileParseTool tool) {
        require(request.scope() instanceof ExpressionScopeKey.App && supports(tool));
        return resolve(((ExpressionScopeKey.App)request.scope()).appId(), definition.parameters(), (FileParseRemoteTool)tool).target();
    }
    @Override public Resolved resolve(Long appId, Map<String,Object> parameters, FileParseRemoteTool tool) {
        require(appId != null && appId > 0 && supports(tool) && facade.supportsNativeSelection() && facade.supportsNativeLimits() && facade.supportsNativeCapture());
        require(tool.outputContentTypes().keySet().equals(tool.descriptor().outputRoles()));
        tool.outputContentTypes().forEach((role,type) -> require(FileParseStageOutputArtifactPolicy.forRole(role).allowedContentTypes().contains(type)));
        var profile = JsonContractSupport.strictMapper().valueToTree(parameters.get("executionProfile"));
        require(profile.isObject() && profile.size()==2 && profile.path("code").isString() && profile.path("version").isString());
        var matches = providers.stream().flatMap(provider -> provider.definitions(appId).stream().map(value -> Map.entry(provider,value)))
                .filter(entry -> entry.getValue().code().equals(profile.path("code").asString()) && entry.getValue().version().equals(profile.path("version").asString())).toList();
        require(matches.size()==1); var provider=matches.getFirst().getKey(); var definition=matches.getFirst().getValue(); var config=definition.config();
        var scopes=config.resourceScopes();
        var template=metadata.findTemplate(scopes.template(), metadataApp(scopes.template(),appId),config.templateCode(),config.templateVersion()).orElseThrow(FileParsingSandboxToolTargets::unavailable);
        var policy=metadata.findProfile(scopes.profile(),metadataApp(scopes.profile(),appId),config.profileCode(),config.profileVersion()).orElseThrow(FileParsingSandboxToolTargets::unavailable);
        var route=metadata.findProviderRoute(scopes.providerRoute(),metadataApp(scopes.providerRoute(),appId),config.providerRouteCode(),config.providerRouteVersion()).orElseThrow(FileParsingSandboxToolTargets::unavailable);
        require(template.enabled() && template.publishedAt()!=null && template.scope()==scopes.template() && Objects.equals(template.appId(),metadataApp(template.scope(),appId))
                && template.code().equals(config.templateCode()) && template.version()==config.templateVersion());
        require(policy.enabled() && policy.publishedAt()!=null && policy.scope()==scopes.profile() && Objects.equals(policy.appId(),metadataApp(policy.scope(),appId))
                && policy.code().equals(config.profileCode()) && policy.version()==config.profileVersion() && policy.networkAllowed());
        require(route.enabled() && route.publishedAt()!=null && route.scope()==scopes.providerRoute() && Objects.equals(route.appId(),metadataApp(route.scope(),appId))
                && route.code().equals(config.providerRouteCode()) && route.version()==config.providerRouteVersion()
                && route.templateScope()==template.scope() && Objects.equals(route.templateAppId(),template.appId()) && route.templateCode().equals(template.code())
                && route.templateVersion()==template.version() && route.templateDigest().equals(template.digest()));
        long seconds=Math.min(300,Math.min(policy.ttlSeconds(),Math.min(config.waitTimeout().toSeconds(),tool.descriptor().resourceLimits().timeoutSeconds())));
        require(seconds>=1 && config.limits().wallClockTimeout().compareTo(Duration.ofSeconds(seconds))<=0);
        var resource=FileParseResourcePolicies.resolve(appId,"sandbox",route.code(),definition.code()+"."+definition.version(),resources,properties);
        var implementation=new ExpressionImplementationManifest(Map.of(
                "sandbox-tool-runtime","sha256:"+FileParseImplementationDigests.of(FileParsingSandboxToolTargets.class,FileParsingSandboxToolExecutor.class,
                        FileParsingSandboxToolSource.class,FileParsingSandboxNativeInspection.class,SandboxNativeExecutionService.class,
                        io.saasforge.fileparsing.adapter.toolflow.remote.FileParseProductionRemoteBindings.class,
                        io.saasforge.fileparsing.adapter.toolflow.remote.FileParseRemoteToolFiles.class,
                        io.saasforge.fileparsing.adapter.toolflow.remote.FileParseRemoteArtifacts.class,
                        io.saasforge.fileparsing.adapter.toolflow.remote.FileParseRemoteToolProjection.class,FileParseToolEnvelopeCodec.class),
                "sandbox-facade","sha256:"+FileParseImplementationDigests.of(ClassUtils.getUserClass(facade)),
                "sandbox-tool-provider","sha256:"+FileParseImplementationDigests.of(ClassUtils.getUserClass(provider)),
                "remote-software","sha256:"+FileParseImplementationDigests.of(ClassUtils.getUserClass(tool))),
                Map.of("declared-tool-sdk",definition.implementation().digest(),"software", "sha256:"+tool.descriptor().implementationDigest()),Map.of());
        var nativeTarget=new SandboxNativeExecutionCall.Target("FILE_PARSE_TOOL", "tool:"+digest(Map.of("app",appId,"code",definition.code(),"version",definition.version())),
                definition.actorType(),config.templateCode(),config.templateVersion(),config.profileCode(),config.profileVersion(),config.providerRouteCode(),config.providerRouteVersion(),
                scopes,template.digest(),policy.digest(),route.routeDigest(),digest(config.processSpec()),config.outputPathSet(),
                Math.min(1048576,tool.descriptor().resourceLimits().maximumInputBytes()),Math.min(1048576,config.limits().outputBytes()));
        String targetDigest=digest(Map.of("app",appId,"definition",definition,"target",nativeTarget,"implementation",implementation.digest()));
        var binding=new FileParseFlowToolTargetBinding(appId,tool.descriptor().code(),tool.descriptor().version(),digest(parameters),FileParseFlowToolTargetBinding.Kind.REMOTE_TOOL,
                definition.code(),definition.version(),targetDigest,digest(Map.of("definition",targetDigest,"resource",resource.digest(),"generation",resource.generation(),"timeout",seconds)),implementation);
        return new Resolved(binding,resource,Duration.ofSeconds(seconds),invocation -> new FileParsingSandboxToolExecutor(invocation.lease(),invocation.snapshot(),nativeTarget,
                invocation.requester(),facts,service,codec,invocation.current(),identity -> {
                    var scope=identity.owner().scope();var runtime=new SandboxRuntimeScope(scope.tenantId(),scope.sourceAppId());
                    var original=facts.find(runtime,identity.nativeReference().id()).orElseThrow(FileParsingSandboxToolTargets::unavailable);
                    var saved=FileParsingSandboxToolSource.snapshot(original);
                    require(saved.identity(original.call().callIdentity(),identity.nativeReference()).equals(identity));
                    byte[] bytes=JsonContractSupport.canonicalJson(JsonContractSupport.strictMapper().valueToTree(invocation.payload().apply(identity,saved.reservations()))).getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    require(bytes.length<=nativeTarget.maximumInputBytes());
                    return new ExecuteSandboxProcessCommand(new SandboxExecutionAuthority.System(runtime,definition.actorType(),null,SandboxNativeExecutionReferences.execution(original.id())),
                            nativeTarget.ownerType(),nativeTarget.ownerRef(),config.templateCode(),config.templateVersion(),config.profileCode(),config.profileVersion(),config.providerRouteCode(),config.providerRouteVersion(),
                            config.processSpec(),List.of(new SandboxInlineInputArtifact(config.requestWorkspacePath(),bytes,SandboxContentDigests.sha256(bytes),SandboxProcessExecutionConfigParser.safeFilename(config.requestPath()),
                            config.requestContentType(),config.requestClassification())),config.outputPathSet(),Duration.between(original.call().issuedAt(),original.call().deadline()),SandboxNativeExecutionReferences.key(original.id()),scopes);
                },invocation.reserve()));
    }
    private static Long metadataApp(MetadataScope scope,Long appId) { return scope==MetadataScope.APP?appId:null; }
    private static String digest(Object value) { return CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(value)); }
    private static IllegalArgumentException unavailable() { return new IllegalArgumentException("FLOW_SANDBOX_TOOL_TARGET_UNAVAILABLE"); }
    private static void require(boolean value) { if(!value)throw unavailable(); }
}

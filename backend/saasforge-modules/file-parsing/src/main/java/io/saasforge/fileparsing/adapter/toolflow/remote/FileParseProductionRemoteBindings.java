package io.saasforge.fileparsing.adapter.toolflow.remote;

import io.saasforge.fileparsing.core.toolflow.remote.FileParseRemoteToolSourceSnapshot;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionFlowOwners;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionUnitFlowOwners;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseResourceProfile;
import io.saasforge.fileparsing.core.stage.StageInputArtifactRef;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.proof.AcceptedArtifactRef;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessBudget;
import io.saasforge.fileparsing.core.toolflow.remote.FileParseToolCompletion;
import io.saasforge.fileparsing.core.toolflow.remote.FileParseToolInvocation;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand;
import io.saasforge.fileparsing.port.ResolveFileParseInputArtifactCommand;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowArtifactAuthorityPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowTargetBindingPort;
import io.saasforge.fileparsing.port.toolflow.FileParseRemoteTool;
import io.saasforge.fileparsing.port.toolflow.FileParseRemoteToolExecutionProvider;
import io.saasforge.security.PrincipalType;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Production Stage/Unit ownership, metadata-only preclaim binding, and fenced native File publication. */
public final class FileParseProductionRemoteBindings implements FileParseRemoteToolInvocation.BindingResolver {
    private final FileParseRequestRepository requests;
    private final FileParseProfileRepository profiles;
    private final FileParseArtifactRepository artifacts;
    private final FileParseFlowPlanResolver plans;
    private final FileParseFlowTargetBindingPort targets;
    private final FileParseProductionFlowOwners stages;
    private final FileParseProductionUnitFlowOwners units;
    private final List<FileParseRemoteToolExecutionProvider> producers;
    private final FileParseFlowArtifactAuthorityPort authority;
    private final FileParseRemoteToolFiles uploads;
    private final FileParseArtifactPort files;
    private final FileParseRemoteArtifacts publication;
    private final FileParsingProperties properties;
    private final Clock clock;
    public FileParseProductionRemoteBindings(FileParseRequestRepository requests, FileParseProfileRepository profiles, FileParseArtifactRepository artifacts,
            FileParseFlowPlanResolver plans, FileParseFlowTargetBindingPort targets, FileParseProductionFlowOwners stages, FileParseProductionUnitFlowOwners units,
            List<FileParseRemoteToolExecutionProvider> producers, FileParseFlowArtifactAuthorityPort authority, FileParseRemoteToolFiles uploads,
            FileParseArtifactPort files, FileParseRemoteArtifacts publication, FileParsingProperties properties, Clock clock) {
        this.requests=Objects.requireNonNull(requests);this.profiles=Objects.requireNonNull(profiles);this.artifacts=Objects.requireNonNull(artifacts);
        this.plans=Objects.requireNonNull(plans);this.targets=Objects.requireNonNull(targets);this.stages=Objects.requireNonNull(stages);this.units=Objects.requireNonNull(units);
        this.producers=List.copyOf(producers);this.authority=Objects.requireNonNull(authority);this.uploads=Objects.requireNonNull(uploads);
        this.files=Objects.requireNonNull(files);this.publication=Objects.requireNonNull(publication);this.properties=Objects.requireNonNull(properties);this.clock=Objects.requireNonNull(clock);
    }
    @Override public FileParseRemoteToolInvocation.Binding resolve(FileParseFlowRuntimeRecords.FlowRunSnapshot run, FileParseFlowRuntimeRecords.NodeSnapshot node,
            FileParseRemoteTool tool, FileParseToolInput input, AsyncJob job) {
        require(!(run.owner() instanceof FileParseFlowOwner.DebugOwner));
        var flowScope=run.owner().scope(); var requestId=run.owner() instanceof FileParseFlowOwner.StageOwner stage?stage.requestId():((FileParseFlowOwner.UnitOwner)run.owner()).requestId();
        var request=requests.findSnapshotById(flowScope.tenantId(),flowScope.sourceAppId(),requestId).orElseThrow(FileParseProductionRemoteBindings::invalid);
        require(request.requestId().equals(requestId) && request.tenantId().equals(flowScope.tenantId()) && request.sourceAppId().equals(flowScope.sourceAppId())
                && request.status()==FileParseRequestStatus.PROCESSING && request.versionNo()==run.ownerGeneration() && request.asyncJobId().equals(run.parentJobId())
                && run.definition()!=null && run.definition().kind()==FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE);
        if(run.owner() instanceof FileParseFlowOwner.StageOwner) stages.verify(run); else units.verify(run);
        var original=profile(flowScope.sourceAppId(),request.profileVersionId());var definition=profile(flowScope.sourceAppId(),run.definition().profileVersionId());
        var plan=plans.resolve(run).plan();require(plan.digest().equals(run.planDigest()) && plan.stageCode()==run.owner().toolStage());
        var qualification=new FileParseFlowCompileRequest(plan.definition(),plan.stageCode(),plan.inputSchema(),ExpressionScopeKey.app(flowScope.sourceAppId()),definition.profileCode(),definition.versionNo(),plan.limits(),FileParseFlowCompileRequest.Mode.VALIDATE);
        require(targets.matchesPinned(qualification,plan));
        var available=producers.stream().filter(value->value.producer()==tool.producer()).toList();require(available.size()==1);
        var selected=available.getFirst().resolve(flowScope.sourceAppId(),input.parameters(),tool);
        var nativeNode=io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowDefinitionIndex.of(plan.definition().body()).get(node.nodePath());
        require(nativeNode instanceof io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.Tool);
        var declaredCall=(io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.Tool)nativeNode;
        require(selected.target().equals(plan.targetBindings().get(declaredCall.id())) && selected.target().consumerAppId().equals(flowScope.sourceAppId()));
        var scope=new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(flowScope.tenantId(),flowScope.sourceAppId(),requestId);
        var sources=FileParseRemoteToolInputs.resolve(scope,input,tool.descriptor().inputSchema(),artifacts);
        require(sources.isEmpty() || tool.descriptor().portGrants().contains(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.PortGrant.ARTIFACT_READ));
        require(tool.descriptor().outputRoles().isEmpty() || tool.descriptor().portGrants().containsAll(Set.of(
            io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.PortGrant.ARTIFACT_WRITE,
            io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.PortGrant.PREPROCESS)));
        long bytes=Math.min(20971520,Math.min(tool.descriptor().resourceLimits().maximumArtifactBytes(),Math.min(properties.getMaxInputBytes(),Math.min(original.inputPolicy().maxBytes(),definition.inputPolicy().maxBytes()))));
        int pages=Math.min(20,Math.min(properties.getMaxPages(),Math.min(original.inputPolicy().maxPages(),definition.inputPolicy().maxPages())));
        long pixels=Math.min(tool.descriptor().resourceLimits().maximumPixels(),Math.min(properties.getMaxPixelsPerPage(),Math.min(original.inputPolicy().maxPixelsPerPage(),definition.inputPolicy().maxPixelsPerPage())));
        if(run.owner() instanceof FileParseFlowOwner.UnitOwner) {
            var unit=units.verify(run);var target=profile(flowScope.sourceAppId(),unit.plan().profileVersionId());
            bytes=Math.min(bytes,target.inputPolicy().maxBytes());pages=Math.min(pages,target.inputPolicy().maxPages());pixels=Math.min(pixels,target.inputPolicy().maxPixelsPerPage());
        }
        var limits=new FileParseResourceProfile(pages,64,bytes,selected.timeout().toSeconds());
        require(tool.outputContentTypes().keySet().equals(tool.descriptor().outputRoles()));
        var slots=uploads.slots(tool.outputContentTypes(),limits);require(slots.isEmpty() || !sources.isEmpty());
        var budget=new FileParseFlowPreprocessBudget(bytes,pixels);
        return new FileParseRemoteToolInvocation.Binding(selected.target(),selected.resource(),selected.timeout(),lease->authority.requireCurrent(lease),(lease,nativePlan)->{
            var snapshot=FileParseRemoteToolSourceSnapshot.from(run,node,lease,tool.descriptor().code(),tool.descriptor().version(),nativePlan,List.of(),clock.instant());
            var requester=new AsyncJobRequester(PrincipalType.valueOf(run.requester().actorType()),run.requester().actorId());
            return selected.operation().apply(new FileParseRemoteToolExecutionProvider.Invocation(lease,snapshot,requester,()->authority.requireCurrent(lease),
                originalSnapshot->uploads.reserve(lease,originalSnapshot,slots),(identity,reservations)->{
                    authority.requireCurrent(lease);var inputs=new ArrayList<StageInputArtifactRef>();
                    for(var source:sources) {
                        var resolved=files.resolveInput(new ResolveFileParseInputArtifactCommand(scope.tenantId(),scope.sourceAppId(),scope.requestId(),source.fileCode(),source.checksumSha256(),Set.of(source.contentType()),source.artifactRole(),identity.deadline()));
                        require(!resolved.processingUrlExpiresAt().isAfter(identity.deadline()));var expires=resolved.processingUrlExpiresAt();
                        inputs.add(new StageInputArtifactRef(source.fileCode(),source.artifactRole().name(),resolved.filename(),source.contentType(),source.sizeBytes(),source.checksumSha256(),resolved.processingUrl(),Map.of(),expires));
                    }
                    long seconds=Math.min(limits.timeoutSeconds(),Duration.between(identity.issuedAt(),identity.deadline()).toSeconds());require(seconds>0);
                    var envelope=new FileParseToolInvocation(FileParseToolInvocation.VERSION,identity,input,new FileParseResourceProfile(limits.maximumPages(),limits.maximumArtifacts(),limits.maximumBytes(),seconds),inputs,
                        uploads.uploads(lease,new FileParseRemoteToolFiles.FileParseRemoteToolSourcePortView(reservations,identity.deadline())));
                    authority.requireCurrent(lease);return JsonContractSupport.strictMapper().readValue(new FileParseToolEnvelopeCodec(JsonContractSupport.strictMapper()).writeToolInvocation(envelope),new tools.jackson.core.type.TypeReference<Map<String,Object>>() { });
                }));
        },(lease,completion)->{
            var published=new LinkedHashMap<String,AcceptedArtifactRef>();int order=0;
            for(var output:completion.outputs()) {
                var returned=output.artifact();require(tool.descriptor().outputRoles().contains(io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.valueOf(returned.artifactRole())));
                uploads.complete(lease,completion.identity(),returned);authority.requireCurrent(lease);
                var content=files.readContent(new ReadFileParseArtifactContentCommand(scope.tenantId(),scope.sourceAppId(),scope.requestId(),returned.fileCode(),io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.valueOf(returned.artifactRole()),"REMOTE_TOOL_VERIFY",Set.of(returned.contentType())));
                require(content!=null && content.fileCode().equals(returned.fileCode()) && content.sizeBytes()==returned.sizeBytes() && content.bytes().length==returned.sizeBytes()
                    && content.checksumSha256().equals(returned.checksumSha256()) && io.saasforge.common.crypto.Sha256Digests.bytes(content.bytes()).equals(returned.checksumSha256()));
                var source=sources.getFirst();var role=io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.valueOf(returned.artifactRole());
                var geometry=tool.outputGeometry(input,source,output);
                var artifact=publication.store(lease,scope,source,role,"remote-"+output.slotCode(),returned.contentType(),content.bytes(),geometry,
                    Map.of("remoteSlot",output.slotCode(),"remoteFileCode",returned.fileCode(),"nativeCompletionDigest",digest(completion),"remoteNativeId",completion.identity().nativeReference().id().toString(),"remoteNativeKind",completion.identity().nativeReference().kind()),budget,order++);
                // Native publication owns the actual new ID; no ID from the remote response is trusted.
                var fact=publication.accepted(scope,artifact.artifactId());
                published.put(output.slotCode(),new AcceptedArtifactRef(lease.node().run(),AcceptedArtifactRef.ReferenceKind.PRODUCTION_ARTIFACT,artifact.artifactId(),fact.returnedArtifact().nativeReference(),fact.unit().plan().digest(),artifact.artifactRole(),artifact.fileCode(),artifact.contentType(),artifact.sizeBytes(),artifact.checksumSha256(),artifact.pageIndex(),fact.unit().result().geometry()));
            }
            authority.requireCurrent(lease);return FileParseRemoteToolProjection.project(tool,input,completion,Map.copyOf(published));
        });
    }
    private FileParseProfileVersion profile(Long app,Long id) {
        var value=profiles.findVersionById(app,id).orElseThrow(FileParseProductionRemoteBindings::invalid);
        require(value.appId().equals(app) && value.profileVersionId().equals(id) && Set.of(FileParseProfileVersion.Status.PUBLISHED,FileParseProfileVersion.Status.RETIRED).contains(value.status()));return value;
    }
    private static String digest(Object value) { return CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(value)); }
    private static void require(boolean valid) { if(!valid)throw invalid(); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("FLOW_PRODUCTION_REMOTE_BINDING_INVALID"); }
}

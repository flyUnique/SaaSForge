package io.saasforge.fileparsing.adapter.toolflow.extract;

import io.saasforge.common.id.InternalIdStrings;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowDefinitionIndex;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionUnitFlowOwners;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessBudget;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseAtomicExtractionTool;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPreprocessRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowTargetBindingPort;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/** Metadata-only admission for actual frozen ROOT/REPAIR pages; current File acceptance remains fenced separately. */
public final class FileParseProductionExtractionBindings implements FileParseExtractionInvocation.BindingResolver {
    private final FileParseRequestRepository requests;
    private final FileParseProfileRepository profiles;
    private final FileParseExecutionUnitRepository units;
    private final FileParseArtifactRepository artifacts;
    private final FileParseFlowPreprocessRepository nativeSources;
    private final FileParseFlowRunRepository runs;
    private final FileParseFlowPlanResolver plans;
    private final FileParseFlowTargetBindingPort targets;
    private final FileParseProductionUnitFlowOwners owners;
    private final FileParsingProperties properties;
    private final Optional<FileParseOcrNativeTargets> ocrTargets;
    private final Optional<FileParseAiNativeTargets> aiTargets;
    private final Optional<io.saasforge.fileparsing.adapter.ai.FileParseAiNativeRequests> aiRequests;
    public FileParseProductionExtractionBindings(FileParseRequestRepository requests,FileParseProfileRepository profiles,FileParseExecutionUnitRepository units,
            FileParseArtifactRepository artifacts,FileParseFlowPreprocessRepository nativeSources,FileParseFlowRunRepository runs,FileParseFlowPlanResolver plans,FileParseFlowTargetBindingPort targets,
            FileParseProductionUnitFlowOwners owners,FileParsingProperties properties) {
        this(requests,profiles,units,artifacts,nativeSources,runs,plans,targets,owners,properties,Optional.empty());
    }
    public FileParseProductionExtractionBindings(FileParseRequestRepository requests,FileParseProfileRepository profiles,FileParseExecutionUnitRepository units,
            FileParseArtifactRepository artifacts,FileParseFlowPreprocessRepository nativeSources,FileParseFlowRunRepository runs,FileParseFlowPlanResolver plans,FileParseFlowTargetBindingPort targets,
            FileParseProductionUnitFlowOwners owners,FileParsingProperties properties,Optional<FileParseOcrNativeTargets> ocrTargets) {
        this(requests,profiles,units,artifacts,nativeSources,runs,plans,targets,owners,properties,ocrTargets,Optional.empty(),Optional.empty());
    }
    public FileParseProductionExtractionBindings(FileParseRequestRepository requests,FileParseProfileRepository profiles,FileParseExecutionUnitRepository units,
            FileParseArtifactRepository artifacts,FileParseFlowPreprocessRepository nativeSources,FileParseFlowRunRepository runs,FileParseFlowPlanResolver plans,FileParseFlowTargetBindingPort targets,
            FileParseProductionUnitFlowOwners owners,FileParsingProperties properties,Optional<FileParseOcrNativeTargets> ocrTargets,
            Optional<FileParseAiNativeTargets> aiTargets,Optional<io.saasforge.fileparsing.adapter.ai.FileParseAiNativeRequests> aiRequests) {
        this.nativeSources=Objects.requireNonNull(nativeSources);this.aiTargets=Objects.requireNonNull(aiTargets);this.aiRequests=Objects.requireNonNull(aiRequests);
        this.ocrTargets=Objects.requireNonNull(ocrTargets);
        this.requests=Objects.requireNonNull(requests);this.profiles=Objects.requireNonNull(profiles);this.units=Objects.requireNonNull(units);this.artifacts=Objects.requireNonNull(artifacts);
        this.runs=Objects.requireNonNull(runs);this.plans=Objects.requireNonNull(plans);this.targets=Objects.requireNonNull(targets);this.owners=Objects.requireNonNull(owners);this.properties=Objects.requireNonNull(properties);
    }
    public static boolean supports(FileParseTool tool) {return tool.getClass()==NativeExtractTool.class;}
    public static boolean supports(FileParseTool tool,boolean ocrAvailable) {return supports(tool) || ocrAvailable && (tool.getClass()==OcrExtractTool.class || tool.getClass()==LayoutExtractTool.class);}
    public static boolean supports(FileParseTool tool,boolean ocrAvailable,boolean aiAvailable) {return supports(tool,ocrAvailable) || aiAvailable && tool.getClass()==MultimodalExtractTool.class;}
    @Override public FileParseExtractionInvocation.Binding resolve(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,
            FileParseAtomicExtractionTool tool,FileParseToolInput input) {
        require(supports(tool,ocrTargets.isPresent(),aiTargets.isPresent() && aiRequests.isPresent()) && run.owner() instanceof FileParseFlowOwner.UnitOwner);owners.verify(run);
        var owner=(FileParseFlowOwner.UnitOwner)run.owner();var scope=new FileParseExecutionScope(owner.scope().tenantId(),owner.scope().sourceAppId(),owner.requestId());
        var request=requests.findSnapshotById(scope.tenantId(),scope.sourceAppId(),scope.requestId()).orElseThrow(FileParseProductionExtractionBindings::invalid);
        require(request.status()==FileParseRequestStatus.PROCESSING && request.versionNo()==run.ownerGeneration() && run.parentJobId().equals(request.asyncJobId()));
        var unit=units.findById(scope,owner.unitId()).orElseThrow(FileParseProductionExtractionBindings::invalid);
        var window=runs.currentWindow(new FileParseFlowRunRef(owner.scope(),run.id()));
        require(Set.of(FileParseUnitSnapshot.State.RUNNING,FileParseUnitSnapshot.State.WAITING_NODES).contains(unit.state())
                && window.ownerGeneration()==run.ownerGeneration() && window.number()==run.executionWindowNo() && window.parentJobId().equals(run.parentJobId())
                && Objects.equals(window.activeReceiptId(),run.activeReceiptId()) && Objects.equals(window.supervisionGeneration(),unit.generation()) && Objects.equals(window.supervisionAttempt(),unit.attempt()));
        if(unit.state()==FileParseUnitSnapshot.State.WAITING_NODES) {
            var supervision=unit.flowSupervision();require(supervision!=null && supervision.flow().equals(new FileParseFlowRunRef(owner.scope(),run.id()))
                    && supervision.flowGeneration()==run.generation() && supervision.parentJobId().equals(run.parentJobId()) && supervision.deadline().equals(window.deadline())
                    && supervision.executionWindowNo()==run.executionWindowNo() && supervision.planDigest().equals(run.planDigest()) && supervision.inputDigest().equals(run.inputDigest()));
        }
        var definition=profile(scope.sourceAppId(),run.definition().profileVersionId());var original=profile(scope.sourceAppId(),request.profileVersionId());var target=profile(scope.sourceAppId(),unit.plan().profileVersionId());
        var plan=plans.resolve(run).plan();require(plan.digest().equals(run.planDigest()) && plan.stageCode()==owner.toolStage());
        var selected=FileParseFlowDefinitionIndex.of(plan.definition().body()).get(node.nodePath());require(selected instanceof FileParseFlowNodeDefinition.Tool);
        var call=(FileParseFlowNodeDefinition.Tool)selected;
        require(call.tool().code().equals(tool.descriptor().code()) && call.tool().version().equals(tool.descriptor().version()) && digest(call.parameters()).equals(digest(input.parameters())));
        var qualification=new FileParseFlowCompileRequest(plan.definition(),plan.stageCode(),plan.inputSchema(),ExpressionScopeKey.app(scope.sourceAppId()),definition.profileCode(),definition.versionNo(),plan.limits(),FileParseFlowCompileRequest.Mode.VALIDATE);
        require(targets.matchesPinned(qualification,plan));
        var pin=plan.targetBindings().get(call.id());
        require(pin!=null && pin.consumerAppId().equals(scope.sourceAppId()));
        var page=JsonContractSupport.strictMapper().valueToTree(input.values().get("page"));var order=page.path("order");
        require(order.isIntegralNumber() && order.canConvertToInt() && order.intValue()>=0 && order.intValue()<10000
                && page.equals(run.inputPayload().select("/pages/"+order.intValue())));
        var root=owner.unitId().equals(owner.originalRootUnitId())?unit:units.findById(scope,owner.originalRootUnitId()).orElseThrow(FileParseProductionExtractionBindings::invalid);
        require(page.path("target").equals(JsonContractSupport.strictMapper().valueToTree(Map.of("groupId",unit.plan().groupId().toString(),"profileVersionId",unit.plan().profileVersionId().toString(),"rootCode",root.plan().unitCode()))));
        var anchor=artifact(scope,page.path("source"));require(order.intValue()<unit.plan().artifactIds().size() && unit.plan().artifactIds().get(order.intValue()).equals(anchor.artifactId()));
        require(tool.extractionKind()!=FileParseAtomicExtractionTool.Kind.NATIVE || !input.values().containsKey("source"));
        var source=input.values().containsKey("source")?artifact(scope,JsonContractSupport.strictMapper().valueToTree(input.values().get("source"))):anchor;
        var derivedSource=source.artifactId().equals(anchor.artifactId())?null:io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowDerivedSourceProof.verify(run,anchor,source,nativeSources,artifacts);
        FileParseExtractionInvocation.Strategy strategy;
        if(tool.getClass()==NativeExtractTool.class) {
            var writer=FileParseExtractionArtifacts.outputIdentity();
            require(pin.kind()==FileParseFlowToolTargetBinding.Kind.PREPROCESS && pin.targetCode().equals(writer.code()) && pin.targetVersion().equals(writer.version())
                    && pin.targetDefinitionDigest().equals(writer.digest()) && pin.bindingDigest().equals(writer.digest()));
            var text=page.path("nativeText").equals(JsonContractSupport.strictMapper().valueToTree(Map.of("artifactId",source.artifactId().toString(),"checksumSha256",source.checksumSha256())))?source:artifact(scope,page.path("nativeText"));
            require(Set.of(FileParseArtifactRole.NATIVE_TEXT,FileParseArtifactRole.INPUT,FileParseArtifactRole.ARCHIVE_MEMBER).contains(text.artifactRole()));
            strategy=new FileParseExtractionInvocation.Native(text);
        } else if(tool.getClass()==MultimodalExtractTool.class) {
            var sourceOfPolicy=aiTargets.orElseThrow(FileParseProductionExtractionBindings::invalid);
            var resolved=sourceOfPolicy.resolve(scope.sourceAppId(),call.parameters(),tool);
            require(pin.kind()==FileParseFlowToolTargetBinding.Kind.AI && pin.targetCode().equals(resolved.target().profile().code())
                    && pin.targetVersion().equals(resolved.target().profileVersion()) && pin.targetDefinitionDigest().equals(resolved.definitionDigest())
                    && pin.bindingDigest().equals(resolved.target().bindingDigest()) && pin.implementation().equals(resolved.implementation()));
            strategy=aiRequests.orElseThrow(FileParseProductionExtractionBindings::invalid).prepare(resolved,source,page,target.outputSchema(),null,() -> {
                var current=sourceOfPolicy.resolve(scope.sourceAppId(),call.parameters(),tool);
                require(current.equals(resolved));
            });
        } else {
            FileParseOcrNativeTargets.Resolved resolved;
            try {
                resolved = ocrTargets.orElseThrow(FileParseProductionExtractionBindings::invalid)
                        .resolvePinned(scope.sourceAppId(), call.parameters(), tool, pin);
            } catch (IllegalArgumentException rejected) {
                if (!"FLOW_OCR_PROVIDER_BINDING_UNAVAILABLE".equals(rejected.getMessage())) throw rejected;
                throw invalid();
            }
            require(Set.of("image/jpeg","image/png","image/webp").contains(source.contentType()));
            JsonNode rules=tool.getClass()==LayoutExtractTool.class?JsonContractSupport.strictMapper().valueToTree(call.parameters().get("layoutRules")):null;
            require(rules==null || rules.isObject());
            strategy=new FileParseExtractionInvocation.Ocr(resolved.target(),resolved.resource(),rules);
        }
        long bytes=Math.min(properties.getMaxInputBytes(),Math.min(original.inputPolicy().maxBytes(),Math.min(target.inputPolicy().maxBytes(),definition.inputPolicy().maxBytes())));
        long pixels=Math.min(properties.getMaxPixelsPerPage(),Math.min(original.inputPolicy().maxPixelsPerPage(),Math.min(target.inputPolicy().maxPixelsPerPage(),definition.inputPolicy().maxPixelsPerPage())));
        var contract=FileParseFlowHosts.nativeParameters(unit.plan().processorParameters());bytes=maximum(contract,"maximumBytes",bytes);
        return new FileParseExtractionInvocation.Binding(page,source,strategy,new FileParseFlowPreprocessBudget(bytes,pixels),Duration.ofSeconds(Math.min(300,properties.getRequestTimeout().toSeconds())),derivedSource);
    }
    private FileParseArtifact artifact(FileParseExecutionScope scope,JsonNode ref) {
        require(ref.isObject() && ref.size()==2 && ref.path("artifactId").isString() && ref.path("checksumSha256").isString());
        Long id=InternalIdStrings.requirePositive(ref.path("artifactId").asString());var artifact=artifacts.findById(scope.tenantId(),scope.sourceAppId(),scope.requestId(),id).orElseThrow(FileParseProductionExtractionBindings::invalid);
        require(id.equals(artifact.artifactId()) && scope.tenantId().equals(artifact.tenantId()) && scope.sourceAppId().equals(artifact.sourceAppId()) && scope.requestId().equals(artifact.requestId()) && ref.path("checksumSha256").asString().equals(artifact.checksumSha256()));return artifact;
    }
    private FileParseProfileVersion profile(Long app,Long id) {
        var profile=profiles.findVersionById(app,id).orElseThrow(FileParseProductionExtractionBindings::invalid);
        require(app.equals(profile.appId()) && id.equals(profile.profileVersionId()) && Set.of(FileParseProfileVersion.Status.PUBLISHED,FileParseProfileVersion.Status.RETIRED).contains(profile.status()));return profile;
    }
    private static long maximum(Map<String,Object> contract,String name,long maximum) {var value=contract.get(name);if(value==null)return maximum;long supplied=new java.math.BigDecimal(value.toString()).longValueExact();require(supplied>0);return Math.min(maximum,supplied);}
    private static String digest(Object value) {return CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(value));}
    private static void require(boolean valid) {if(!valid)throw invalid();}
    private static IllegalArgumentException invalid() {return new IllegalArgumentException("FLOW_PRODUCTION_EXTRACTION_BINDING_INVALID");}
}

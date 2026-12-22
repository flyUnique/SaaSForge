package io.saasforge.fileparsing.application.toolflow.query;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.fileparsing.application.pipeline.FileParseStageProofPayloads;
import io.saasforge.fileparsing.application.quality.FileParseQualityFlowProjectionService;
import io.saasforge.fileparsing.application.security.FileParseHttpUserContexts;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.AuthorizedFlowBody;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowPage;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowPageQuery;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowStructure;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.proof.ProjectionFlowProof;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowReadAccess;
import io.saasforge.security.SecurityContext;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Reads actual retained quality receipts. It neither recomputes projections nor manufactures durable execution facts. */
public final class FileParseProjectionFlowQueryService {
    public record Owner(Long requestId,Long receiptId,Long groupId,FileParseStageCode stage) {
        public Owner {
            FileParseFlowContracts.positiveId(requestId);FileParseFlowContracts.positiveId(receiptId);FileParseFlowContracts.positiveId(groupId);
            if(stage==null || !FileParseProjectionTransformRegistry.STAGES.contains(stage))throw new IllegalArgumentException("pure projection stage required");
        }
    }
    public record Summary(Owner owner,String purpose,String qualityRoundCode,String planDigest,String proofDigest,
            String inputDigest,String outputDigest,int selectedCount,int evaluationCount,int decisionCount,int invocationCount) { }
    public enum EvidenceKind { EVALUATION,DECISION,INVOCATION }
    public record Evidence(EvidenceKind kind,int index,String key,String digest,int byteSize,boolean readable) { }
    private record RetainedEvidence(String key,JsonNode value) { }
    private record Loaded(List<Material> rows,int total) { }
    private record Material(Owner owner,ProjectionFlowProof proof,ProjectionFlowProof.Stage stage,FileParseFlowPlan plan,
            List<Long> profiles,List<Long> artifacts) { }
    private final FileParseRequestRepository requests;
    private final FileParseStageReceiptRepository receipts;
    private final FileParseProfileRepository profiles;
    private final FileParseExecutionUnitRepository units;
    private final FileParseArtifactRepository artifacts;
    private final FileParseProjectionTransformRegistry transforms;
    private final FileParseFlowReadAccess access;
    private final ObjectMapper json;
    private final FileParseStageProofPayloads payloads;
    public FileParseProjectionFlowQueryService(FileParseRequestRepository requests,FileParseStageReceiptRepository receipts,
            FileParseProfileRepository profiles,FileParseExecutionUnitRepository units,FileParseArtifactRepository artifacts,FileParseProjectionTransformRegistry transforms,
            FileParseFlowReadAccess access,ObjectMapper json) {
        this.requests=Objects.requireNonNull(requests);this.receipts=Objects.requireNonNull(receipts);this.profiles=Objects.requireNonNull(profiles);
        this.units=Objects.requireNonNull(units);this.artifacts=Objects.requireNonNull(artifacts);this.transforms=Objects.requireNonNull(transforms);this.access=Objects.requireNonNull(access);
        this.json=Objects.requireNonNull(json);this.payloads=new FileParseStageProofPayloads(json);
    }
    public FlowPage<Summary> production(SecurityContext context,Long requestId,Long receiptId,FlowPageQuery page) {
        Objects.requireNonNull(page);var loaded=load(context,requestId,receiptId,page,null);var rows=loaded.rows();
        var summaries=rows.stream().map(value->new Summary(value.owner(),"PURE_REPLAY",value.proof().qualityRoundCode(),value.plan().digest(),digest(value.proof()),
                value.stage().inputDigest(),value.stage().outputDigest(),value.proof().selectedUnits().size(),value.stage().evaluationFacts().path("evaluations").size(),
                value.stage().evaluationFacts().path("decisions").size(),value.stage().evaluationFacts().path("invocations").size())).toList();
        return new FlowPage<>(summaries,loaded.total(),page.pageNo(),page.pageSize());
    }
    public FlowStructure structure(SecurityContext context,Owner owner) {
        var material=material(context,owner);return FileParseFlowStructureProjector.project(material.plan().definition(),material.plan().digest());
    }
    public AuthorizedFlowBody readOutput(SecurityContext context,Owner owner) {
        var material=material(context,owner);authorize(()->access.projection(context,owner.requestId(),material.profiles(),material.artifacts(),true));
        return AuthorizedFlowBody.json(material.proof().value());
    }
    public FlowPage<Evidence> evidence(SecurityContext context,Owner owner,EvidenceKind kind,FlowPageQuery page) {
        Objects.requireNonNull(page);var rows=evidenceRows(material(context,owner),kind);
        int from=(int)Math.min(page.offset(),rows.size()),to=Math.min(rows.size(),from+page.pageSize());
        var result=new ArrayList<Evidence>();
        for(int index=from;index<to;index++) {
            var row=rows.get(index);int bytes=CanonicalJson.toCanonicalBytes(row.value()).length;
            result.add(new Evidence(kind,index,row.key(),digest(row.value()),bytes,bytes<=262144));
        }
        return new FlowPage<>(result,rows.size(),page.pageNo(),page.pageSize());
    }
    public AuthorizedFlowBody readEvidence(SecurityContext context,Owner owner,EvidenceKind kind,int index) {
        var material=material(context,owner);
        authorize(()->access.projection(context,owner.requestId(),material.profiles(),material.artifacts(),true));
        var rows=evidenceRows(material,kind);require(index>=0 && index<rows.size());var value=rows.get(index).value();
        if(CanonicalJson.toCanonicalBytes(value).length>262144)throw new ApplicationException(ErrorType.CONFLICT,
                "FILE_PARSE_PROJECTION_EVIDENCE_TOO_LARGE","FILE_PARSE_PROJECTION_EVIDENCE_TOO_LARGE");
        return AuthorizedFlowBody.json(value);
    }
    private List<RetainedEvidence> evidenceRows(Material material,EvidenceKind kind) {
        Objects.requireNonNull(kind);var facts=material.stage().evaluationFacts();var result=new ArrayList<RetainedEvidence>();
        if(kind==EvidenceKind.EVALUATION) {
            var values=facts.path("evaluations");require(values.isObject() && values.size()<=100000);
            for(String key:values.propertyNames().stream().sorted().toList()) {
                require(key.matches("[a-f0-9]{64}"));result.add(new RetainedEvidence(key,values.path(key)));
            }
        } else {
            var values=facts.path(kind==EvidenceKind.DECISION?"decisions":"invocations");require(values.isArray() && values.size()<=100000);
            for(var value:values) {
                var key=value.path("key");require(value.isObject() && key.isString() && key.asString().matches("[a-f0-9]{64}"));
                result.add(new RetainedEvidence(key.asString(),value));
            }
        }
        return List.copyOf(result);
    }
    private Material material(SecurityContext context,Owner owner) {
        Objects.requireNonNull(owner);return load(context,owner.requestId(),owner.receiptId(),null,owner).rows().stream().filter(value->value.owner().equals(owner)).findFirst().orElseThrow(FileParseProjectionFlowQueryService::missing);
    }
    private Loaded load(SecurityContext context,Long requestId,Long receiptId,FlowPageQuery page,Owner selectedOwner) {
        FileParseHttpUserContexts.requireSession(context,"FILE_PARSE_PROJECTION_FORBIDDEN");FileParseFlowContracts.positiveId(requestId);FileParseFlowContracts.positiveId(receiptId);
        authorize(()->access.production(context,requestId,false));
        var scope=new FileParseExecutionScope(context.tenantId(),context.appId(),requestId);
        var request=requests.findSnapshotById(scope.tenantId(),scope.sourceAppId(),scope.requestId()).orElseThrow(FileParseProjectionFlowQueryService::missing);
        require(scope.tenantId().equals(request.tenantId()) && scope.sourceAppId().equals(request.sourceAppId()) && requestId.equals(request.requestId()));
        var receipt=receipts.findById(scope.tenantId(),scope.sourceAppId(),receiptId).orElseThrow(FileParseProjectionFlowQueryService::missing);
        require(receiptId.equals(receipt.receiptId()) && scope.tenantId().equals(receipt.tenantId()) && scope.sourceAppId().equals(receipt.sourceAppId())
                && requestId.equals(receipt.requestId()) && receipt.stageCode()==FileParseStageCode.BUSINESS_MATCH && receipt.status()==FileParseStageReceiptStatus.SUCCEEDED
                && receipt.requestGeneration()<=request.versionNo());
        var versions=new LinkedHashMap<Long,FileParseProfileVersion>();var root=profile(scope.sourceAppId(),request.profileVersionId(),versions);
        var matches=root.stageConfig().stream().filter(stage->!stage.skipped() && stage.stageCode()==FileParseStageCode.BUSINESS_MATCH).toList();
        require(matches.size()==1 && matches.getFirst().processorCode().equals(receipt.processorCode()) && matches.getFirst().processorVersion().equals(receipt.processorVersion()));
        JsonNode retained;
        try {retained=payloads.read(receipt,root.profileVersionId()).path(FileParseQualityFlowProjectionService.PROOFS);}
        catch(IllegalArgumentException invalid) {throw missing();}
        if(retained.isMissingNode())return new Loaded(List.of(),0);require(retained.isArray() && retained.size()<=30000);
        var candidates=new LinkedHashMap<Owner,JsonNode>();
        for(var envelope:retained) {
            require(envelope.isObject() && Set.copyOf(envelope.propertyNames()).equals(Set.of("version","purpose","groupId","stage","proof"))
                    && envelope.path("version").isIntegralNumber() && envelope.path("version").bigIntegerValue().equals(java.math.BigInteger.ONE));
            if("DURABLE_FLOW".equals(envelope.path("purpose").asString()))continue;
            require("PURE_REPLAY".equals(envelope.path("purpose").asString()));
            try {
                var owner=new Owner(requestId,receiptId,io.saasforge.common.json.LongValueContract.positiveString(envelope.path("groupId").asString(),"projection group"),
                        FileParseStageCode.valueOf(envelope.path("stage").asString()));
                require(candidates.putIfAbsent(owner,envelope)==null);
            }catch(IllegalArgumentException invalid) {throw missing();}
        }
        var ordered=candidates.keySet().stream().sorted(Comparator.comparing(Owner::groupId).thenComparing(Owner::stage)).toList();
        int total=ordered.size();List<Owner> selectedOwners;
        if(selectedOwner!=null) {require(candidates.containsKey(selectedOwner));selectedOwners=List.of(selectedOwner);}
        else {int from=(int)Math.min(page.offset(),total);selectedOwners=ordered.subList(from,Math.min(total,from+page.pageSize()));}
        var result=new ArrayList<Material>();var seen=new HashSet<Owner>();var actualUnits=new LinkedHashMap<Long,FileParseUnitSnapshot>();var actualArtifacts=new LinkedHashMap<Long,FileParseArtifact>();
        for(var key:selectedOwners) {
            var envelope=candidates.get(key);
            try {
                var owner=new Owner(requestId,receiptId,io.saasforge.common.json.LongValueContract.positiveString(envelope.path("groupId").asString(),"projection group"),
                        FileParseStageCode.valueOf(envelope.path("stage").asString()));
                var proof=JsonContractSupport.readContract(envelope.path("proof"),ProjectionFlowProof.class);
                require(proof.owningReceiptId().equals(receiptId) && proof.stages().size()==1 && proof.stages().getFirst().stage()==owner.stage()
                        && !proof.selectedUnits().isEmpty() && proof.selectedUnits().size()<=4096 && seen.add(owner));
                var source=proof.value().path("projection").path("source");require(owner.groupId().toString().equals(source.path("groupId").asString()));
                var stage=proof.stages().getFirst();require(stage.outputDigest().equals(proof.finalDigest()));
                var profileIds=new LinkedHashSet<Long>();profileIds.add(root.profileVersionId());var artifactIds=new LinkedHashSet<Long>();var roots=new HashSet<Long>();var rootCodes=new HashSet<String>();var selectedSources=new LinkedHashSet<Long>();
                FileParseFlowPlan plan=null;boolean repaired=false;
                for(var selection:proof.selectedUnits()) {
                    require(roots.add(selection.rootUnitId()));var original=unit(scope,selection.rootUnitId(),receipt,actualUnits);var selected=unit(scope,selection.selectedUnitId(),receipt,actualUnits);
                    require(original.plan().kind()==FileParseUnitKind.ROOT && original.plan().groupId().equals(owner.groupId()) && selected.plan().groupId().equals(owner.groupId())
                            && selected.generation()==selection.generation() && selected.attempt()==selection.attempt() && selected.resultDigest().equals(selection.resultDigest())
                            && original.plan().profileVersionId().equals(selected.plan().profileVersionId()));
                    if(!original.unitId().equals(selected.unitId())) {
                        require(selected.plan().kind()==FileParseUnitKind.REPAIR && original.plan().unitCode().equals(selected.plan().parentUnitCode())
                                && selected.parentAttempt()!=null && selected.parentAttempt()==original.attempt() && selected.plan().repairSource().parentGeneration()==original.generation()
                                && selected.plan().repairSource().parentAttempt()==original.attempt() && selected.plan().repairSource().parentResultDigest().equals(original.resultDigest()));repaired=true;
                    }
                    require(rootCodes.add(original.plan().unitCode()));selectedSources.addAll(selected.plan().artifactIds());selectedSources.addAll(selected.createdArtifactIds());
                    var target=profile(scope.sourceAppId(),selected.plan().profileVersionId(),versions);profileIds.add(target.profileVersionId());
                    var effective=transforms.effectiveStage(root,target,owner.stage());require(effective.frozenFlow()!=null && effective.frozenFlow().plan().digest().equals(stage.planDigest()));
                    if(plan==null)plan=effective.frozenFlow().plan();else require(plan.digest().equals(effective.frozenFlow().plan().digest()));
                    artifactIds.addAll(original.plan().artifactIds());artifactIds.addAll(original.createdArtifactIds());artifactIds.addAll(selected.plan().artifactIds());artifactIds.addAll(selected.createdArtifactIds());
                }
                require(repaired && plan!=null && plan.targetBindings().isEmpty() && "PURE_REPLAY".equals(stage.evaluationFacts().path("purpose").asString())
                        && stage.evaluationFacts().path("evaluations").isObject() && stage.evaluationFacts().path("decisions").isArray() && stage.evaluationFacts().path("invocations").isArray()
                        && digest(plan.tools()).equals(digest(stage.evaluationFacts().path("tools"))));
                verifySource(scope,proof.value().path("projection"),rootCodes,selectedSources,actualArtifacts);
                var material=new Material(owner,proof,stage,plan,List.copyOf(profileIds),List.copyOf(artifactIds));
                result.add(material);
            } catch(IllegalArgumentException invalid) {throw missing();}
        }
        var authorizedProfiles=result.stream().flatMap(value->value.profiles().stream()).distinct().sorted().toList();
        authorize(()->access.projection(context,requestId,authorizedProfiles,List.of(),false));
        return new Loaded(List.copyOf(result),total);
    }
    private void verifySource(FileParseExecutionScope scope,JsonNode frame,Set<String> expectedRoots,Set<Long> expectedArtifacts,Map<Long,FileParseArtifact> cache) {
        new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema(io.saasforge.fileparsing.core.toolflow.schema.FileParseProjectionFrameSchema.projection()).validateValue(frame);
        var roots=new HashSet<String>();for(var code:frame.path("source").path("rootCodes"))require(code.isString() && roots.add(code.asString()));require(roots.equals(expectedRoots));
        var references=new LinkedHashMap<Long,String>();
        for(var reference:frame.path("source").path("artifacts")) {
            var id=io.saasforge.common.json.LongValueContract.positiveString(reference.path("artifactId").asString(),"projection source");
            require(references.putIfAbsent(id,FileParseFlowContracts.digest(reference.path("checksumSha256").asString()))==null);
        }
        require(!expectedArtifacts.isEmpty() && expectedArtifacts.size()<=10000 && references.keySet().equals(expectedArtifacts));
        var missing=expectedArtifacts.stream().filter(id->!cache.containsKey(id)).sorted().toList();
        if(!missing.isEmpty()) {
            var seen=new HashSet<Long>();var requested=Set.copyOf(missing);
            for(var artifact:artifacts.findByIds(scope.tenantId(),scope.sourceAppId(),scope.requestId(),missing)) {
                require(scope.tenantId().equals(artifact.tenantId()) && scope.sourceAppId().equals(artifact.sourceAppId()) && scope.requestId().equals(artifact.requestId())
                        && requested.contains(artifact.artifactId()) && seen.add(artifact.artifactId()));cache.put(artifact.artifactId(),artifact);
            }
            require(seen.size()==missing.size());
        }
        for(var reference:references.entrySet())require(reference.getValue().equals(cache.get(reference.getKey()).checksumSha256()));
    }
    private FileParseUnitSnapshot unit(FileParseExecutionScope scope,Long id,FileParseStageReceiptSnapshot receipt,Map<Long,FileParseUnitSnapshot> cache) {
        return cache.computeIfAbsent(id,ignored->{
            var unit=units.findById(scope,id).orElseThrow(FileParseProjectionFlowQueryService::missing);
            require(id.equals(unit.unitId()) && scope.equals(unit.scope()) && unit.state()==FileParseUnitSnapshot.State.SUCCEEDED
                    && unit.generation()<=receipt.requestGeneration() && unit.resultDigest().equals(digest(unit.result())));return unit;
        });
    }
    private FileParseProfileVersion profile(Long app,Long id,Map<Long,FileParseProfileVersion> cache) {
        return cache.computeIfAbsent(id,ignored->{var profile=profiles.findVersionById(app,id).orElseThrow(FileParseProjectionFlowQueryService::missing);
            require(app.equals(profile.appId()) && id.equals(profile.profileVersionId())
                    && (profile.status()==FileParseProfileVersion.Status.PUBLISHED || profile.status()==FileParseProfileVersion.Status.RETIRED));return profile;});
    }
    private String digest(Object value) {return CanonicalJson.sha256Hex(json.valueToTree(value));}
    private static void authorize(Runnable check) {
        try {check.run();}catch(SecurityException forbidden) {throw new ApplicationException(ErrorType.FORBIDDEN,"FILE_PARSE_PROJECTION_FORBIDDEN","FILE_PARSE_PROJECTION_FORBIDDEN");}
    }
    private static void require(boolean valid) {if(!valid)throw missing();}
    private static ApplicationException missing() {return new ApplicationException(ErrorType.NOT_FOUND,"FILE_PARSE_PROJECTION_NOT_FOUND","FILE_PARSE_PROJECTION_NOT_FOUND");}
}

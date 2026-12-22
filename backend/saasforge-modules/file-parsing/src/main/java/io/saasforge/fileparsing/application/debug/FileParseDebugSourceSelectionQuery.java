package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner;
import io.saasforge.fileparsing.application.quality.FileParseStrategyProofVerifier;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode;
import io.saasforge.fileparsing.core.quality.ExtractionStrategyConfiguration;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitInputDigest;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItem;
import io.saasforge.fileparsing.port.FileParseArtifactRelationRepository;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.security.SecurityContext;
import tools.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Reads real frozen ROOT/group membership. Does not return a VerifiedSource or read provider bodies. */
public final class FileParseDebugSourceSelectionQuery {
    private static final Set<FileParseArtifactRole> REPLAY=Set.of(FileParseArtifactRole.OCR_RAW,FileParseArtifactRole.AI_RAW,
            FileParseArtifactRole.EXTRACTED_JSON,FileParseArtifactRole.NATIVE_TEXT);
    private final FileParseDebugSourceService sources;
    private final FileParseDebugTargetService targets;
    private final FileParseExecutionUnitRepository units;
    private final FileParseArtifactRepository artifacts;
    private final FileParseGroupRepository groups;
    private final FileParseArtifactRelationRepository relations;
    private final FileParseStageReceiptRepository receipts;
    private final FileParsePreprocessUnitRepository preprocess;
    private final FileParseExpectedChildPlanner planner;
    private final ObjectMapper json;
    public FileParseDebugSourceSelectionQuery(FileParseDebugSourceService sources,FileParseDebugTargetService targets,
            FileParseExecutionUnitRepository units,FileParseArtifactRepository artifacts,FileParseGroupRepository groups,
            FileParseArtifactRelationRepository relations,FileParseStageReceiptRepository receipts,FileParsePreprocessUnitRepository preprocess,
            FileParseExpectedChildPlanner planner,ObjectMapper json) {
        this.sources=sources; this.targets=targets; this.units=units; this.artifacts=artifacts; this.groups=groups;
        this.relations=relations; this.receipts=receipts; this.preprocess=preprocess; this.planner=planner; this.json=json;
    }
    public FileParseDebugSourceSelectionViews.Roots roots(SecurityContext current,Long requestId,Mode mode,long afterId,int limit) {
        FileParseDebugSourceSelectionViews.page(afterId,limit); Objects.requireNonNull(mode);
        var scope=scope(current,requestId);
        sources.authorizeSourceMetadataHttp(current,requestId,List.of(),List.of());
        var rows=units.pageRoots(scope,afterId,limit+1);
        var metadata=metadata(scope);
        var selected=rows.stream().limit(limit).map(root -> binding(current,scope,root,metadata).view()).toList();
        boolean more=rows.size()>limit;
        return new FileParseDebugSourceSelectionViews.Roots(requestId,mode,selected,more?selected.getLast().rootUnitId():null,more,true,
                selected.isEmpty()?"NO_ROOTS_ON_THIS_PAGE":"METADATA_ONLY");
    }
    public FileParseDebugSourceSelectionViews.Items items(SecurityContext current,Long requestId,String rootCode,Mode mode,
            int pageOffset,long replayAfterId,int limit) {
        FileParseDebugSourceSelectionViews.page(replayAfterId,limit); Objects.requireNonNull(mode);
        if (pageOffset<0 || pageOffset>20_000 || rootCode==null || !rootCode.matches("[A-Za-z0-9_.:-]{1,160}")) throw invalid("SELECTOR");
        var scope=scope(current,requestId);
        var request=sources.authorizeSourceMetadataHttp(current,requestId,List.of(),List.of());
        var root=units.findByUnitCode(scope,rootCode).orElseThrow();
        var metadata=metadata(scope); var binding=binding(current,scope,root,metadata);
        var ids=root.plan().artifactIds(); int end=Math.min(ids.size(),pageOffset+limit);
        var pages=new ArrayList<FileParseDebugSourceSelectionViews.Page>();
        for (int i=Math.min(pageOffset,ids.size());i<end;i++) {
            var artifact=metadata.get(ids.get(i));
            var member=binding.members().stream().filter(item -> item.artifactId().equals(artifact.artifactId())).findFirst().orElse(null);
            String reason = binding.view().availability().equals("METADATA_ONLY") && member!=null
                    ? preprocessingReason(scope,artifact,metadata) : binding.view().availability();
            boolean ready=reason.equals("REQUIRES_ADMISSION");
            pages.add(new FileParseDebugSourceSelectionViews.Page(artifact.artifactId(),artifact.artifactRole(),artifact.inputItemId(),artifact.pageIndex(),i,
                    member==null?-1:member.itemOrder(),member==null?null:member.roleInGroup().name(),artifact.contentType(),artifact.checksumSha256(),artifact.width(),artifact.height(),
                    ready,reason));
        }
        // Cursor advances over actual request replay records, including unrelated roots, so filtering never stalls a page.
        var scanned=metadata.values().stream().filter(value -> REPLAY.contains(value.artifactRole()) && value.artifactId()>replayAfterId)
                .sorted(java.util.Comparator.comparing(FileParseArtifact::artifactId)).limit(limit+1L).toList();
        var replay=new ArrayList<FileParseDebugSourceSelectionViews.Replay>();
        for (var artifact:scanned.stream().limit(limit).toList()) {
            var owners=units.findArtifactProducers(scope,rootCode,artifact.artifactId());
            if (owners.stream().anyMatch(owner -> owner.plan().kind()!=FileParseUnitKind.ROOT))
                owners=owners.stream().filter(owner -> owner.plan().kind()!=FileParseUnitKind.ROOT).toList();
            var owner=owners.size()==1?owners.getFirst():null;
            var ancestry=ancestors(scope,artifact.artifactId(),metadata,new HashSet<>());
            if (owner!=null && Set.of(FileParseArtifactRole.AI_RAW,FileParseArtifactRole.EXTRACTED_JSON).contains(artifact.artifactRole()))
                for (Long id:owner.plan().artifactIds()) ancestry.addAll(ancestors(scope,id,metadata,new HashSet<>()));
            var coverage=ids.stream().filter(ancestry::contains).toList();
            if (coverage.isEmpty()) continue;
            sources.authorizeSourceMetadataHttp(current,requestId,List.of(artifact),owner==null?List.of():List.of(owner.plan().profileVersionId()));
            String reason=binding.view().availability().equals("METADATA_ONLY")?producerReason(scope,root,owner,artifact,request.asyncJobId()):binding.view().availability();
            if (reason.equals("REQUIRES_ADMISSION")) reason=preprocessingReason(scope,artifact,metadata);
            if (coverage.size()>100) reason="REPLAY_COVERAGE_LIMIT";
            replay.add(new FileParseDebugSourceSelectionViews.Replay(artifact.artifactId(),artifact.artifactRole(),artifact.pageIndex(),artifact.contentType(),artifact.checksumSha256(),
                    owner==null?null:owner.unitId(),owner==null?null:owner.plan().unitCode(),owner==null?null:owner.state().name(),coverage.stream().limit(100).toList(),
                    coverage.size()>100,reason.equals("REQUIRES_ADMISSION"),reason));
        }
        boolean moreReplay=scanned.size()>limit;
        return new FileParseDebugSourceSelectionViews.Items(binding.view(),mode,pages,end<ids.size()?end:null,end<ids.size(),replay,
                moreReplay?scanned.get(limit-1).artifactId():null,moreReplay,true,binding.view().availability());
    }
    private Binding binding(SecurityContext current,FileParseExecutionScope scope,FileParseUnitSnapshot root,Map<Long,FileParseArtifact> metadata) {
        if (!scope.equals(root.scope()) || root.plan().kind()!=FileParseUnitKind.ROOT || root.plan().parentUnitCode()!=null) throw invalid("ROOT");
        var group=groups.findById(scope.tenantId(),scope.sourceAppId(),scope.requestId(),root.plan().groupId()).orElseThrow();
        var members=groups.findItemsByGroup(scope.tenantId(),scope.sourceAppId(),scope.requestId(),group.groupId(),20_001);
        if (members.size()>20_000 || root.plan().artifactIds().size()>20_000) throw invalid("LIMIT");
        var pages=root.plan().artifactIds().stream().map(id -> Objects.requireNonNull(metadata.get(id),"source artifact unavailable")).toList();
        var sourceIds=new HashSet<Long>();
        for (var page:pages) sourceIds.addAll(ancestors(scope,page.artifactId(),metadata,new HashSet<>()));
        sources.authorizeSourceMetadataHttp(current,scope.requestId(),sourceIds.stream().map(metadata::get).toList(),List.of(root.plan().profileVersionId()));
        var profile=targets.published(current,root.plan().profileVersionId());
        String reason="METADATA_ONLY";
        if (root.attempt()<1) reason="ROOT_NOT_ATTEMPTED";
        else if (!members.stream().map(FileParseGroupItem::artifactId).filter(root.plan().artifactIds()::contains).toList().equals(root.plan().artifactIds())) reason="GROUP_MEMBERSHIP_CHANGED";
        else {
            var parameters=new LinkedHashMap<>(root.plan().parameters()); parameters.remove("_fileParseDecision");
            var stage=profile.definition().stages().stream().filter(value -> !value.skipped() && value.stageCode()==FileParseStageCode.EXTRACT).findFirst().orElse(null);
            String digest=FileParseUnitInputDigest.compute(profile.versionId(),profile.originalContentHash(),root.plan().processorCode(),root.plan().processorVersion(),
                    root.plan().parameters(),pages.stream().map(value -> new FileParseUnitInputDigest.Source(value.artifactId(),value.checksumSha256())).toList(),json);
            if (!profile.businessHandlerCode().equals(root.plan().businessHandlerCode()) || stage==null || !stage.processorCode().equals(root.plan().processorCode())
                    || !stage.processorVersion().equals(root.plan().processorVersion()) || !CanonicalJson.sha256Hex(json.valueToTree(parameters)).equals(CanonicalJson.sha256Hex(json.valueToTree(stage.safeParameters())))
                    || !digest.equals(root.plan().inputDigest())) reason="ROOT_PLAN_CHANGED";
            else if (root.state()==FileParseUnitSnapshot.State.SUCCEEDED && !CanonicalJson.sha256Hex(root.result()).equals(root.resultDigest())) reason="ROOT_RESULT_CHANGED";
        }
        var view=new FileParseDebugSourceSelectionViews.Root(scope.requestId(),root.unitId(),root.plan().unitCode(),group.groupId(),group.groupCode(),group.groupType(),group.groupOrder(),group.state().name(),
                profile.profileId(),profile.versionId(),profile.definition().profileCode(),profile.definition().versionNo(),profile.originalContentHash(),profile.businessHandlerCode(),
                root.state().name(),root.generation(),root.attempt(),pages.size(),reason);
        return new Binding(view,members);
    }
    private String producerReason(FileParseExecutionScope scope,FileParseUnitSnapshot root,FileParseUnitSnapshot owner,FileParseArtifact artifact,Long requestJobId) {
        if (owner==null) {
            if (artifact.artifactRole()!=FileParseArtifactRole.NATIVE_TEXT) return "PRODUCER_MISSING_OR_AMBIGUOUS";
            var nativeUnit=preprocess.findByOutputArtifactId(scope,artifact.artifactId()).orElse(null);
            return nativeUnit!=null && nativeUnit.state()==io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit.State.SUCCEEDED
                    ?"REQUIRES_ADMISSION":"PREPROCESS_PRODUCER_UNAVAILABLE";
        }
        try {
            if (!scope.equals(owner.scope())) return "PRODUCER_SCOPE_CHANGED";
            if (owner.plan().kind()!=FileParseUnitKind.ROOT) {
                if (!root.plan().unitCode().equals(owner.plan().parentUnitCode()) || owner.parentAttempt()==null || owner.parentAttempt()>root.attempt() || owner.generation()>root.generation()) return "PRODUCER_PARENT_CHANGED";
                planner.verify(root,owner.plan());
            }
            if (owner.state()==FileParseUnitSnapshot.State.SUCCEEDED) {
                if (!CanonicalJson.sha256Hex(owner.result()).equals(owner.resultDigest())) return "PRODUCER_RESULT_CHANGED";
            } else {
                if (owner.state()!=FileParseUnitSnapshot.State.FAILED || owner.retryable() || owner.contentFailure()==null) return "PRODUCER_OUTPUT_UNAVAILABLE";
                var strategy=ExtractionStrategyConfiguration.parseFrozenRoot(root.plan(),json).stream()
                        .filter(value -> ExtractionStrategyConfiguration.childPlan(root.plan(),value,json).unitCode().equals(owner.plan().unitCode())).findFirst().orElseThrow();
                new FileParseStrategyProofVerifier(() -> units,() -> artifacts,json,planner).verifyFailure(root,owner,strategy);
            }
            if (artifact.stageReceiptId()==null) return "REPLAY_RECEIPT_UNAVAILABLE";
            var receipt=receipts.findById(scope.tenantId(),scope.sourceAppId(),artifact.stageReceiptId()).orElseThrow();
            if (!scope.requestId().equals(receipt.requestId()) || !Objects.equals(requestJobId,receipt.asyncJobId())
                    || !Set.of(FileParseStageCode.EXTRACT,FileParseStageCode.BUSINESS_MATCH).contains(receipt.stageCode())
                    || !Set.of(io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus.SUCCEEDED,
                            io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus.FAILED,
                            io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus.WAITING_CONFIRMATION).contains(receipt.status())
                    || receipt.requestGeneration()>root.generation()) return "REPLAY_RECEIPT_UNAVAILABLE";
            return "REQUIRES_ADMISSION";
        } catch (IllegalArgumentException | IllegalStateException | java.util.NoSuchElementException invalid) {
            return "PRODUCER_PROOF_UNAVAILABLE";
        }
    }
    private String preprocessingReason(FileParseExecutionScope scope,FileParseArtifact artifact,Map<Long,FileParseArtifact> metadata) {
        for (Long id:ancestors(scope,artifact.artifactId(),metadata,new HashSet<>())) {
            var source=metadata.get(id);
            if (!Set.of(FileParseArtifactRole.PREPROCESS_PAGE,FileParseArtifactRole.ARCHIVE_MEMBER,FileParseArtifactRole.NATIVE_TEXT)
                    .contains(source.artifactRole())) continue;
            var unit=preprocess.findByOutputArtifactId(scope,id).orElse(null);
            if (unit==null || unit.state()!=io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit.State.SUCCEEDED)
                return "PREPROCESS_PRODUCER_UNAVAILABLE";
        }
        return "REQUIRES_ADMISSION";
    }
    private Set<Long> ancestors(FileParseExecutionScope scope,Long id,Map<Long,FileParseArtifact> metadata,Set<Long> visiting) {
        if (!metadata.containsKey(id) || !visiting.add(id) || visiting.size()>64) throw invalid("ANCESTRY");
        var result=new HashSet<Long>(); result.add(id);
        for (var link:relations.findByChild(scope.tenantId(),scope.sourceAppId(),scope.requestId(),id)) {
            if (!scope.tenantId().equals(link.tenantId()) || !scope.sourceAppId().equals(link.sourceAppId()) || !scope.requestId().equals(link.requestId())) throw invalid("ANCESTRY");
            result.addAll(ancestors(scope,link.parentArtifactId(),metadata,visiting));
        }
        visiting.remove(id); return result;
    }
    private Map<Long,FileParseArtifact> metadata(FileParseExecutionScope scope) {
        var values=artifacts.findByRequestIdBounded(scope.tenantId(),scope.sourceAppId(),scope.requestId(),20_001);
        if (values.size()>20_000) throw invalid("LIMIT");
        var result=new LinkedHashMap<Long,FileParseArtifact>();
        values.forEach(value -> result.put(value.artifactId(),value)); return result;
    }
    private static FileParseExecutionScope scope(SecurityContext current,Long requestId) {
        var scope=FileParseDebugRunService.requireUser(current); return new FileParseExecutionScope(scope.tenantId(),scope.sourceAppId(),requestId);
    }
    private record Binding(FileParseDebugSourceSelectionViews.Root view,List<FileParseGroupItem> members) { }
    private static IllegalArgumentException invalid(String kind) { return new IllegalArgumentException("FILE_PARSE_DEBUG_CATALOG_"+kind); }
}

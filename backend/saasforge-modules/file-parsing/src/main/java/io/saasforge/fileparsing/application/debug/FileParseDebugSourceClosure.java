package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.adapter.capability.DocumentMultimodalAiExtractProcessor;

import io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner;
import io.saasforge.fileparsing.application.quality.FileParseStrategyProofVerifier;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Dependency;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.DependencyKind;
import io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection;
import io.saasforge.fileparsing.core.debug.FileParseDebugTarget;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitInputDigest;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.quality.ExtractionStrategyConfiguration;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseInputItem;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseArtifactRelationRepository;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import tools.jackson.databind.json.JsonMapper;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import io.saasforge.fileparsing.port.FileParseArtifactContent;
import static io.saasforge.fileparsing.application.debug.FileParseDebugSourceService.changed;

/** One invocation's bounded metadata graph. Only selected producers and incoming dependencies are loaded. */
final class FileParseDebugSourceClosure {
    private final FileParseExecutionScope scope;
    private final FileParseRequestSnapshot request;
    private final Map<Long, FileParseArtifact> metadata = new LinkedHashMap<>();
    private final List<FileParseInputItem> inputs;
    private final FileParseGroupRepository groups;
    private final FileParseArtifactRelationRepository relations;
    private final FileParseStageReceiptRepository receipts;
    private final FileParseExecutionUnitRepository units;
    private final io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository preprocess;
    private final FileParseExpectedChildPlanner planner;
    private final FileParseStrategyProofVerifier proofs;
    private final Function<Long, FileParseDebugTarget> profileResolver;
    private final Function<Long,io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource.Media> media;
    private final io.saasforge.fileparsing.port.FileParseDebugAiSourceEvidencePort aiEvidence;
    private final Map<Long,List<Long>> implicitInputs = new LinkedHashMap<>();
    private final java.util.function.Consumer<FileParseDebugTarget> profileAuthorization;
    private final Function<FileParseArtifact, FileParseArtifactContent> contentVerifier;
    private final JsonMapper json = io.saasforge.common.json.JsonContractSupport.strictMapper();
    private final Map<String, Dependency> dependencies = new LinkedHashMap<>();
    private final Map<Long, FileParseArtifact> verified = new LinkedHashMap<>();
    private final Map<Long, FileParseDebugTarget> profiles = new LinkedHashMap<>();
    private final Set<Long> visiting = new HashSet<>();
    private final Set<String> verifiedUnits = new HashSet<>();
    private final Map<Long, FileParseUnitSnapshot> producers = new LinkedHashMap<>();
    private final List<io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource.Root> rootBindings = new java.util.ArrayList<>();
    private final Map<Long,io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource.Preprocess> preprocessBindings = new LinkedHashMap<>();
    private Set<Long> selectedPages = Set.of();
    private Set<Long> selectedReplay = Set.of();
    private boolean partial;
    private FileParseReceiptDiagnosticQualifier.Qualified receiptDiagnostic;
    private io.saasforge.fileparsing.core.flow.FileParseFailedDiagnosticEvidence diagnosticScope;
    void diagnosticScope(io.saasforge.fileparsing.core.flow.FileParseFailedDiagnosticEvidence fact) { diagnosticScope=fact; }

    FileParseDebugSourceClosure(FileParseRequestSnapshot request, List<FileParseArtifact> metadata, List<FileParseInputItem> inputs,
            FileParseGroupRepository groups, FileParseArtifactRelationRepository relations, FileParseStageReceiptRepository receipts,
            FileParseExecutionUnitRepository units, io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository preprocess, FileParseArtifactRepository artifacts, FileParseExpectedChildPlanner planner,
            Function<Long, FileParseDebugTarget> profileResolver, io.saasforge.fileparsing.port.FileParseDebugAiSourceEvidencePort aiEvidence, Function<Long,io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource.Media> media, java.util.function.Consumer<FileParseDebugTarget> profileAuthorization, Function<FileParseArtifact, FileParseArtifactContent> contentVerifier) {
        this.request = request; this.scope = new FileParseExecutionScope(request.tenantId(),request.sourceAppId(),request.requestId());
        this.inputs = inputs; this.groups = groups; this.relations = relations; this.receipts = receipts; this.units = units;
        this.preprocess = preprocess; this.planner = planner; this.profileResolver = profileResolver; this.aiEvidence = aiEvidence; this.media = media; this.profileAuthorization = profileAuthorization; this.contentVerifier = contentVerifier;
        this.proofs = new FileParseStrategyProofVerifier(() -> units, () -> artifacts, json, planner);
        for (var artifact : metadata) if (this.metadata.put(artifact.artifactId(),artifact) != null) throw changed("DUPLICATE_ARTIFACT");
    }
    void select(FileParseDebugSourceSelection selection) {
        profile(request.profileVersionId());
        if (selection.roots().stream().anyMatch(root -> root.rootCode() != null))
            partial = units.countRoots(scope) > selection.roots().stream().filter(root -> root.rootCode() != null).count();
        for (var selected : selection.roots()) {
            selectedPages = Set.copyOf(selected.pageArtifactIds()); selectedReplay = Set.copyOf(selected.replayArtifactIds());
            if (selected.rootCode() == null) {
                for (Long id : selected.pageArtifactIds()) {
                    if (artifact(id).artifactRole() != FileParseArtifactRole.INPUT) throw changed("INPUT_ROLE");
                    visit(id, null);
                }
                partial = true;
                rootBindings.add(new io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource.Root(selected,null,null,0,0,List.of()));
                continue;
            }
            var root = units.findByUnitCode(scope, selected.rootCode()).orElseThrow(() -> changed("ROOT"));
            if (!scope.equals(root.scope()) || root.plan().kind() != FileParseUnitKind.ROOT || !selected.groupId().equals(root.plan().groupId())) throw changed("ROOT");
            var ordered = root.plan().artifactIds().stream().filter(selected.pageArtifactIds()::contains).toList();
            if (!ordered.equals(selected.pageArtifactIds())) throw changed("PAGE_ORDER");
            partial |= !ordered.equals(root.plan().artifactIds());
            group(root, selected.pageArtifactIds());
            // Required output receipts are checked before interpreting their source payloads.
            for (Long id : selected.replayArtifactIds()) receipt(artifact(id), root);
            unit(root, root, false);
            for (Long id : selected.pageArtifactIds()) visit(id, root);
            for (Long id : selected.replayArtifactIds()) {
                var value = artifact(id);
                if (!Set.of(FileParseArtifactRole.OCR_RAW, FileParseArtifactRole.AI_RAW, FileParseArtifactRole.EXTRACTED_JSON,
                        FileParseArtifactRole.NATIVE_TEXT).contains(value.artifactRole())) throw changed("REPLAY_INPUT_ROLE");
                var owners = units.findArtifactProducers(scope, root.plan().unitCode(), id);
                if (owners.stream().anyMatch(u -> u.plan().kind() != FileParseUnitKind.ROOT)) owners = owners.stream().filter(u -> u.plan().kind() != FileParseUnitKind.ROOT).toList();
                if (value.artifactRole() == FileParseArtifactRole.NATIVE_TEXT && owners.isEmpty()) {
                    visit(id,root);
                } else {
                    if (owners.size() != 1) throw changed("PRODUCER");
                    unit(root, owners.getFirst(), true);
                }
                visit(id, root);
                if (!ancestors(id, new HashSet<>()).containsAll(selected.pageArtifactIds())) {
                    // A page-local raw may cover one page of a multi-page selection; the complete selection is checked below.
                    if (selected.pageArtifactIds().stream().noneMatch(ancestors(id, new HashSet<>())::contains)) throw changed("REPLAY_SOURCE");
                }
            }
            if (!selected.replayArtifactIds().isEmpty()) {
                Set<Long> covered = new HashSet<>();
                selected.replayArtifactIds().forEach(id -> covered.addAll(ancestors(id, new HashSet<>())));
                if (!covered.containsAll(selected.pageArtifactIds())) throw changed("REPLAY_INPUT_INCOMPLETE");
            }
            var replay = selected.replayArtifactIds().stream().map(id -> new io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource.ReplayInput(id,
                    producers.containsKey(id) ? producers.get(id).unitId() : null, ancestors(id,new HashSet<>()).stream().filter(sourceId -> !sourceId.equals(id)).sorted().toList(),
                    producers.containsKey(id) ? producers.get(id).plan() : null)).toList();
            rootBindings.add(new io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource.Root(selected,root.unitId(),root.plan(),root.generation(),root.attempt(),replay));
        }
    }
    /** Committed ordinary Stage evidence has no execution unit and grants no replay input. */
    void receiptDiagnosticInput(FileParseReceiptDiagnosticQualifier.Qualified fact) {
        if (!artifact(fact.source().artifactId()).equals(fact.source()) || !artifact(fact.raw().artifactId()).equals(fact.raw())
                || !artifact(fact.evidence().artifactId()).equals(fact.evidence())) throw changed("RECEIPT_DIAGNOSTIC_CHANGED");
        receiptDiagnostic=fact;
        if (!ancestors(fact.source().artifactId(),new HashSet<>()).containsAll(selectedPages)) throw changed("RECEIPT_DIAGNOSTIC_INPUT");
        visit(fact.evidence().artifactId(),null);
        if (!verified.containsKey(fact.source().artifactId()) || !verified.containsKey(fact.raw().artifactId())) throw changed("RECEIPT_DIAGNOSTIC_SOURCE");
    }
    /** Diagnostic-only input verification. Never registers failed outputs as replay producers. */
    void diagnosticInput(io.saasforge.fileparsing.core.flow.FileParseFailedDiagnosticEvidence fact) {
        var capturedEvidence=artifact(fact.evidenceArtifactId());
        var producer=units.findByUnitCode(scope,Objects.toString(capturedEvidence.safeSummary().get("executionUnitCode"),""))
                .filter(value -> value.unitId().equals(fact.unitId())).orElseThrow(() -> changed("DIAGNOSTIC_UNIT"));
        var root = units.findByUnitCode(scope,fact.rootUnitCode()).orElseThrow(() -> changed("DIAGNOSTIC_ROOT"));
        if (!scope.tenantId().equals(fact.tenantId()) || !scope.sourceAppId().equals(fact.sourceAppId()) || !scope.requestId().equals(fact.requestId())
                || !CanonicalJson.sha256Hex(json.valueToTree(producer.plan())).equals(fact.planDigest())
                || !producer.plan().artifactIds().contains(fact.sourceArtifactId())) throw changed("DIAGNOSTIC_UNIT");
        unit(root,producer,false);
        visit(fact.sourceArtifactId(),root);
        var raw=artifact(fact.rawArtifactId()); var evidence=artifact(fact.evidenceArtifactId());
        if (!fact.sourceDigest().equals(artifact(fact.sourceArtifactId()).checksumSha256()) || !fact.rawDigest().equals(raw.checksumSha256())
                || !fact.evidenceDigest().equals(evidence.checksumSha256()) || raw.artifactRole()!=FileParseArtifactRole.OCR_RAW
                || evidence.artifactRole()!=FileParseArtifactRole.EVIDENCE || !fact.rawStageReceiptId().equals(raw.stageReceiptId())
                || !fact.stageReceiptId().equals(evidence.stageReceiptId())
                || !fact.unitId().toString().equals(evidence.safeSummary().get("_fileParseUnitId"))
                || !producer.plan().unitCode().equals(evidence.safeSummary().get("executionUnitCode"))
                || !fact.planDigest().equals(evidence.safeSummary().get("_fileParseUnitPlanDigest"))
                || !Integer.toString(fact.attempt()).equals(Objects.toString(evidence.safeSummary().get("_fileParseUnitAttempt"),""))
                || !Long.toString(fact.generation()).equals(Objects.toString(evidence.safeSummary().get("_fileParseUnitGeneration"),""))) throw changed("DIAGNOSTIC_ARTIFACT");
        receipt(raw,root); receipt(evidence,root);
        var rawBytes=contentVerifier.apply(raw);
        if(rawBytes!=null) verifyOcr(raw,rawBytes,producer);
    }

    private void group(FileParseUnitSnapshot root, List<Long> pages) {
        var group = groups.findByRequestId(scope.tenantId(),scope.sourceAppId(),scope.requestId()).stream()
                .filter(g -> g.groupId().equals(root.plan().groupId())).findFirst().orElseThrow(() -> changed("GROUP"));
        requireScope(group.tenantId(),group.sourceAppId(),group.requestId());
        pin(DependencyKind.GROUP,group.groupId(),Map.of("id",group.groupId(),"code",group.groupCode(),"type",group.groupType(),"order",group.groupOrder()),null,null,root);
        var members = groups.findItemsByRequestId(scope.tenantId(),scope.sourceAppId(),scope.requestId()).stream()
                .filter(item -> item.groupId().equals(group.groupId())).sorted(Comparator.comparingInt(io.saasforge.fileparsing.core.workspace.FileParseGroupItem::itemOrder)).toList();
        for (Long id : pages) {
            var item = members.stream().filter(i -> id.equals(i.artifactId())).findFirst().orElseThrow(() -> changed("GROUP_ITEM"));
            requireScope(item.tenantId(),item.sourceAppId(),item.requestId());
            pin(DependencyKind.GROUP_ITEM,item.groupItemId(),item,null,null,root);
        }
        if (!members.stream().map(io.saasforge.fileparsing.core.workspace.FileParseGroupItem::artifactId).filter(pages::contains).toList().equals(pages)) throw changed("GROUP_PAGE_ORDER");
        partial |= members.size() != pages.size();
    }
    private void unit(FileParseUnitSnapshot root, FileParseUnitSnapshot value, boolean requireOutput) {
        if (!scope.equals(value.scope()) || !root.plan().groupId().equals(value.plan().groupId())
                || !root.plan().profileVersionId().equals(value.plan().profileVersionId()) || value.attempt() < 1) throw changed("UNIT");
        if (!verifiedUnits.add(value.unitId() + ":" + requireOutput)) {
            if (requireOutput && value.state() != FileParseUnitSnapshot.State.SUCCEEDED && value.contentFailure() == null) throw changed("UNIT_OUTPUT");
            return;
        }
        var profile = profile(value.plan().profileVersionId());
        if (!profile.businessHandlerCode().equals(value.plan().businessHandlerCode())) throw changed("UNIT_PROFILE");
        if (value.plan().kind() == FileParseUnitKind.ROOT) {
            var stage = profile.definition().stages().stream().filter(stageValue -> !stageValue.skipped()
                    && stageValue.stageCode() == io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT).findFirst().orElseThrow(() -> changed("UNIT_PROFILE_STAGE"));
            var parameters = new LinkedHashMap<>(value.plan().parameters()); parameters.remove("_fileParseDecision");
            if (!stage.processorCode().equals(value.plan().processorCode()) || !stage.processorVersion().equals(value.plan().processorVersion())
                    || !CanonicalJson.sha256Hex(json.valueToTree(stage.safeParameters())).equals(CanonicalJson.sha256Hex(json.valueToTree(parameters)))) throw changed("UNIT_PROFILE_STAGE");
            String digest = FileParseUnitInputDigest.compute(profile.versionId(),profile.originalContentHash(),value.plan().processorCode(),
                    value.plan().processorVersion(),value.plan().parameters(),value.plan().artifactIds().stream()
                            .map(id -> new FileParseUnitInputDigest.Source(id,artifact(id).checksumSha256())).toList(),json);
            if (!digest.equals(value.plan().inputDigest())) throw changed("UNIT_INPUT");
        } else {
            if (!root.plan().unitCode().equals(value.plan().parentUnitCode()) || value.parentAttempt() == null
                    || value.parentAttempt() > root.attempt() || value.generation() > root.generation()) throw changed("UNIT_PARENT");
            planner.verify(root,value.plan());
        }
        if (value.state() == FileParseUnitSnapshot.State.SUCCEEDED) {
            if (!CanonicalJson.sha256Hex(value.result()).equals(value.resultDigest())) throw changed("UNIT_RESULT");
        } else if (requireOutput) {
            if (value.contentFailure() == null || value.state() != FileParseUnitSnapshot.State.FAILED || value.retryable()) throw changed("UNIT_OUTPUT");
            value.contentFailure().verifyDigest(json);
            value.contentFailure().evidence().requireFor(value,json);
            value.contentFailure().evidence().requireRoot(root,json,false);
            var strategy = ExtractionStrategyConfiguration.parseFrozenRoot(root.plan(),json).stream()
                    .filter(s -> ExtractionStrategyConfiguration.childPlan(root.plan(),s,json).unitCode().equals(value.plan().unitCode()))
                    .findFirst().orElseThrow(() -> changed("FAILURE_STRATEGY"));
            proofs.verifyFailure(root,value,strategy);
        }
        pin(DependencyKind.UNIT,value.unitId(),value,null,null,root);
        if (requireOutput) {
            for (Long id : value.createdArtifactIds()) producers.put(id,value);
            if (value.contentFailure() != null) for (var evidence : value.contentFailure().evidence().evidence()) producers.put(evidence.artifactId(),value);
            for (Long id : value.createdArtifactIds()) {
                var output = metadata.get(id);
                if (output == null) continue;
                if (output.artifactRole() == FileParseArtifactRole.EVIDENCE) {
                    var coverage = ancestors(id,new HashSet<>());
                    if (coverage.size() == 1 || selectedPages.stream().anyMatch(coverage::contains)) visit(id,root);
                }
                // A structured AI snapshot requires its real provider-success evidence from the same unit.
                if (output.artifactRole() == FileParseArtifactRole.AI_RAW && selectedReplay.stream()
                        .anyMatch(selectedId -> artifact(selectedId).artifactRole() == FileParseArtifactRole.EXTRACTED_JSON)) visit(id,root);
            }
            if (value.contentFailure() != null) for (var evidence : value.contentFailure().evidence().evidence()) visit(evidence.artifactId(),root);
        }
    }
    private void visit(Long id, FileParseUnitSnapshot root) {
        if (verified.containsKey(id)) return;
        if (!visiting.add(id) || visiting.size() > 64 || verified.size() > 20_000) throw changed("CLOSURE_CYCLE_OR_BOUNDS");
        var value = artifact(id);
        if (value.artifactRole() != FileParseArtifactRole.INPUT) receipt(value,root);
        var parents = relations.findByChild(scope.tenantId(),scope.sourceAppId(),scope.requestId(),id);
        var producer = producers.get(id);
        boolean nativeAi = producer != null && (value.artifactRole() == FileParseArtifactRole.AI_RAW || value.artifactRole() == FileParseArtifactRole.EXTRACTED_JSON)
                && DocumentMultimodalAiExtractProcessor.PROCESSOR_CODE.equals(effectiveProcessor(producer));
        if (nativeAi) {
            Set<Long> coverage = new HashSet<>();
            producer.plan().artifactIds().forEach(sourceId -> coverage.addAll(ancestors(sourceId,new HashSet<>())));
            coverage.retainAll(root.plan().artifactIds());
            if (!selectedPages.containsAll(coverage)) throw changed("AI_PARTIAL_REPLAY_REQUIRES_ALL_CALL_INPUTS");
            implicitInputs.put(id,producer.plan().artifactIds());
            for (Long sourceId : producer.plan().artifactIds()) visit(sourceId,root);
        }
        if (value.artifactRole() != FileParseArtifactRole.INPUT && value.artifactRole() != FileParseArtifactRole.EVIDENCE && parents.isEmpty() && !nativeAi) throw changed("RELATION_MISSING");
        for (var relation : parents) {
            requireScope(relation.tenantId(),relation.sourceAppId(),relation.requestId());
            if (!id.equals(relation.childArtifactId())) throw changed("RELATION");
            if (value.artifactRole() == FileParseArtifactRole.OCR_RAW && relation.relationType() != io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType.OCR_EXTRACTED_TO
                    || value.artifactRole() == FileParseArtifactRole.AI_RAW && relation.relationType() != io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType.AI_EXTRACTED_TO)
                throw changed("RELATION_TYPE");
            visit(relation.parentArtifactId(),root);
            pin(DependencyKind.RELATION,relation.relationId(),relation,null,null,root);
        }
        if (Set.of(FileParseArtifactRole.PREPROCESS_PAGE,FileParseArtifactRole.ARCHIVE_MEMBER,FileParseArtifactRole.NATIVE_TEXT).contains(value.artifactRole())) preprocessing(value,root);
        if (value.inputItemId() != null) {
            var input = inputs.stream().filter(i -> i.inputItemId().equals(value.inputItemId())).findFirst().orElseThrow(() -> changed("INPUT"));
            requireScope(input.tenantId(),input.sourceAppId(),input.requestId());
            if (value.artifactRole() == FileParseArtifactRole.INPUT && (!input.fileCode().equals(value.fileCode())
                    || !input.checksumSha256().equals(value.checksumSha256()) || input.sizeBytes() != value.sizeBytes()
                    || !input.contentType().equals(value.contentType()))) throw changed("INPUT");
            pin(DependencyKind.INPUT,input.inputItemId(),input,input.fileCode(),null,root);
        } else if (value.artifactRole() == FileParseArtifactRole.INPUT) throw changed("INPUT");
        var bytes = contentVerifier.apply(value);
        if (bytes != null && value.artifactRole() == FileParseArtifactRole.OCR_RAW) verifyOcr(value, bytes);
        if (value.artifactRole() == FileParseArtifactRole.AI_RAW) verifyAi(value,bytes,root);
        verified.put(id,value); visiting.remove(id);
        pin(DependencyKind.ARTIFACT,id,value,value.fileCode(),value.pageIndex(),root);
    }
    private void preprocessing(FileParseArtifact artifact, FileParseUnitSnapshot root) {
        var unit = preprocess.findByOutputArtifactId(scope,artifact.artifactId()).orElseThrow(() -> changed("PREPROCESS_UNIT"));
        var plan = unit.plan(); var result = unit.result(); var source = artifact(plan.sourceArtifactId());
        if (!scope.equals(unit.context().scope()) || unit.state() != io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit.State.SUCCEEDED
                || result == null || !unit.id().equals(result.unitId()) || result.attempt() != unit.attempt()
                || result.generation() != unit.context().generation() || !result.planDigest().equals(plan.digest())
                || !Objects.equals(artifact.stageReceiptId(),unit.context().receiptId()) || !plan.inputDigest().equals(source.checksumSha256())
                || artifact.artifactRole() != plan.outputRole() || !Objects.equals(artifact.pageIndex(),plan.pageIndex())
                || !artifactFact(artifact).equals(artifactFact(result.artifact()))) throw changed("PREPROCESS_FACTS");
        var receipt = receipts.findById(scope.tenantId(),scope.sourceAppId(),unit.context().receiptId()).orElseThrow(() -> changed("PREPROCESS_RECEIPT"));
        if (receipt.requestGeneration() != result.generation()
                || !Set.of(io.saasforge.fileparsing.core.stage.FileParseStageCode.PREPROCESS,io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT,
                        io.saasforge.fileparsing.core.stage.FileParseStageCode.BUSINESS_MATCH).contains(receipt.stageCode())) throw changed("PREPROCESS_RECEIPT");
        var links = relations.findByChild(scope.tenantId(),scope.sourceAppId(),scope.requestId(),artifact.artifactId());
        if (links.stream().noneMatch(r -> r.parentArtifactId().equals(source.artifactId()) && r.relationType() == plan.relationType())) throw changed("PREPROCESS_RELATION");
        var geometry = result.geometry();
        if (geometry != null && (!Objects.equals(artifact.width(),geometry.outputWidth()) || !Objects.equals(artifact.height(),geometry.outputHeight())
                || source.contentType().startsWith("image/") && (!Objects.equals(media.apply(source.artifactId()).width(),geometry.sourceWidth()) || !Objects.equals(media.apply(source.artifactId()).height(),geometry.sourceHeight()))))
            throw changed("PREPROCESS_GEOMETRY");
        if (geometry != null && plan.recipe().steps().stream().allMatch(step -> step.operation().code().equals("local.image-normalize"))) {
            double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
            for (double x : new double[]{0,geometry.outputWidth()}) for (double y : new double[]{0,geometry.outputHeight()}) {
                var point = geometry.toSource(x,y); minX = Math.min(minX,point[0]); minY = Math.min(minY,point[1]); maxX = Math.max(maxX,point[0]); maxY = Math.max(maxY,point[1]);
            }
            if (!(geometry.a() == 0 && geometry.d() == 0 || geometry.b() == 0 && geometry.c() == 0)
                    || Math.abs(minX) > 1e-6 || Math.abs(minY) > 1e-6 || Math.abs(maxX - geometry.sourceWidth()) > 1e-6
                    || Math.abs(maxY - geometry.sourceHeight()) > 1e-6) throw changed("PREPROCESS_NORMALIZE_GEOMETRY");
        }
        for (var step : plan.recipe().steps()) if (step.operation().code().equals("local.image-crop")) {
            var crop = io.saasforge.fileparsing.core.region.FileParseRegionGeometry.fromSummary((Map<?,?>) step.parameters().get("geometry"));
            if (geometry == null || !crop.sourceArtifactId().equals(source.artifactId()) || !Objects.equals(artifact.pageIndex(),crop.pageIndex())
                    || !Objects.equals(media.apply(source.artifactId()).width(),crop.sourceWidth()) || !Objects.equals(media.apply(source.artifactId()).height(),crop.sourceHeight())
                    || crop.pixelBounds().width() != geometry.outputWidth() || crop.pixelBounds().height() != geometry.outputHeight()
                    || geometry.a() != 1 || geometry.d() != 1 || geometry.b() != 0 || geometry.c() != 0
                    || geometry.tx() != crop.pixelBounds().x() || geometry.ty() != crop.pixelBounds().y()) throw changed("PREPROCESS_CROP_GEOMETRY");
        }
        var outputs = preprocess.findOutputs(scope,unit.id());
        if (outputs.size() != 1) throw changed("PREPROCESS_OUTPUT");
        var output = outputs.getFirst();
        requireScope(output.tenantId(),output.sourceAppId(),output.requestId());
        if (!output.unitId().equals(unit.id()) || !output.artifactId().equals(artifact.artifactId()) || !output.role().equals("PRIMARY")
                || output.outputOrder() != 0 || !output.checksumSha256().equals(artifact.checksumSha256()) || !output.executionRef().equals(unit.executionRef())) throw changed("PREPROCESS_OUTPUT");
        preprocessBindings.put(artifact.artifactId(),new io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource.Preprocess(unit.id(),output.outputId(),artifact.artifactId(),source.artifactId(),plan,geometry));
        pin(DependencyKind.PREPROCESS_UNIT,unit.id(),unit,null,null,root);
        pin(DependencyKind.PREPROCESS_OUTPUT,output.outputId(),output,null,null,root);
        if (plan.recoveryAttempt() != null) {
            var primary = preprocess.findByUnitCode(scope,plan.recoveryAttempt().primaryUnitCode()).orElseThrow(() -> changed("PREPROCESS_PRIMARY"));
            if (!scope.equals(primary.context().scope()) || !primary.plan().digest().equals(plan.recoveryAttempt().primaryPlanDigest())
                    || !primary.plan().sourceArtifactId().equals(plan.sourceArtifactId()) || primary.state() != io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit.State.FAILED)
                throw changed("PREPROCESS_PRIMARY");
            pin(DependencyKind.PREPROCESS_UNIT,primary.id(),primary,null,null,root);
        }
    }
    private String artifactFact(FileParseArtifact artifact) {
        var node = (tools.jackson.databind.node.ObjectNode) json.valueToTree(artifact); node.remove("createdAt");
        return io.saasforge.fileparsing.core.crypto.CanonicalJson.toCanonicalString(node);
    }
    private String effectiveProcessor(FileParseUnitSnapshot unit) {
        if (unit.plan().parameters().get("delegate") instanceof Map<?,?> delegate) return Objects.toString(delegate.get("processorCode"),"");
        return unit.plan().processorCode();
    }
    private void verifyAi(FileParseArtifact artifact, FileParseArtifactContent bytes, FileParseUnitSnapshot root) {
        var producer = producers.get(artifact.artifactId());
        if (producer == null || !DocumentMultimodalAiExtractProcessor.PROCESSOR_CODE.equals(effectiveProcessor(producer))
                || !Objects.equals(root.plan().groupId().toString(),Objects.toString(artifact.safeSummary().get("groupId"),null))) throw changed("AI_UNIT");
        var params = producer.plan().parameters();
        if (params.get("delegate") instanceof Map<?,?> delegate && delegate.get("parameters") instanceof Map<?,?> nested) {
            params = new LinkedHashMap<>(); for (var entry : nested.entrySet()) params.put(entry.getKey().toString(),entry.getValue());
        }
        String useCase = Objects.toString(params.get("aiUseCaseCode"),"");
        var receipt = receipts.findById(scope.tenantId(),scope.sourceAppId(),artifact.stageReceiptId()).orElseThrow(() -> changed("AI_RECEIPT"));
        if (useCase.isBlank() || receipt.stageCode() != io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT) throw changed("AI_USE_CASE");
        Object receiptUseCase = receipt.outputSafeContext().get("aiUseCaseCode");
        if (receiptUseCase != null && !useCase.equals(receiptUseCase.toString())) throw changed("AI_USE_CASE");
        Long invocationId;
        try { invocationId = Long.valueOf(Objects.toString(artifact.safeSummary().get("aiInvocationId"),"")); }
        catch (NumberFormatException failure) { throw changed("AI_INVOCATION"); }
        if (producer.state() == FileParseUnitSnapshot.State.SUCCEEDED) {
            if (!useCase.equals(producer.result().path("aiUseCaseCode").asText())) throw changed("AI_USE_CASE");
            boolean matched = false;
            for (var group : producer.result().path("groups")) if (root.plan().groupId().toString().equals(group.path("groupId").asText())
                    && invocationId.toString().equals(group.path("aiInvocationId").asText()) && group.path("pageCount").asInt() == producer.plan().artifactIds().size()) matched = true;
            if (!matched) throw changed("AI_UNIT_INVOCATION");
        }
        var proof = aiEvidence.verify(new Scope(scope.tenantId(),scope.sourceAppId()),scope.requestId(),invocationId,bytes == null ? null : json.readTree(bytes.bytes()));
        pin(DependencyKind.AI_INVOCATION,invocationId,proof,null,null,root);
    }
    private void verifyOcr(FileParseArtifact raw, FileParseArtifactContent bytes) {
        var producer = producers.get(raw.artifactId());
        if (receiptDiagnostic!=null && receiptDiagnostic.raw().artifactId().equals(raw.artifactId())) {
            verifyOcrResult(bytes,receiptDiagnostic.source());
            return;
        }
        if (producer == null) throw changed("PRODUCER");
        verifyOcr(raw,bytes,producer);
    }
    private void verifyOcr(FileParseArtifact raw, FileParseArtifactContent bytes,FileParseUnitSnapshot producer) {
        var incoming = relations.findByChild(scope.tenantId(),scope.sourceAppId(),scope.requestId(),raw.artifactId());
        if (incoming.size() != 1) throw changed("OCR_SOURCE");
        var source = artifact(incoming.getFirst().parentArtifactId());
        if (!source.contentType().startsWith("image/") || !producer.plan().artifactIds().contains(source.artifactId())) throw changed("OCR_SOURCE");
        Map<String,Object> parameters = producer.plan().parameters();
        if (producer.plan().kind() == FileParseUnitKind.STRATEGY) {
            var node = json.valueToTree(parameters).path("delegate").path("parameters");
            parameters = json.convertValue(node, new tools.jackson.core.type.TypeReference<Map<String,Object>>() { });
        }
        String type = Objects.toString(parameters.get("ocrRecognitionType"),"GENERAL_TEXT");
        String call = "ocr:" + io.saasforge.common.crypto.Sha256Digests.framed(source.artifactId().toString(),source.checksumSha256(),type,
                producer.plan().unitCode(),producer.plan().profileVersionId().toString(),CanonicalJson.sha256Hex(json.valueToTree(parameters)));
        if (!call.equals(raw.safeSummary().get("callIdentity")) || !source.artifactId().toString().equals(raw.safeSummary().get("sourceArtifactId"))) throw changed("CALL_IDENTITY");
        verifyOcrResult(bytes,source);
    }
    private void verifyOcrResult(FileParseArtifactContent bytes,FileParseArtifact source) {
        var payload = json.readTree(bytes.bytes());
        if (!payload.isObject() || !payload.path("fields").isArray() || !payload.path("textBlocks").isArray()
                || !payload.path("tables").isArray() || !payload.path("warnings").isArray()) throw changed("OCR_RESULT");
        var result = json.treeToValue(payload,io.saasforge.ocr.domain.OcrProviderResult.class);
        if (result.layout() != null) {
            if (result.layout().pages().size() != 1) throw changed("OCR_FRAMES");
            var page = result.layout().pages().getFirst();
            if (page.width() != null && (!Objects.equals(media.apply(source.artifactId()).width(),page.width()) || !Objects.equals(media.apply(source.artifactId()).height(),page.height()))) throw changed("OCR_GEOMETRY");
        }
    }
    private void receipt(FileParseArtifact artifact, FileParseUnitSnapshot unit) {
        if (artifact.stageReceiptId() == null) throw changed("RECEIPT");
        var receipt = receipts.findById(scope.tenantId(),scope.sourceAppId(),artifact.stageReceiptId()).orElseThrow(() -> changed("RECEIPT"));
        requireScope(receipt.tenantId(),receipt.sourceAppId(),receipt.requestId());
        if (receiptDiagnostic!=null && (artifact.artifactId().equals(receiptDiagnostic.evidence().artifactId()) && !receipt.equals(receiptDiagnostic.receipt())
                || artifact.artifactId().equals(receiptDiagnostic.raw().artifactId()) && !receipt.equals(receiptDiagnostic.rawReceipt()))) throw changed("RECEIPT_DIAGNOSTIC_CHANGED");
        boolean acceptedEnvelope = diagnosticScope == null
                ? Objects.equals(request.asyncJobId(),receipt.asyncJobId())
                    && Set.of(FileParseStageReceiptStatus.SUCCEEDED,FileParseStageReceiptStatus.FAILED,FileParseStageReceiptStatus.WAITING_CONFIRMATION).contains(receipt.status())
                : receipt.asyncJobId()!=null && receipt.requestGeneration()<=diagnosticScope.generation();
        if (!artifact.stageReceiptId().equals(receipt.receiptId()) || !acceptedEnvelope
                || unit != null && receipt.requestGeneration() > unit.generation()) throw changed("RECEIPT");
        if (Set.of(FileParseArtifactRole.OCR_RAW,FileParseArtifactRole.AI_RAW,FileParseArtifactRole.EXTRACTED_JSON).contains(artifact.artifactRole())
                && !Set.of(io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT,io.saasforge.fileparsing.core.stage.FileParseStageCode.BUSINESS_MATCH).contains(receipt.stageCode())) throw changed("RECEIPT_STAGE");
        if (diagnosticScope != null && (artifact.artifactId().equals(diagnosticScope.rawArtifactId())
                || artifact.artifactId().equals(diagnosticScope.evidenceArtifactId()))) {
            if (receipt.stageCode() != io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT
                    || artifact.artifactId().equals(diagnosticScope.evidenceArtifactId()) && receipt.requestGeneration() != diagnosticScope.generation())
                throw changed("DIAGNOSTIC_RECEIPT");
        }
        if (receipt.outputPayload() != null && !CanonicalJson.sha256Hex(json.readTree(receipt.outputPayload())).equals(receipt.outputPayloadDigest())) throw changed("RECEIPT_DIGEST");
        pin(DependencyKind.RECEIPT,receipt.receiptId(),receipt,null,null,unit);
    }
    private Set<Long> ancestors(Long id, Set<Long> seen) {
        if (!seen.add(id) || seen.size() > 20_000) return seen;
        relations.findByChild(scope.tenantId(),scope.sourceAppId(),scope.requestId(),id).forEach(r -> ancestors(r.parentArtifactId(),seen));
        implicitInputs.getOrDefault(id,List.of()).forEach(sourceId -> ancestors(sourceId,seen));
        return seen;
    }
    private FileParseArtifact artifact(Long id) {
        var value = metadata.get(id); if (value == null) throw changed("ARTIFACT");
        requireScope(value.tenantId(),value.sourceAppId(),value.requestId()); return value;
    }
    private FileParseDebugTarget profile(Long id) {
        return profiles.computeIfAbsent(id,key -> {
            var profile = profileResolver.apply(key);
            profileAuthorization.accept(profile);
            if (!scope.sourceAppId().equals(profile.appId()) || !key.equals(profile.versionId())) throw changed("PROFILE");
            pin(DependencyKind.PROFILE_VERSION,key,profile.canonicalSnapshot(),null,null,null); return profile;
        });
    }
    private void requireScope(Long tenant, Long app, Long requestId) {
        if (!scope.tenantId().equals(tenant) || !scope.sourceAppId().equals(app) || !scope.requestId().equals(requestId)) throw changed("SCOPE");
    }
    private void pin(DependencyKind kind, Long id, Object fact, String file, Integer page, FileParseUnitSnapshot unit) {
        String key = kind.name() + ":" + id;
        var value = new Dependency(scope.requestId(),unit == null ? null : unit.plan().groupId(),unit == null ? null : unit.plan().unitCode(),
                kind,id,CanonicalJson.sha256Hex(json.valueToTree(fact)),file,page);
        var old = dependencies.putIfAbsent(key,value);
        if (old != null && !old.digest().equals(value.digest())) throw changed("CONFLICTING_FACT");
    }
    List<Dependency> dependencies() { return dependencies.values().stream().sorted(Comparator.comparing((Dependency d) -> d.kind().name()).thenComparing(Dependency::dependencyId)).toList(); }
    List<FileParseArtifact> artifacts() { return verified.values().stream().sorted(Comparator.comparing(FileParseArtifact::artifactId)).toList(); }
    List<FileParseDebugTarget> profiles() { return profiles.values().stream().sorted(Comparator.comparing(FileParseDebugTarget::versionId)).toList(); }
    List<io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource.Root> roots() { return List.copyOf(rootBindings); }
    List<io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource.Preprocess> preprocess() { return preprocessBindings.values().stream().sorted(Comparator.comparing(io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource.Preprocess::artifactId)).toList(); }
    boolean partial() { return partial; }
}

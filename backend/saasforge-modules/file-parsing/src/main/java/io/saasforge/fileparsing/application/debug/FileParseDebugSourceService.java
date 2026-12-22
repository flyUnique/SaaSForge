package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection;
import io.saasforge.fileparsing.core.debug.FileParseDebugTarget;
import io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.port.FileParseArtifactContent;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseArtifactRelationRepository;
import io.saasforge.fileparsing.port.FileParseDebugSourceContentPort;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseInputItemRepository;
import io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Source preparation performs no production writes and never calls a provider. */
public final class FileParseDebugSourceService {
    private final FileParseRequestRepository requests;
    private final FileParseInputItemRepository inputs;
    private final FileParseArtifactRepository artifacts;
    private final FileParseGroupRepository groups;
    private final FileParseArtifactRelationRepository relations;
    private final FileParseStageReceiptRepository receipts;
    private final FileParseExecutionUnitRepository units;
    private final FileParsePreprocessUnitRepository preprocess;
    private final FileParseDebugSourceContentPort content;
    private final io.saasforge.fileparsing.port.FileParseDebugAiSourceEvidencePort aiEvidence;
    private final FileParseDebugTargetService targets;
    private final FileParseDebugAuthorization authorization;
    private final FileParseExpectedChildPlanner planner;
    private final JsonMapper mapper = new JsonMapper();
    private enum ProfileAccess { HTTP_ADMISSION, HTTP_HISTORY, EXECUTION }


    public FileParseDebugSourceService(FileParseRequestRepository requests, FileParseInputItemRepository inputs,
            FileParseArtifactRepository artifacts, FileParseGroupRepository groups, FileParseArtifactRelationRepository relations,
            FileParseStageReceiptRepository receipts, FileParseExecutionUnitRepository units, FileParsePreprocessUnitRepository preprocess,
            FileParseDebugSourceContentPort content, io.saasforge.fileparsing.port.FileParseDebugAiSourceEvidencePort aiEvidence, FileParseDebugTargetService targets, FileParseDebugAuthorization authorization,
            FileParseExpectedChildPlanner planner) {
        this.requests = Objects.requireNonNull(requests); this.inputs = Objects.requireNonNull(inputs);
        this.artifacts = Objects.requireNonNull(artifacts); this.groups = Objects.requireNonNull(groups);
        this.relations = Objects.requireNonNull(relations); this.receipts = Objects.requireNonNull(receipts);
        this.units = Objects.requireNonNull(units); this.preprocess = Objects.requireNonNull(preprocess);
        this.content = Objects.requireNonNull(content); this.aiEvidence = Objects.requireNonNull(aiEvidence); this.targets = Objects.requireNonNull(targets);
        this.authorization = Objects.requireNonNull(authorization); this.planner = Objects.requireNonNull(planner);
    }
    FileParseDebugMetadataRead metadataRead(SecurityContext current) {
        return new FileParseDebugMetadataRead(current,authorization,content,requests,artifacts);
    }
    /** Timeline/history authority checks native metadata without pretending failed content is a replay source. */
    public void authorizeDiagnosticFactsHttp(SecurityContext current,Long requestId,java.util.Collection<Long> artifactIds,
            java.util.Collection<Long> profileIds) {
        authorizeDiagnosticFactsHttp(current,requestId,artifactIds,profileIds,ProfileAccess.HTTP_ADMISSION);
    }
    public void authorizeHistoricalDiagnosticFactsHttp(SecurityContext current,Long requestId,java.util.Collection<Long> artifactIds,
            java.util.Collection<Long> profileIds) {
        authorizeDiagnosticFactsHttp(current,requestId,artifactIds,profileIds,ProfileAccess.HTTP_HISTORY);
    }
    private void authorizeDiagnosticFactsHttp(SecurityContext current,Long requestId,java.util.Collection<Long> artifactIds,
            java.util.Collection<Long> profileIds,ProfileAccess access) {
        var scope=FileParseDebugRunService.requireUser(current);
        var request=requests.findSnapshotById(scope.tenantId(),scope.sourceAppId(),requestId).orElseThrow();
        var ids=new java.util.LinkedHashSet<Long>(profileIds); ids.add(request.profileVersionId());
        if (ids.size() > 20_000) throw changed("PROFILE_LIMIT");
        var profiles=ids.stream().map(id -> access == ProfileAccess.HTTP_HISTORY
                ? targets.publishedHistorical(current,id) : targets.published(current,id)).toList();
        if (access == ProfileAccess.HTTP_HISTORY) authorization.forHttpHistoricalSourceProfiles(current,requestId,profiles);
        else authorization.forHttpSourceProfiles(current,requestId,profiles);
        if(artifactIds.size()>20_000) throw changed("DIAGNOSTIC_LIMIT");
        var available=artifacts.findByRequestId(scope.tenantId(),scope.sourceAppId(),requestId).stream()
                .collect(java.util.stream.Collectors.toMap(FileParseArtifact::artifactId,java.util.function.Function.identity()));
        for(Long id:artifactIds) content.requireAvailable(new FileParseDebugSourceContentPort.Read(scope,current.actor().actorId(),
                "diagnostic-http:session:"+current.sessionId(),Objects.requireNonNull(available.get(id),"diagnostic source artifact unavailable")));
    }
    /** Catalog metadata authorization is not a VerifiedDebugSource and never substitutes for admission. */
    public io.saasforge.fileparsing.port.FileParseRequestSnapshot authorizeSourceMetadataHttp(SecurityContext current,Long requestId,java.util.Collection<FileParseArtifact> selected,
            java.util.Collection<Long> profileIds) {
        return authorizeSourceMetadataHttp(current,requestId,selected,profileIds,ProfileAccess.HTTP_ADMISSION);
    }
    public io.saasforge.fileparsing.port.FileParseRequestSnapshot authorizeHistoricalSourceMetadataHttp(SecurityContext current,Long requestId,
            java.util.Collection<FileParseArtifact> selected,java.util.Collection<Long> profileIds) {
        return authorizeSourceMetadataHttp(current,requestId,selected,profileIds,ProfileAccess.HTTP_HISTORY);
    }
    private io.saasforge.fileparsing.port.FileParseRequestSnapshot authorizeSourceMetadataHttp(SecurityContext current,Long requestId,
            java.util.Collection<FileParseArtifact> selected,java.util.Collection<Long> profileIds,ProfileAccess access) {
        var scope=FileParseDebugRunService.requireUser(current);
        var request=requests.findSnapshotById(scope.tenantId(),scope.sourceAppId(),requestId).orElseThrow();
        java.util.function.Function<Long,FileParseDebugTarget> profileResolver = id -> access == ProfileAccess.HTTP_HISTORY
                ? targets.publishedHistorical(current,id) : targets.published(current,id);
        var requestProfile=profileResolver.apply(request.profileVersionId());
        if (!requestProfile.profileId().equals(request.profileId()) || !requestProfile.businessHandlerCode().equals(request.businessHandlerCode())) throw changed("PROFILE");
        var ids=new java.util.LinkedHashSet<Long>(profileIds); ids.add(request.profileVersionId());
        if (ids.size() > 20_000) throw changed("PROFILE_LIMIT");
        var profiles=ids.stream().map(profileResolver).toList();
        if (access == ProfileAccess.HTTP_HISTORY) authorization.forHttpHistoricalSourceProfiles(current,requestId,profiles);
        else authorization.forHttpSourceProfiles(current,requestId,profiles);
        if (selected.size()>20_000) throw changed("CATALOG_LIMIT");
        for (var artifact:selected) {
            if (!scope.tenantId().equals(artifact.tenantId()) || !scope.sourceAppId().equals(artifact.sourceAppId()) || !requestId.equals(artifact.requestId())) throw changed("SCOPE");
            content.requireAvailable(new FileParseDebugSourceContentPort.Read(scope,current.actor().actorId(),"source-catalog:session:"+current.sessionId(),artifact));
        }
        return request;
    }
    /** Server-resolved committed receipt proof, never a prepared Run or a replay source. */
    public record ReceiptDiagnostic(FileParseVerifiedDebugSource source,io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot receipt,
            Map<String,Object> parameters,Long evidenceArtifactId,Long rawArtifactId,Long sourceArtifactId) {
        public ReceiptDiagnostic { parameters=Map.copyOf(parameters); }
    }
    public ReceiptDiagnostic prepareReceiptDiagnosticHistoricalHttp(SecurityContext current,Long requestId,Long evidenceId) {
        var scope=FileParseDebugRunService.requireUser(current);
        var request=requests.findSnapshotById(scope.tenantId(),scope.sourceAppId(),requestId).orElseThrow();
        var profile=targets.publishedHistorical(current,request.profileVersionId());
        authorization.forHttpHistoricalTargets(current,requestId,List.of(profile));
        var metadata=artifacts.findByRequestId(scope.tenantId(),scope.sourceAppId(),requestId);
        var fact=new FileParseReceiptDiagnosticQualifier(receipts,relations,units).qualify(request,profile,metadata,evidenceId);
        var original=metadata.stream().filter(value -> value.artifactRole()==io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.INPUT
                && Objects.equals(value.inputItemId(),fact.source().inputItemId())).toList();
        if (original.size()!=1) throw changed("RECEIPT_DIAGNOSTIC_INPUT");
        var selection=new FileParseDebugSourceSelection(requestId,List.of(new FileParseDebugSourceSelection.Root(null,null,List.of(original.getFirst().artifactId()),List.of())));
        var source=load(current,selection,Mode.PARSE_COMPARE,"diagnostic-http:session:"+current.sessionId(),true,List.of(),ProfileAccess.HTTP_HISTORY,null,fact);
        if (!source.sourceProfiles().contains(fact.profile())) throw changed("RECEIPT_DIAGNOSTIC_PROFILE_CHANGED");
        return new ReceiptDiagnostic(source,fact.receipt(),fact.stage().safeParameters(),evidenceId,fact.raw().artifactId(),fact.source().artifactId());
    }
    public FileParseArtifactContent readReceiptDiagnosticHistoricalHttp(SecurityContext current,ReceiptDiagnostic frozen,Long artifactId) {
        var fresh=prepareReceiptDiagnosticHistoricalHttp(current,frozen.source().selection().sourceRequestId(),frozen.evidenceArtifactId());
        requireSame(frozen.source(),fresh.source());
        if (!List.of(fresh.rawArtifactId(),fresh.evidenceArtifactId()).contains(artifactId)) throw changed("RECEIPT_DIAGNOSTIC_ARTIFACT");
        return readOne(current,fresh.source(),artifactId,"diagnostic-http:session:"+current.sessionId());
    }
    /** A Golden capture has no candidate rule dependency. Native source handlers still authorize every source. */
    public FileParseVerifiedDebugSource prepareCaseHttp(SecurityContext current, FileParseDebugSourceSelection selection, Mode mode) {
        var request = requests.findSnapshotById(current.tenantId(),current.appId(),selection.sourceRequestId()).orElseThrow();
        return prepareHttp(current,selection,mode,List.of(targets.published(current,request.profileVersionId())));
    }
    /** An independent historical projection; it does not qualify these sources for a new Run. */
    public FileParseVerifiedDebugSource prepareCaseHistoricalHttp(SecurityContext current, FileParseDebugSourceSelection selection, Mode mode) {
        var request = requests.findSnapshotById(current.tenantId(),current.appId(),selection.sourceRequestId()).orElseThrow();
        var profile = targets.publishedHistorical(current,request.profileVersionId());
        authorization.forHttpHistoricalTargets(current,selection.sourceRequestId(),List.of(profile));
        return load(current,selection,mode,"debug-http:session:"+current.sessionId(),true,List.of(),ProfileAccess.HTTP_HISTORY);
    }
    public void authorizeCaseHttp(SecurityContext current, FileParseVerifiedDebugSource frozen) {
        if (!new Scope(current.tenantId(),current.appId()).equals(frozen.scope())) throw changed("SCOPE");
        if (frozen.sourceProfiles().isEmpty()) throw changed("PROFILE");
        frozen.sourceProfiles().forEach(profile -> authorization.forHttpTargets(current,frozen.selection().sourceRequestId(),List.of(profile)));
    }
    /** Current source authority for immutable Revision metadata, without admitting an obsolete implementation. */
    public void authorizeCaseHistoricalHttp(SecurityContext current, FileParseVerifiedDebugSource frozen) {
        if (!new Scope(current.tenantId(),current.appId()).equals(frozen.scope())) throw changed("SCOPE");
        if (frozen.sourceProfiles().isEmpty()) throw changed("PROFILE");
        frozen.sourceProfiles().forEach(profile -> authorization.forHttpHistoricalTargets(current,frozen.selection().sourceRequestId(),List.of(profile)));
    }
    public FileParseVerifiedDebugSource revalidateCaseHistoricalHttp(SecurityContext current, FileParseVerifiedDebugSource frozen) {
        authorizeCaseHistoricalHttp(current,frozen);
        return revalidateHistoricalHttp(current,frozen,List.of(frozen.sourceProfiles().getFirst()));
    }
    /** Retention actions require current business authority, not executable historical Profile/content. */
    public void authorizeCaseLifecycleHttp(SecurityContext current, FileParseVerifiedDebugSource frozen) {
        if (!new Scope(current.tenantId(),current.appId()).equals(frozen.scope()) || frozen.sourceProfiles().isEmpty()) throw changed("SCOPE");
        frozen.sourceProfiles().forEach(profile -> authorization.forHttp(current,frozen.selection().sourceRequestId(),List.of(profile.businessHandlerCode())));
    }
    public FileParseVerifiedDebugSource revalidateCaseHttp(SecurityContext current, FileParseVerifiedDebugSource frozen) {
        authorizeCaseHttp(current,frozen);
        var fresh=prepareCaseHttp(current,frozen.selection(),frozen.mode()); requireSame(frozen,fresh); return fresh;
    }
    public void requireCaseMetadataFreshInTransaction(SecurityContext current, FileParseVerifiedDebugSource frozen) {
        authorizeCaseHttp(current,frozen);
        requireMetadataFreshInTransaction(current,frozen,List.of(frozen.sourceProfiles().getFirst()));
    }
    public FileParseVerifiedDebugSource prepareHttp(SecurityContext context, FileParseDebugSourceSelection selection,
            Mode mode, List<FileParseDebugTarget> frozenTargets) {
        authorization.forHttpTargets(context, selection.sourceRequestId(), frozenTargets);
        return load(context, selection, mode, "debug-http:session:" + context.sessionId(), true);
    }
    public FileParseVerifiedDebugSource revalidateHttp(SecurityContext context, FileParseVerifiedDebugSource frozen,
            List<FileParseDebugTarget> frozenTargets) {
        var fresh = prepareHttp(context, frozen.selection(), frozen.mode(), frozenTargets);
        requireSame(frozen, fresh);
        return fresh;
    }
    /** Rebuilds the exact native source/File closure before accepting immutable historical evidence. */
    public FileParseVerifiedDebugSource revalidateHistoricalHttp(SecurityContext context, FileParseVerifiedDebugSource frozen,
            List<FileParseDebugTarget> frozenTargets) {
        if (!new Scope(context.tenantId(),context.appId()).equals(frozen.scope())) throw changed("SCOPE");
        authorization.forHttpHistoricalTargets(context,frozen.selection().sourceRequestId(),frozenTargets);
        var fresh = load(context,frozen.selection(),frozen.mode(),"debug-http:session:"+context.sessionId(),true,List.of(),ProfileAccess.HTTP_HISTORY);
        requireSame(frozen,fresh);
        return fresh;
    }
    public FileParseVerifiedDebugSource revalidateExecution(Scope scope, Long currentDebugRequester, String executionReference,
            FileParseVerifiedDebugSource frozen, List<FileParseDebugTarget> frozenTargets) {
        return revalidateExecution(scope,currentDebugRequester,executionReference,frozen,frozenTargets,true);
    }
    /** Admission metadata only: source native File state/bindings and frozen media, without downloading any body. */
    public FileParseVerifiedDebugSource revalidateExecutionMetadata(Scope scope, Long currentDebugRequester, String executionReference,
            FileParseVerifiedDebugSource frozen, List<FileParseDebugTarget> frozenTargets) {
        return revalidateExecution(scope,currentDebugRequester,executionReference,frozen,frozenTargets,false);
    }
    private FileParseVerifiedDebugSource revalidateExecution(Scope scope, Long currentDebugRequester, String executionReference,
            FileParseVerifiedDebugSource frozen, List<FileParseDebugTarget> frozenTargets, boolean readBytes) {
        if (!scope.equals(frozen.scope())) throw changed("SCOPE");
        var context = authorization.forExecutionTargets(scope, currentDebugRequester, executionReference,
                frozen.selection().sourceRequestId(), frozenTargets);
        var fresh = load(context,frozen.selection(),frozen.mode(),executionReference,readBytes,readBytes?List.of():frozen.media(),ProfileAccess.EXECUTION);
        requireSame(frozen, fresh);
        return fresh;
    }
    public FileParseArtifactContent readHttp(SecurityContext current, FileParseVerifiedDebugSource frozen,
            List<FileParseDebugTarget> frozenTargets, Long artifactId) {
        authorization.forHttpTargets(current,frozen.selection().sourceRequestId(),frozenTargets);
        String origin = "debug-http:session:" + current.sessionId();
        var verified = load(current,frozen.selection(),frozen.mode(),origin,false,frozen.media());
        requireSame(frozen,verified);
        return readOne(current,verified,artifactId,origin);
    }
    public FileParseArtifactContent readHistoricalHttp(SecurityContext current, FileParseVerifiedDebugSource frozen,
            List<FileParseDebugTarget> frozenTargets, Long artifactId) {
        if (!new Scope(current.tenantId(),current.appId()).equals(frozen.scope())) throw changed("SCOPE");
        authorization.forHttpHistoricalTargets(current,frozen.selection().sourceRequestId(),frozenTargets);
        String origin = "debug-http:session:" + current.sessionId();
        var verified = load(current,frozen.selection(),frozen.mode(),origin,false,frozen.media(),ProfileAccess.HTTP_HISTORY);
        requireSame(frozen,verified);
        return readOne(current,verified,artifactId,origin);
    }
    /** Independent diagnostic authorization: persisted failed association, real source closure, and native File checks. */
    public FileParseVerifiedDebugSource prepareDiagnosticHttp(SecurityContext current,FileParseDebugSourceSelection selection,Long evidenceId) {
        return prepareDiagnosticHttp(current,selection,evidenceId,ProfileAccess.HTTP_ADMISSION);
    }
    public FileParseVerifiedDebugSource prepareDiagnosticHistoricalHttp(SecurityContext current,FileParseDebugSourceSelection selection,Long evidenceId) {
        return prepareDiagnosticHttp(current,selection,evidenceId,ProfileAccess.HTTP_HISTORY);
    }
    private FileParseVerifiedDebugSource prepareDiagnosticHttp(SecurityContext current,FileParseDebugSourceSelection selection,Long evidenceId,ProfileAccess access) {
        var scope=new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(current.tenantId(),current.appId(),selection.sourceRequestId());
        var fact=units.failedDiagnostic(scope,evidenceId).orElseThrow(() -> changed("DIAGNOSTIC_OWNER"));
        if(selection.roots().size()!=1 || !fact.rootUnitCode().equals(selection.roots().getFirst().rootCode())
                || !selection.roots().getFirst().replayArtifactIds().isEmpty()) throw changed("DIAGNOSTIC_SELECTION");
        var request=requests.findSnapshotById(current.tenantId(),current.appId(),selection.sourceRequestId()).orElseThrow();
        var profile = access == ProfileAccess.HTTP_HISTORY ? targets.publishedHistorical(current,request.profileVersionId())
                : targets.published(current,request.profileVersionId());
        if (access == ProfileAccess.HTTP_HISTORY) authorization.forHttpHistoricalTargets(current,selection.sourceRequestId(),List.of(profile));
        else authorization.forHttpTargets(current,selection.sourceRequestId(),List.of(profile));
        return load(current,selection,Mode.PARSE_COMPARE,"diagnostic-http:session:"+current.sessionId(),true,List.of(),access,fact);
    }
    public FileParseArtifactContent readDiagnosticHttp(SecurityContext current,FileParseVerifiedDebugSource frozen,Long evidenceId,Long artifactId) {
        return readDiagnosticHttp(current,frozen,evidenceId,artifactId,ProfileAccess.HTTP_ADMISSION);
    }
    public FileParseArtifactContent readDiagnosticHistoricalHttp(SecurityContext current,FileParseVerifiedDebugSource frozen,Long evidenceId,Long artifactId) {
        return readDiagnosticHttp(current,frozen,evidenceId,artifactId,ProfileAccess.HTTP_HISTORY);
    }
    private FileParseArtifactContent readDiagnosticHttp(SecurityContext current,FileParseVerifiedDebugSource frozen,Long evidenceId,Long artifactId,ProfileAccess access) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("diagnostic reads must occur outside database transactions");
        var fresh=prepareDiagnosticHttp(current,frozen.selection(),evidenceId,access); requireSame(frozen,fresh);
        var scope=new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(current.tenantId(),current.appId(),frozen.selection().sourceRequestId());
        var fact=units.failedDiagnostic(scope,evidenceId).orElseThrow(() -> changed("DIAGNOSTIC_OWNER"));
        String digest=artifactId.equals(evidenceId)?fact.evidenceDigest():artifactId.equals(fact.rawArtifactId())?fact.rawDigest():null;
        if (digest==null) throw changed("DIAGNOSTIC_REFERENCE");
        var artifact=artifacts.findByRequestId(scope.tenantId(),scope.sourceAppId(),scope.requestId()).stream().filter(value -> value.artifactId().equals(artifactId)).findFirst().orElseThrow(() -> changed("DIAGNOSTIC_ARTIFACT"));
        if (!digest.equals(artifact.checksumSha256()) || !(artifactId.equals(fact.rawArtifactId())?fact.rawStageReceiptId():fact.stageReceiptId()).equals(artifact.stageReceiptId())
                || !fact.sourceArtifactId().toString().equals(artifact.safeSummary().get("sourceArtifactId"))) throw changed("DIAGNOSTIC_ARTIFACT");
        var bytes=content.read(new FileParseDebugSourceContentPort.Read(fresh.scope(),current.actor().actorId(),"diagnostic-http:session:"+current.sessionId(),artifact));
        verifyContent(artifact,bytes); return bytes;
    }

    public FileParseArtifactContent readExecution(Scope scope, Long currentDebugRequester, String executionReference,
            FileParseVerifiedDebugSource frozen, List<FileParseDebugTarget> frozenTargets, Long artifactId) {
        if (!scope.equals(frozen.scope())) throw changed("SCOPE");
        var current = authorization.forExecutionTargets(scope,currentDebugRequester,executionReference,frozen.selection().sourceRequestId(),frozenTargets);
        var verified = load(current,frozen.selection(),frozen.mode(),executionReference,false,frozen.media(),ProfileAccess.EXECUTION);
        requireSame(frozen,verified);
        return readOne(current,verified,artifactId,executionReference);
    }
    private FileParseArtifactContent readOne(SecurityContext current, FileParseVerifiedDebugSource frozen, Long artifactId, String origin) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("source downloads must occur outside database transactions");
        var artifact = frozen.artifacts().stream().filter(value -> value.artifactId().equals(artifactId)).findFirst().orElseThrow(() -> changed("ARTIFACT"));
        var bytes = content.read(new FileParseDebugSourceContentPort.Read(frozen.scope(),current.actor().actorId(),origin,artifact));
        verifyContent(artifact,bytes);
        return bytes;
    }
    /** Caller locks source request -> owner -> actual files before invoking this metadata-only check. */
    public void requireMetadataFreshInTransaction(SecurityContext current, FileParseVerifiedDebugSource frozen,
            List<FileParseDebugTarget> frozenTargets) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("source freshness requires caller transaction");
        requests.findSnapshotByIdForUpdate(current.tenantId(),current.appId(),frozen.selection().sourceRequestId()).orElseThrow(() -> changed("REQUEST"));
        authorization.forHttpTargets(current, frozen.selection().sourceRequestId(), frozenTargets);
        requireSame(frozen, load(current, frozen.selection(), frozen.mode(), "debug-http:session:" + current.sessionId(), false,frozen.media()));
    }
    public void requireMetadataFreshExecutionInTransaction(Scope scope, Long currentDebugRequester, String executionReference,
            FileParseVerifiedDebugSource frozen, List<FileParseDebugTarget> frozenTargets) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("source freshness requires an existing transaction");
        if (!scope.equals(frozen.scope())) throw changed("SCOPE");
        requests.findSnapshotByIdForUpdate(scope.tenantId(),scope.sourceAppId(),frozen.selection().sourceRequestId()).orElseThrow(() -> changed("REQUEST"));
        var current = authorization.forExecutionTargets(scope,currentDebugRequester,executionReference,frozen.selection().sourceRequestId(),frozenTargets);
        requireSame(frozen,load(current,frozen.selection(),frozen.mode(),executionReference,false,frozen.media(),ProfileAccess.EXECUTION));
    }
    private FileParseVerifiedDebugSource load(SecurityContext context, FileParseDebugSourceSelection selection, Mode mode,
            String executionReference, boolean readBytes) {
        return load(context,selection,mode,executionReference,readBytes,List.of());
    }
    private FileParseVerifiedDebugSource load(SecurityContext context, FileParseDebugSourceSelection selection, Mode mode,
            String executionReference, boolean readBytes, List<FileParseVerifiedDebugSource.Media> frozenMedia) {
        return load(context,selection,mode,executionReference,readBytes,frozenMedia,ProfileAccess.HTTP_ADMISSION);
    }
    private FileParseVerifiedDebugSource load(SecurityContext context, FileParseDebugSourceSelection selection, Mode mode,
            String executionReference, boolean readBytes, List<FileParseVerifiedDebugSource.Media> frozenMedia, ProfileAccess access) {
        return load(context,selection,mode,executionReference,readBytes,frozenMedia,access,null);
    }
    private FileParseVerifiedDebugSource load(SecurityContext context, FileParseDebugSourceSelection selection, Mode mode,
            String executionReference, boolean readBytes, List<FileParseVerifiedDebugSource.Media> frozenMedia, ProfileAccess access,
            io.saasforge.fileparsing.core.flow.FileParseFailedDiagnosticEvidence diagnostic) {
        return load(context,selection,mode,executionReference,readBytes,frozenMedia,access,diagnostic,null);
    }
    private FileParseVerifiedDebugSource load(SecurityContext context, FileParseDebugSourceSelection selection, Mode mode,
            String executionReference, boolean readBytes, List<FileParseVerifiedDebugSource.Media> frozenMedia, ProfileAccess access,
            io.saasforge.fileparsing.core.flow.FileParseFailedDiagnosticEvidence diagnostic,FileParseReceiptDiagnosticQualifier.Qualified receiptDiagnostic) {
        if (readBytes && TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("source downloads must occur outside database transactions");
        if (mode == Mode.RULE_REPLAY && selection.roots().stream().anyMatch(root -> root.replayArtifactIds().isEmpty()))
            throw changed("REPLAY_INPUT_MISSING");
        var scope = new Scope(context.tenantId(), context.appId());
        var request = requests.findSnapshotById(scope.tenantId(), scope.sourceAppId(), selection.sourceRequestId()).orElseThrow(() -> changed("REQUEST"));
        if (!scope.tenantId().equals(request.tenantId()) || !scope.sourceAppId().equals(request.sourceAppId())
                || !selection.sourceRequestId().equals(request.requestId())) throw changed("SCOPE");
        java.util.function.Function<Long,FileParseDebugTarget> profileResolver = id -> access == ProfileAccess.HTTP_HISTORY
                ? targets.publishedHistorical(context,id) : targets.published(context,id);
        var profile = profileResolver.apply(request.profileVersionId());
        if (!profile.profileId().equals(request.profileId()) || !profile.businessHandlerCode().equals(request.businessHandlerCode())) throw changed("PROFILE");
        var metadata = artifacts.findByRequestId(scope.tenantId(), scope.sourceAppId(), request.requestId());
        var inputItems = inputs.findByRequestId(scope.tenantId(), scope.sourceAppId(), request.requestId());
        var media = new java.util.TreeMap<Long,FileParseVerifiedDebugSource.Media>();
        var closure = new FileParseDebugSourceClosure(request, metadata, inputItems, groups, relations, receipts, units, preprocess,
                artifacts, planner, profileResolver, aiEvidence, media::get, sourceProfile -> {
                    switch (access) {
                        case HTTP_ADMISSION -> authorization.forHttpTargets(context,selection.sourceRequestId(),List.of(sourceProfile));
                        case HTTP_HISTORY -> authorization.forHttpHistoricalTargets(context,selection.sourceRequestId(),List.of(sourceProfile));
                        case EXECUTION -> authorization.forExecutionTargets(scope,context.actor().actorId(),executionReference,selection.sourceRequestId(),List.of(sourceProfile));
                    }
                }, artifact -> {
                    var command = new FileParseDebugSourceContentPort.Read(scope, context.actor().actorId(), executionReference, artifact);
                    if (readBytes) {
                        var bytes = content.read(command);
                        media.put(artifact.artifactId(),verifyContent(artifact, bytes));
                        return bytes;
                    }
                    content.requireAvailable(command);
                    var fact = frozenMedia.stream().filter(value -> value.artifactId().equals(artifact.artifactId())).findFirst().orElseThrow(() -> changed("MEDIA"));
                    if (!fact.checksumSha256().equals(artifact.checksumSha256()) || !fact.contentType().equals(artifact.contentType())) throw changed("MEDIA");
                    media.put(artifact.artifactId(),fact);
                    return null;
                });
        if (diagnostic!=null) closure.diagnosticScope(diagnostic);
        closure.select(selection);
        if (diagnostic!=null) closure.diagnosticInput(diagnostic);
        if (receiptDiagnostic!=null) closure.receiptDiagnosticInput(receiptDiagnostic);
        var pins = closure.dependencies();
        var manifest = mapper.valueToTree(Map.of("version",1,"scope",scope,"selection",selection,"mode",mode,
                "request",Map.of("id",request.requestId(),"profileId",request.profileId(),"profileVersionId",request.profileVersionId(),
                        "handler",request.businessHandlerCode(),"bizType",request.bizType(),"bizId",request.bizId(),"inputDigest",request.inputDigest()),
                "dependencies",pins,"roots",closure.roots(),"preprocess",closure.preprocess(),"media",List.copyOf(media.values())));
        return new FileParseVerifiedDebugSource(scope,selection,mode,receiptDiagnostic!=null ? "STAGE_DIAGNOSTIC_ONLY" : diagnostic!=null ? "FAILED_ATTEMPT_DIAGNOSTIC_ONLY" : closure.partial() ? "PARTIAL_DEBUG" : "COMPLETE_SELECTED_ROOTS","ORIGINAL_REQUEST_TECHNICAL_RETENTION",
                closure.artifacts(),closure.profiles(),closure.roots(),closure.preprocess(),List.copyOf(media.values()),pins,manifest,CanonicalJson.sha256Hex(manifest));
    }
    private FileParseVerifiedDebugSource.Media verifyContent(FileParseArtifact artifact, FileParseArtifactContent value) {
        return FileParseDebugSourceBytes.verify(artifact,value);
    }
    private static void requireSame(FileParseVerifiedDebugSource before, FileParseVerifiedDebugSource after) {
        if (!before.scope().equals(after.scope()) || !before.sourceDigest().equals(after.sourceDigest())) throw changed("FROZEN_FACTS");
    }
    static IllegalArgumentException changed(String kind) { return new IllegalArgumentException("FILE_PARSE_DEBUG_SOURCE_" + kind); }
}

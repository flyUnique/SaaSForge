package io.saasforge.fileparsing.application.debug;

import io.saasforge.file.application.InternalFileProcessingUrl;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan.CallSelection;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.OwnerType;
import io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.FileParseDebugFilePort;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/** Owns technical files through the existing durable native File staging/publication protocol. */
public final class FileParseDebugTechnicalFiles {
    private static final JsonMapper JSON=io.saasforge.common.json.JsonContractSupport.strictMapper();
    private final FileParseDebugRepository repository;
    private final FileParseDebugExecutionOwner owners;
    private final FileParseDebugOutputService outputs;
    private final FileParseDebugSourceService sources;
    private final FileParseDebugAuthorization authorization;
    private final FileParseDebugFilePort references;
    private final FileParseDebugOutputFilePort files;
    private final TransactionTemplate transactions;
    private final Clock clock;
    public FileParseDebugTechnicalFiles(FileParseDebugRepository repository,FileParseDebugExecutionOwner owners,
            FileParseDebugOutputService outputs,FileParseDebugSourceService sources,FileParseDebugAuthorization authorization,
            FileParseDebugFilePort references,FileParseDebugOutputFilePort files,TransactionTemplate transactions,Clock clock) {
        this.repository=repository; this.owners=owners; this.outputs=outputs; this.sources=sources; this.authorization=authorization;
        this.references=references; this.files=files; this.transactions=transactions; this.clock=clock;
    }
    /** Commit before the supplier dispatch, after capacity admission. Never re-key for a new native attempt. */
    public io.saasforge.fileparsing.core.debug.FileParseDebugOcrCall beginOcrCall(FileParseDebugExecution execution,CallSelection call,FileParseArtifact source,String inputDigest) {
        outside(); requireCall(execution,call,source);
        var material=outputs.material(owners.requireActive(execution),execution.runCaseId());
        return transactions.execute(status -> {
            lock(material,execution); requireCall(execution,call,source);
            var intent=new io.saasforge.fileparsing.core.debug.FileParseDebugOcrCall(MybatisPlusIdGenerator.nextId(),execution.scope(),execution.runId(),execution.runCaseId(),execution.asyncJobId(),
                    execution.generation(),execution.attempt(),execution.jobAttempt(),key(call,source,inputDigest,Role.OCR_RAW),execution.executionReference(),clock.instant());
            if(!repository.beginOcrCall(intent)) {
                rejectOcrOutcome(repository.ocrCallOutcome(intent.scope(),intent.runId(),intent.runCaseId(),intent.logicalKey()).orElseThrow());
            }
            return intent;
        });
    }
    /** Fail a persisted unresolved/completed call before admitting capacity; it is never a resource wait. */
    public void requireOcrCallable(FileParseDebugExecution execution,CallSelection call,FileParseArtifact source,String inputDigest) {
        outside(); requireCall(execution,call,source);
        repository.ocrCallOutcome(execution.scope(),execution.runId(),execution.runCaseId(),key(call,source,inputDigest,Role.OCR_RAW)).ifPresent(FileParseDebugTechnicalFiles::rejectOcrOutcome);
    }
    private static void rejectOcrOutcome(io.saasforge.fileparsing.core.debug.FileParseDebugOcrCall.Outcome outcome) {
        String code=switch(outcome) {
            case UNKNOWN -> "DEBUG_OCR_OUTCOME_UNKNOWN";
            case FAILED -> "DEBUG_OCR_FAILED";
            case RETURNED, SUCCEEDED -> "DEBUG_OCR_RESULT_UNAVAILABLE";
        };
        throw new io.saasforge.fileparsing.core.stage.FileParseStageExecutionException(code,false);
    }
    public void acknowledgeOcrCall(io.saasforge.fileparsing.core.debug.FileParseDebugOcrCall call,io.saasforge.fileparsing.core.debug.FileParseDebugOcrCall.Outcome outcome) {
        outside(); transactions.executeWithoutResult(status -> repository.acknowledgeOcrCall(call,outcome,clock.instant()));
    }
    public static String key(CallSelection call,FileParseArtifact source,String inputDigest,Role role) {
        return CanonicalJson.sha256Hex(JSON.valueToTree(Map.of("selection",call,"sourceArtifactId",source.artifactId(),
                "sourceDigest",source.checksumSha256(),"inputDigest",inputDigest,"role",role)));
    }
    public FileParseDebugTechnicalFile find(FileParseDebugExecution execution,CallSelection call,FileParseArtifact source,String inputDigest,Role role) {
        requireCall(execution,call,source);
        String key=key(call,source,inputDigest,role);
        var found=repository.technicalFiles(execution.scope(),execution.runId(),execution.runCaseId()).stream().filter(v -> v.logicalKey().equals(key)).findFirst().orElse(null);
        if(found!=null && (!found.planDigest().equals(call.side().planDigest()) || !found.callDigest().equals(call.callDigest())
                || !found.rootCode().equals(call.rootCode()) || !found.location().equals(call.location()) || found.side()!=call.side().side()
                || !found.sourceArtifactId().equals(source.artifactId()) || !found.sourceDigest().equals(source.checksumSha256())
                || !found.inputDigest().equals(inputDigest) || found.role()!=role
                || !repository.pinnedDependencies(execution.scope(),OwnerType.RUN,execution.runId()).containsAll(found.dependencies()))) throw invalid();
        return found;
    }
    public FileParseDebugTechnicalFile save(FileParseDebugExecution execution,CallSelection call,FileParseArtifact source,String inputDigest,
            Role role,FileParseDebugTechnicalFile parent,FileParseAffineGeometry geometry,byte[] bytes,int maximumBytes) {
        return save(execution,call,source,inputDigest,role,parent,geometry,bytes,maximumBytes,null,null);
    }
    public FileParseDebugTechnicalFile save(FileParseDebugExecution execution,CallSelection call,FileParseArtifact source,String inputDigest,
            Role role,FileParseDebugTechnicalFile parent,FileParseAffineGeometry geometry,byte[] bytes,int maximumBytes,Integer pageIndex,Long invocationId) {
        return save(execution,call,source,inputDigest,role,parent,geometry,bytes,maximumBytes,pageIndex,invocationId,null);
    }
    public FileParseDebugTechnicalFile savePreparedOcr(FileParseDebugExecution execution,CallSelection call,FileParseArtifact source,
            FileParseDebugPreparedFlowInput input,byte[] bytes,int maximumBytes) {
        input.require(execution,call,source);var parent=input.file();
        return save(execution,call,source,parent.digest(),Role.OCR_RAW,parent,parent.geometry(),bytes,maximumBytes,parent.pageIndex(),null,input);
    }
    public FileParseDebugTechnicalFile saveNativeOcr(FileParseDebugExecution execution, CallSelection call,
            FileParseArtifact source, String inputDigest, FileParseDebugTechnicalFile parent,
            FileParseDebugPreparedFlowInput prepared, byte[] bytes, int maximumBytes) {
        if (prepared != null) prepared.require(execution,call,source);
        return save(execution,call,source,inputDigest,Role.OCR_RAW,parent,parent==null?null:parent.geometry(),bytes,
                maximumBytes,parent==null?null:parent.pageIndex(),null,prepared,null,true);
    }

    /** An ordinary frozen recipe may derive another input from a proven Flow export, retaining its actual parent and coordinate anchor. */
    public FileParseDebugTechnicalFile savePreparedInput(FileParseDebugExecution execution,CallSelection call,FileParseArtifact source,
            FileParseDebugPreparedFlowInput input,Role role,FileParseAffineGeometry geometry,byte[] bytes,int maximumBytes,Integer pageIndex,
            io.saasforge.fileparsing.core.debug.FileParseDebugMedia media) {
        input.require(execution,call,source);var parent=input.file();
        if(!role.image() && role!=Role.INPUT_TEXT)throw invalid();
        media.requireCompatible(role,geometry);
        if(role.image()) {
            var frame=media.frame();
            if(parent.role().image()) {
                if(!frame.equals(parent.media().childFrame(parent.fileId())))throw invalid();
            } else if(parent.role()!=Role.INPUT_PDF || frame.kind()!=io.saasforge.fileparsing.core.debug.FileParseDebugMedia.FrameKind.PDF_PAGE
                    || !java.util.Objects.equals(frame.pageIndex(),pageIndex))throw invalid();
            FileParseDebugSourceBytes.verifyDerivedImage(bytes,media.contentType(),geometry,100000000);
        }
        return save(execution,call,source,parent.digest(),role,parent,geometry,bytes,maximumBytes,pageIndex,null,input,media);
    }
    private FileParseDebugTechnicalFile save(FileParseDebugExecution execution,CallSelection call,FileParseArtifact source,String inputDigest,
            Role role,FileParseDebugTechnicalFile parent,FileParseAffineGeometry geometry,byte[] bytes,int maximumBytes,Integer pageIndex,Long invocationId,
            FileParseDebugPreparedFlowInput prepared) {
        return save(execution,call,source,inputDigest,role,parent,geometry,bytes,maximumBytes,pageIndex,invocationId,prepared,null);
    }
    private FileParseDebugTechnicalFile save(FileParseDebugExecution execution,CallSelection call,FileParseArtifact source,String inputDigest,
            Role role,FileParseDebugTechnicalFile parent,FileParseAffineGeometry geometry,byte[] bytes,int maximumBytes,Integer pageIndex,Long invocationId,
            FileParseDebugPreparedFlowInput prepared,io.saasforge.fileparsing.core.debug.FileParseDebugMedia media) {
        return save(execution,call,source,inputDigest,role,parent,geometry,bytes,maximumBytes,pageIndex,invocationId,prepared,media,false);
    }
    private FileParseDebugTechnicalFile save(FileParseDebugExecution execution,CallSelection call,FileParseArtifact source,String inputDigest,
            Role role,FileParseDebugTechnicalFile parent,FileParseAffineGeometry geometry,byte[] bytes,int maximumBytes,Integer pageIndex,Long invocationId,
            FileParseDebugPreparedFlowInput prepared,io.saasforge.fileparsing.core.debug.FileParseDebugMedia media,boolean nativeOcr) {
        outside(); requireCall(execution,call,source);
        if(prepared!=null)prepared.require(execution,call,source);
        var material=outputs.material(owners.requireActive(execution),execution.runCaseId());
        var current=authorization.forExecutionTargets(execution.scope(),material.run().requestedBy(),execution.executionReference(),source.requestId(),material.targets());
        sources.revalidateExecution(execution.scope(),material.run().requestedBy(),execution.executionReference(),material.source(),material.targets());
        var system=SecurityContext.systemExecution(current.tenantContext(),current.appContext(),current.traceId(),execution.executionReference()+":"+role);
        var staged=transactions.execute(status -> {
            lock(material,execution); requireCall(execution,call,source);
            return nativeOcr ? files.reserveOcrResult(system,execution.runId(),execution.runCaseId(),bytes,maximumBytes,
                    key(call,source,inputDigest,Role.OCR_RAW)) : files.reserve(system,execution.runId(),execution.runCaseId(),role,bytes,maximumBytes);
        });
        try {
            if (nativeOcr) files.uploadOcrResult(staged,bytes);
            else files.upload(staged,bytes);
            return transactions.execute(status -> {
                lock(material,execution);
                var codes=new ArrayList<String>(); material.source().artifacts().forEach(v -> codes.add(v.fileCode()));
                codes.add(material.revision().expectedFileCode()); codes.add(staged.fileCode());
                if(parent!=null) codes.add(parent.fileCode());
                references.lockForRelease(current,codes);
                var sourcePins=references.lockReferences(current,List.of(material.source()),List.of(material.revision()));
                sources.requireMetadataFreshExecutionInTransaction(execution.scope(),material.run().requestedBy(),execution.executionReference(),material.source(),material.targets());
                requireCall(execution,call,source);
                if(!repository.pinnedDependencies(execution.scope(),OwnerType.RUN,execution.runId()).containsAll(sourcePins)) throw invalid();
                if(parent!=null) {
                    if(prepared!=null) {prepared.require(execution,call,source);if(!prepared.file().equals(parent))throw invalid();}
                    if(!repository.technicalFiles(execution.scope(),execution.runId(),execution.runCaseId()).contains(parent)
                            || !(parent.role().image() || (prepared==null?parent.role()==Role.INPUT_TEXT:parent.role().nativeContent() || parent.role()==Role.INPUT_PDF)) || prepared==null && !parent.callDigest().equals(call.callDigest()) || !parent.planDigest().equals(call.side().planDigest())
                            || !parent.rootCode().equals(call.rootCode()) || !parent.sourceArtifactId().equals(source.artifactId()) || !parent.digest().equals(inputDigest)) throw invalid();
                    files.lockTechnical(current,parent);
                }
                if(find(execution,call,source,inputDigest,role)!=null) throw new IllegalStateException("DEBUG_TECHNICAL_DUPLICATE_PUBLICATION");
                var value=new FileParseDebugTechnicalFile(MybatisPlusIdGenerator.nextId(),execution.scope(),execution.runId(),execution.runCaseId(),
                        call.side().side(),call.side().planDigest(),call.rootCode(),call.location(),call.callDigest(),key(call,source,inputDigest,role),
                        source.requestId(),source.artifactId(),source.checksumSha256(),inputDigest,role,parent==null?null:parent.id(),
                        staged.fileId(),staged.fileCode(),staged.digest(),staged.sizeBytes(),geometry,execution.executionReference(),clock.instant(),pageIndex,invocationId,null,media);
                files.complete(List.of(staged),source.requestId());
                var pins=value.dependencies();
                repository.insertTechnicalFile(value);
                if(role==Role.OCR_RAW) repository.completeOcrCall(value,clock.instant());
                repository.bindPins(execution.scope(),OwnerType.RUN,execution.runId(),material.run().frozenDigest(),pins,null,execution.executionReference(),clock.instant());
                return value;
            });
        } catch(RuntimeException failure) {
            if (!nativeOcr) {
                try { files.discard(staged); } catch(RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            }
            throw failure;
        }
    }
    public byte[] read(FileParseDebugExecution execution,CallSelection call,FileParseArtifact source,FileParseDebugTechnicalFile value,int maximumBytes) {
        outside();
        if(!value.equals(find(execution,call,source,value.inputDigest(),value.role()))) throw invalid();
        return files.read(current(execution),value.runId(),value.runCaseId(),value.role(),value.fileCode(),value.digest(),maximumBytes);
    }
    public byte[] readPrepared(FileParseDebugExecution execution,CallSelection call,FileParseArtifact source,FileParseDebugPreparedFlowInput input,int maximumBytes) {
        outside();requireCall(execution,call,source);input.require(execution,call,source);var value=input.file();
        var body=files.read(current(execution),value.runId(),value.runCaseId(),value.role(),value.fileCode(),value.digest(),maximumBytes);
        if(body==null || body.length!=value.sizeBytes() || body.length>maximumBytes || !io.saasforge.common.crypto.Sha256Digests.bytes(body).equals(value.digest()))throw invalid();
        requireCall(execution,call,source);input.require(execution,call,source);return body;
    }
    public java.net.URI urlPrepared(FileParseDebugExecution execution, CallSelection call, FileParseArtifact source,
            FileParseDebugPreparedFlowInput input) {
        return accessPrepared(execution, call, source, input).url();
    }
    public java.net.URI url(FileParseDebugExecution execution, CallSelection call, FileParseArtifact source,
            FileParseDebugTechnicalFile input) {
        return access(execution, call, source, input).url();
    }
    public InternalFileProcessingUrl accessPrepared(FileParseDebugExecution execution,CallSelection call,FileParseArtifact source,FileParseDebugPreparedFlowInput input) {
        outside();requireCall(execution,call,source);input.require(execution,call,source);var value=input.file();var actor=current(execution);
        var system=SecurityContext.systemExecution(actor.tenantContext(),actor.appContext(),actor.traceId(),execution.executionReference());
        var result=files.processingAccess(system,value.runId(),value.runCaseId(),value.role(),value.fileCode());
        requireCall(execution,call,source);input.require(execution,call,source);return result;
    }
    public InternalFileProcessingUrl access(FileParseDebugExecution execution,CallSelection call,FileParseArtifact source,FileParseDebugTechnicalFile input) {
        outside(); requireCall(execution,call,source);
        if(input!=null && !input.equals(find(execution,call,source,input.inputDigest(),input.role()))) throw invalid();
        var actor=current(execution);
        var system=SecurityContext.systemExecution(actor.tenantContext(),actor.appContext(),actor.traceId(),execution.executionReference());
        return input==null ? files.sourceProcessingAccess(system,source) : files.processingAccess(system,input.runId(),input.runCaseId(),input.role(),input.fileCode());
    }
    private SecurityContext current(FileParseDebugExecution execution) {
        var material=outputs.material(owners.requireActive(execution),execution.runCaseId());
        return authorization.forExecutionTargets(execution.scope(),material.run().requestedBy(),execution.executionReference(),material.revision().sourceRequestId(),material.targets());
    }
    private void lock(FileParseDebugOutputService.Material material,FileParseDebugExecution execution) {
        repository.lockSourceRequests(execution.scope(),material.source().pinDependencies().stream().map(v -> v.sourceRequestId()).toList());
        repository.lockCase(execution.scope(),material.revision().caseId()).orElseThrow();
        owners.lockActive(execution);
    }
    private void requireCall(FileParseDebugExecution execution,CallSelection selected,FileParseArtifact source) {
        var plan=owners.requireProvider(execution,selected.side()).plan();
        var call=io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan.parse(plan).require(selected);
        if(!call.inputArtifactIds().contains(source.artifactId())
                || !source.requestId().equals(plan.sourceRequestId()) || !source.tenantId().equals(execution.scope().tenantId())
                || !source.sourceAppId().equals(execution.scope().sourceAppId())) throw invalid();
        var accepted=owners.requireCompare(execution,selected.side());
        var frozen=accepted.source().artifacts().stream().filter(value -> value.artifactId().equals(source.artifactId())).findFirst().orElseThrow(FileParseDebugTechnicalFiles::invalid);
        // Compare every artifact fact using the same canonical JSON value semantics as source proofs.
        // Generic safeSummary numbers may be Integer/Long in native reads and BigInteger in frozen reads.
        if(!CanonicalJson.toCanonicalString(JSON.valueToTree(frozen)).equals(CanonicalJson.toCanonicalString(JSON.valueToTree(source)))) throw invalid();
        if(call.routes().size()>1) throw invalid();
        if(!call.routes().isEmpty()) owners.requireSourceCall(execution,selected,source.requestId(),call.inputArtifactIds(),call.routes().getFirst());
    }
    private static void outside() { if(TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("DEBUG_TECHNICAL_IO_IN_TRANSACTION"); }
    private static IllegalStateException invalid() { return new IllegalStateException("DEBUG_TECHNICAL_MEMBERSHIP_INVALID"); }
}

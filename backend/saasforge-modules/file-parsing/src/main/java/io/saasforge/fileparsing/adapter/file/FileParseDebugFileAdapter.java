package io.saasforge.fileparsing.adapter.file;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.file.application.InternalFileProcessingUrl;
import io.saasforge.file.application.DescribeInternalFileCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalFileReference;
import io.saasforge.file.application.ReadOwnedFileContentCommand;
import io.saasforge.file.application.ReserveFileUploadCommand;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Revision;
import io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource;
import io.saasforge.fileparsing.port.FileParseDebugFilePort;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.io.IOException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Uses native pending-upload/discard state, exact File locks and bounded verified streams. */
public final class FileParseDebugFileAdapter implements FileParseDebugFilePort, FileParseDebugOutputFilePort {
    public static final String GOLDEN_BINDING = "FILE_PARSE_DEBUG_GOLDEN";
    private final FileApplicationService files;
    private final io.saasforge.fileparsing.application.debug.FileParseDebugStagingService staging;
    public FileParseDebugFileAdapter(FileApplicationService files, TransactionTemplate transactions, Clock clock, io.saasforge.fileparsing.application.debug.FileParseDebugStagingService staging) {
        this.staging=Objects.requireNonNull(staging); this.files = Objects.requireNonNull(files); Objects.requireNonNull(transactions); Objects.requireNonNull(clock);
    }
    @Override public FileParseDebugFilePort.Staged reserveExpected(SecurityContext actor, Long caseId, Long revisionId, List<Long> sourceRequestIds, byte[] bytes, int maximumBytes) {
        requireBytes(bytes, maximumBytes);
        var execution = execution(actor,caseId,revisionId);
        var asset = files.reserveInternalDirectUpload(new ReserveFileUploadCommand(execution,"golden-"+revisionId+".json","application/json",
                (long)bytes.length,Sha256Digests.bytes(bytes),"file-parse-debug-golden",binding(caseId,revisionId),FileVisibility.INTERNAL,
                FileSensitivityLevel.RESTRICTED,"debug-golden:"+actor.appId()+":"+actor.tenantId()+":"+revisionId));
        staging.reserveExpected(actor,execution,caseId,revisionId,sourceRequestIds,asset);
        return new FileParseDebugFilePort.Staged(caseId,revisionId,asset.fileId(),asset.fileCode(),asset.checksumSha256(),asset.sizeBytes());
    }
    @Override public void uploadExpected(SecurityContext actor, FileParseDebugFilePort.Staged staged, byte[] bytes) {
        requireBytes(bytes,(int)FileParseDebugRecords.MAXIMUM_OUTPUT_BYTES);
        var execution=execution(actor,staged.caseId(),staged.revisionId());
        staging.upload(execution,staged.fileCode(),() -> files.writeReservedInternalUpload(execution,staged.fileCode(),binding(staged.caseId(),staged.revisionId()),bytes));
    }
    @Override public void lockAndComplete(SecurityContext actor, FileParseVerifiedDebugSource source, FileParseDebugFilePort.Staged expected) {
        record Lock(Long id, Runnable acquire) { }
        var locks = new ArrayList<Lock>();
        for (var artifact : source.artifacts()) {
            var asset = files.getByCode(actor,artifact.fileCode());
            locks.add(new Lock(asset.fileId(),() -> {
                var descriptor = files.lockInternalFile(new DescribeInternalFileCommand(actor.tenantId(),InternalFileReference.fileCode(artifact.fileCode()),
                        new ExpectedFileBinding("FILE_PARSE_REQUEST",artifact.requestId().toString(),artifact.artifactRole().name()),actor.appContext()));
                if (!artifact.checksumSha256().equals(descriptor.checksumSha256()) || artifact.sizeBytes()!=descriptor.sizeBytes()
                        || !artifact.contentType().equals(descriptor.contentType())) throw new IllegalStateException("DEBUG_SOURCE_FILE_CHANGED");
            }));
        }
        locks.add(new Lock(expected.fileId(),() -> {
            var completed=files.completeReservedInternalUpload(execution(actor,expected.caseId(),expected.revisionId()),expected.fileCode(),binding(expected.caseId(),expected.revisionId()));
            if (!completed.fileId().equals(expected.fileId()) || !completed.checksumSha256().equals(expected.digest()) || completed.sizeBytes()!=expected.sizeBytes())
                throw new IllegalStateException("DEBUG_EXPECTED_FILE_CHANGED");
        }));
        locks.sort(Comparator.comparing(Lock::id)); locks.forEach(value -> value.acquire().run());
        staging.publish(execution(actor,expected.caseId(),expected.revisionId()),expected.fileCode());
    }
    @Override public List<FileParseDebugRecords.Dependency> lockReferences(SecurityContext actor,
            List<FileParseVerifiedDebugSource> sources, List<Revision> revisions) {
        record Reference(Long fileId, String code, String digest, long size, ExpectedFileBinding binding) { }
        var references=new ArrayList<Reference>();
        var pins=new ArrayList<FileParseDebugRecords.Dependency>();
        for (var source:sources) for (var artifact:source.artifacts()) {
            var asset=files.getByCode(actor,artifact.fileCode());
            references.add(new Reference(asset.fileId(),asset.fileCode(),artifact.checksumSha256(),artifact.sizeBytes(),
                    new ExpectedFileBinding("FILE_PARSE_REQUEST",artifact.requestId().toString(),artifact.artifactRole().name())));
        }
        for (var revision:revisions) {
            var asset=files.getByCode(actor,revision.expectedFileCode());
            references.add(new Reference(asset.fileId(),asset.fileCode(),revision.expectedDigest(),asset.sizeBytes(),binding(revision.caseId(),revision.revisionId())));
            pins.add(new FileParseDebugRecords.Dependency(revision.sourceRequestId(),null,null,FileParseDebugRecords.DependencyKind.FILE,
                    asset.fileId(),revision.expectedDigest(),asset.fileCode(),null));
        }
        references.sort(Comparator.comparing(Reference::fileId).thenComparing(value -> value.binding().bizType())
                .thenComparing(value -> value.binding().bizId()).thenComparing(value -> value.binding().bizRole()));
        for (var reference:references) {
            var actual=files.lockInternalFile(new DescribeInternalFileCommand(actor.tenantId(),InternalFileReference.fileCode(reference.code()),reference.binding(),actor.appContext()));
            if (!reference.digest().equals(actual.checksumSha256()) || reference.size()!=actual.sizeBytes())
                throw new IllegalStateException("DEBUG_REFERENCE_FILE_CHANGED");
        }
        return List.copyOf(pins);
    }
    @Override public void lockForRelease(SecurityContext actor, List<String> fileCodes) { files.lockInternalReferencesForRelease(actor,fileCodes); }
    @Override public void discardExpected(SecurityContext actor, FileParseDebugFilePort.Staged staged) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("debug compensation runs after rollback");
        staging.discard(execution(actor,staged.caseId(),staged.revisionId()),staged.fileCode());
    }
    @Override public byte[] readExpected(SecurityContext actor, Revision revision, int maximumBytes) {
        requireLimit(maximumBytes);
        var command = new ReadOwnedFileContentCommand(actor,actor.tenantId(),revision.expectedFileCode(),FileAccessAction.DOWNLOAD,
                binding(revision.caseId(),revision.revisionId()),Set.of("application/json"));
        var descriptor = files.describeOwnedContentAccess(command);
        if (!revision.expectedDigest().equals(descriptor.checksumSha256())) throw new IllegalStateException("DEBUG_EXPECTED_DIGEST_CHANGED");
        try (var stream=files.openOwnedContentForAccessBounded(command,maximumBytes)) {
            byte[] bytes=stream.readNBytes(maximumBytes+1);
            requireBytes(bytes,maximumBytes);
            if (stream.read()!=-1 || !revision.expectedDigest().equals(Sha256Digests.bytes(bytes))) throw new IllegalStateException("DEBUG_EXPECTED_DIGEST_CHANGED");
            return bytes;
        } catch (IOException e) { throw new IllegalStateException("DEBUG_EXPECTED_READ_FAILED",e); }
    }
    @Override public FileParseDebugOutputFilePort.Staged reserve(SecurityContext execution, Long runId, Long runCaseId,
            Role role, byte[] bytes, int maximumBytes) {
        requireBytes(bytes,maximumBytes);
        var asset=files.reserveInternalDirectUpload(new ReserveFileUploadCommand(execution,
                "debug-"+runCaseId+"-"+role.name().toLowerCase(java.util.Locale.ROOT)+role.extension(),role.contentType(),
                (long)bytes.length,Sha256Digests.bytes(bytes),"file-parse-debug-result",resultBinding(runId,runCaseId,role),
                FileVisibility.INTERNAL,FileSensitivityLevel.RESTRICTED,"debug-result:"+java.util.UUID.randomUUID()));
        staging.reserveOutput(execution,runId,runCaseId,io.saasforge.fileparsing.core.debug.FileParseDebugStaging.Role.valueOf(role.name()),asset);
        return new FileParseDebugOutputFilePort.Staged(execution,runId,runCaseId,role,asset.fileId(),asset.fileCode(),asset.checksumSha256(),asset.sizeBytes());
    }
    @Override public FileParseDebugOutputFilePort.Staged reserveOcrResult(SecurityContext execution, Long runId,
            Long runCaseId, byte[] bytes, int maximumBytes, String logicalKey) {
        requireBytes(bytes, maximumBytes);
        if (logicalKey == null || !logicalKey.matches("[a-f0-9]{64}")) throw new IllegalArgumentException("DEBUG_OCR_FILE_IDENTITY_REQUIRED");
        var asset = files.reserveInternalDirectUpload(new ReserveFileUploadCommand(execution,
                "debug-" + runCaseId + "-ocr_raw.json", Role.OCR_RAW.contentType(), (long) bytes.length,
                Sha256Digests.bytes(bytes), "file-parse-debug-result", resultBinding(runId,runCaseId,Role.OCR_RAW),
                FileVisibility.INTERNAL, FileSensitivityLevel.RESTRICTED, "debug-ocr:" + Sha256Digests.framed(
                        execution.tenantId().toString(),execution.appId().toString(),runId.toString(),runCaseId.toString(),logicalKey)));
        var original = staging.reclaimOcrOutput(execution,runId,runCaseId,asset);
        return new FileParseDebugOutputFilePort.Staged(original.execution(),runId,runCaseId,Role.OCR_RAW,
                asset.fileId(),asset.fileCode(),asset.checksumSha256(),asset.sizeBytes());
    }
    @Override public void uploadOcrResult(FileParseDebugOutputFilePort.Staged staged, byte[] bytes) {
        var binding = resultBinding(staged.runId(),staged.runCaseId(),staged.role());
        staging.uploadOcrOutput(staged.execution(),staged.fileCode(),
                () -> files.inspectReservedInternalUpload(staged.execution(),staged.fileCode(),binding),
                () -> files.writeReservedInternalUpload(staged.execution(),staged.fileCode(),binding,bytes));
    }

    @Override public FileParseDebugOutputFilePort.Staged reserveFlow(SecurityContext execution,
            io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowOwner owner,Role role,byte[] bytes,int maximumBytes,String nativeCallIdentity) {
        requireBytes(bytes,maximumBytes);
        if (role==Role.OUTPUT || role==Role.DIFF) throw new IllegalArgumentException("DEBUG_FLOW_TECHNICAL_ROLE_REQUIRED");
        if (nativeCallIdentity==null || !nativeCallIdentity.matches("[A-Za-z0-9:._-]{1,200}"))
            throw new IllegalArgumentException("DEBUG_FLOW_NATIVE_CALL_IDENTITY_REQUIRED");
        owner=staging.lockFlowOrigin(owner);
        var runId=owner.debugRun().runId(); var caseId=owner.runCase().runCaseId();
        var asset=files.reserveInternalDirectUpload(new ReserveFileUploadCommand(execution,
                "debug-flow-"+caseId+"-"+role.name().toLowerCase(java.util.Locale.ROOT)+role.extension(),
                role.contentType(),(long)bytes.length,Sha256Digests.bytes(bytes),"file-parse-debug-result",resultBinding(runId,caseId,role),
                FileVisibility.INTERNAL,FileSensitivityLevel.RESTRICTED,"debug-flow:"+Sha256Digests.framed(
                        owner.debugRun().scope().toString(),nativeCallIdentity,role.name(),Sha256Digests.bytes(bytes))));
        staging.reserveFlowOutput(execution,owner,io.saasforge.fileparsing.core.debug.FileParseDebugStaging.Role.valueOf(role.name()),asset);
        return new FileParseDebugOutputFilePort.Staged(execution,runId,caseId,role,asset.fileId(),asset.fileCode(),asset.checksumSha256(),asset.sizeBytes());
    }
    @Override public void upload(FileParseDebugOutputFilePort.Staged staged, byte[] bytes) {
        staging.upload(staged.execution(),staged.fileCode(),() -> files.writeReservedInternalUpload(staged.execution(),staged.fileCode(),resultBinding(staged.runId(),staged.runCaseId(),staged.role()),bytes));
    }
    @Override public List<FileParseDebugRecords.Dependency> complete(List<FileParseDebugOutputFilePort.Staged> staged, Long requestId) {
        var dependencies=new ArrayList<FileParseDebugRecords.Dependency>();
        for (var item:staged.stream().sorted(Comparator.comparing(FileParseDebugOutputFilePort.Staged::fileId)).toList()) {
            var asset=files.completeReservedInternalUpload(item.execution(),item.fileCode(),resultBinding(item.runId(),item.runCaseId(),item.role()));
            if (!asset.fileId().equals(item.fileId()) || !asset.checksumSha256().equals(item.digest()) || asset.sizeBytes()!=item.sizeBytes())
                throw new IllegalStateException("DEBUG_OUTPUT_FILE_CHANGED");
            staging.publish(item.execution(),item.fileCode());
            dependencies.add(new FileParseDebugRecords.Dependency(requestId,null,null,FileParseDebugRecords.DependencyKind.FILE,
                    item.fileId(),item.digest(),item.fileCode(),null));
        }
        return List.copyOf(dependencies);
    }
    @Override public FileParseDebugRecords.Dependency completeFlow(
            io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowOwner owner,
            io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference reference) {
        return staging.publishFlow(owner,reference,value -> {
            var asset=files.completeReservedInternalUpload(value.execution(),value.fileCode(),
                    resultBinding(value.runId(),value.runCaseId(),Role.valueOf(value.role().name())));
            if (!asset.fileId().equals(value.fileId()) || !asset.checksumSha256().equals(value.digest()) || asset.sizeBytes()!=value.sizeBytes())
                throw new IllegalStateException("DEBUG_OUTPUT_FILE_CHANGED");
            return new FileParseDebugRecords.Dependency(value.sourceRequestIds().getFirst(),null,null,FileParseDebugRecords.DependencyKind.FILE,
                    value.fileId(),value.digest(),value.fileCode(),null);
        });
    }
    @Override public List<FileParseDebugRecords.Dependency> lockResults(SecurityContext current, FileParseDebugRecords.RunCase owner, Long requestId) {
        var pins=new ArrayList<FileParseDebugRecords.Dependency>();
        long total=0;
        for (var role:List.of(Role.OUTPUT,Role.DIFF)) {
            String code=role==Role.OUTPUT?owner.outputFileCode():owner.diffFileCode();
            String digest=role==Role.OUTPUT?owner.outputDigest():owner.diffDigest();
            var descriptor=files.lockInternalFile(new DescribeInternalFileCommand(current.tenantId(),InternalFileReference.fileCode(code),
                    resultBinding(owner.runId(),owner.runCaseId(),role),current.appContext()));
            if (!digest.equals(descriptor.checksumSha256()) || !"application/json".equals(descriptor.contentType())
                    || descriptor.sizeBytes()>FileParseDebugRecords.MAXIMUM_OUTPUT_BYTES) throw new IllegalStateException("DEBUG_REUSE_FILE_CHANGED");
            total+=descriptor.sizeBytes();
            pins.add(new FileParseDebugRecords.Dependency(requestId,null,null,FileParseDebugRecords.DependencyKind.FILE,
                    files.getByCode(current,code).fileId(),digest,code,null));
        }
        if (total>owner.outputBytes()) throw new IllegalStateException("DEBUG_REUSE_BYTE_COUNT_CHANGED");
        return List.copyOf(pins);
    }
    @Override public void discard(FileParseDebugOutputFilePort.Staged staged) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("debug compensation runs after rollback");
        staging.discard(staged.execution(),staged.fileCode());
    }
    @Override public byte[] read(SecurityContext current,Long runId,Long runCaseId,Role role,String code,String digest,int maximumBytes) {
        requireLimit(maximumBytes);
        var command=new ReadOwnedFileContentCommand(current,current.tenantId(),code,FileAccessAction.DOWNLOAD,
                resultBinding(runId,runCaseId,role),Set.of(role.contentType()));
        var descriptor=files.describeOwnedContentAccess(command);
        if (!descriptor.checksumSha256().equals(digest)) throw new IllegalStateException("DEBUG_OUTPUT_DIGEST_CHANGED");
        try (var stream=files.openOwnedContentForAccessBounded(command,maximumBytes)) {
            var bytes=stream.readNBytes(maximumBytes+1); requireBytes(bytes,maximumBytes);
            if (stream.read()!=-1 || descriptor.sizeBytes()!=bytes.length || !Sha256Digests.bytes(bytes).equals(digest))
                throw new IllegalStateException("DEBUG_OUTPUT_DIGEST_CHANGED");
            return bytes;
        } catch (IOException e) { throw new IllegalStateException("DEBUG_OUTPUT_READ_FAILED",e); }
    }
    @Override public java.net.URI processingUrl(SecurityContext execution,Long runId,Long runCaseId,Role role,String code) {
        return files.createInternalProcessingUrl(new io.saasforge.file.application.CreateInternalFileProcessingUrlCommand(
                execution.tenantId(),code,"file-parse-debug-ocr",Set.of(role.contentType()),resultBinding(runId,runCaseId,role)),
                FileParseNativeFileExecution.of(execution.appContext(),execution.executionReference())).url();
    }
    @Override public java.net.URI sourceProcessingUrl(SecurityContext execution,io.saasforge.fileparsing.core.workspace.FileParseArtifact source) {
        return files.createInternalProcessingUrl(new io.saasforge.file.application.CreateInternalFileProcessingUrlCommand(
                execution.tenantId(),source.fileCode(),"file-parse-debug-ocr",Set.of(source.contentType()),
                new ExpectedFileBinding("FILE_PARSE_REQUEST",source.requestId().toString(),source.artifactRole().name())),
                FileParseNativeFileExecution.of(execution.appContext(),execution.executionReference())).url();
    }
    @Override public InternalFileProcessingUrl processingAccess(SecurityContext execution, Long runId, Long runCaseId, Role role, String code) {
        return files.createBoundInternalProcessingUrl(new io.saasforge.file.application.CreateInternalFileProcessingUrlCommand(
                execution.tenantId(), code, "file-parse-debug-ocr", Set.of(role.contentType()), resultBinding(runId, runCaseId, role)),
                FileParseNativeFileExecution.of(execution.appContext(), execution.executionReference()));
    }
    @Override public InternalFileProcessingUrl sourceProcessingAccess(SecurityContext execution,
            io.saasforge.fileparsing.core.workspace.FileParseArtifact source) {
        return files.createBoundInternalProcessingUrl(new io.saasforge.file.application.CreateInternalFileProcessingUrlCommand(
                execution.tenantId(), source.fileCode(), "file-parse-debug-ocr", Set.of(source.contentType()),
                new ExpectedFileBinding("FILE_PARSE_REQUEST", source.requestId().toString(), source.artifactRole().name())),
                FileParseNativeFileExecution.of(execution.appContext(), execution.executionReference()));
    }
    @Override public void requireTechnicalAvailable(SecurityContext current,io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile value) {
        var descriptor=files.describeOwnedContentAccess(new ReadOwnedFileContentCommand(current,current.tenantId(),value.fileCode(),FileAccessAction.DOWNLOAD,
                resultBinding(value.runId(),value.runCaseId(),value.role()),Set.of(value.role().contentType())));
        if (!descriptor.checksumSha256().equals(value.digest()) || descriptor.sizeBytes()!=value.sizeBytes()
                || !files.getByCode(current,value.fileCode()).fileId().equals(value.fileId())) throw new IllegalStateException("DEBUG_TECHNICAL_FILE_CHANGED");
    }
    @Override public FileParseDebugRecords.Dependency lockTechnical(SecurityContext current,io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile value) {
        var descriptor=files.lockInternalFile(new DescribeInternalFileCommand(current.tenantId(),InternalFileReference.fileCode(value.fileCode()),
                resultBinding(value.runId(),value.runCaseId(),value.role()),current.appContext()));
        if (!descriptor.checksumSha256().equals(value.digest()) || descriptor.sizeBytes()!=value.sizeBytes()
                || !descriptor.contentType().equals(value.role().contentType()) || !files.getByCode(current,value.fileCode()).fileId().equals(value.fileId()))
            throw new IllegalStateException("DEBUG_TECHNICAL_FILE_CHANGED");
        return value.dependency();
    }
    private static ExpectedFileBinding resultBinding(Long runId,Long caseId,Role role) {
        return new ExpectedFileBinding("FILE_PARSE_DEBUG_RUN",runId.toString(),"CASE_"+caseId+"_"+role.name());
    }
    private static ExpectedFileBinding binding(Long caseId,Long revisionId) {
        return new ExpectedFileBinding(GOLDEN_BINDING,caseId.toString(),"REVISION_"+revisionId);
    }
    private static SecurityContext execution(SecurityContext actor,Long caseId,Long revisionId) {
        return SecurityContext.systemExecution(actor.tenantContext(),actor.appContext(),actor.traceId(),"file-parse-debug:case:"+caseId+":revision-upload:"+revisionId);
    }
    private static void requireLimit(int limit) {
        if (limit<1 || limit>FileParseDebugRecords.MAXIMUM_OUTPUT_BYTES) throw new IllegalArgumentException("DEBUG_FILE_BUDGET_INVALID");
    }
    private static void requireBytes(byte[] bytes,int limit) {
        requireLimit(limit);
        if (bytes==null || bytes.length>limit) throw new IllegalArgumentException("DEBUG_FILE_BUDGET_EXCEEDED");
    }
}

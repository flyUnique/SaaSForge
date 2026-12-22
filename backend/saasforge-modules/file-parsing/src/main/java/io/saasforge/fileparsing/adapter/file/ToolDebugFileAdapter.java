package io.saasforge.fileparsing.adapter.file;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.file.application.CreateInternalFileProcessingUrlCommand;
import io.saasforge.file.application.DescribeInternalFileCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileContentTypeSupport;
import io.saasforge.file.application.InternalFileReference;
import io.saasforge.file.application.ReadReferencedInternalFileCommand;
import io.saasforge.file.application.ReserveFileUploadCommand;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.Artifact;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.FileState;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.Run;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.Session;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.Staging;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugRepository;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionTemplate;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/** File identity is reserved before IO; accepted immutable artifact and native completion commit together. */
public final class ToolDebugFileAdapter implements io.saasforge.fileparsing.port.tooldebug.ToolDebugFilePort {
    public static final String SESSION_BINDING="FILE_PARSE_TOOL_DEBUG_SESSION";
    public static final String RUN_BINDING="FILE_PARSE_TOOL_DEBUG_RUN";
    public static final int MAXIMUM_BYTES=20*1024*1024;
    public static final long MAXIMUM_RUN_BYTES=64L*1024*1024;
    private final ToolDebugRepository repository;
    private final FileApplicationService files;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final Supplier<Long> ids;
    public ToolDebugFileAdapter(ToolDebugRepository repository,FileApplicationService files,TransactionTemplate tx,Clock clock,Supplier<Long> ids) {
        this.repository=Objects.requireNonNull(repository);this.files=Objects.requireNonNull(files);this.tx=Objects.requireNonNull(tx);this.clock=Objects.requireNonNull(clock);this.ids=Objects.requireNonNull(ids);
    }
    public Uploaded upload(SecurityContext current,Session session,String filename,String declaredType,byte[] bytes,Set<String> allowedTypes,long maximum) {
        String type=FileContentTypeSupport.normalizeDeclared(declaredType);
        if(type==null || "application/octet-stream".equals(type))type=FileContentTypeSupport.detectContentType(bytes);
        if(!allowedTypes.contains(type))throw new IllegalArgumentException("TOOL_DEBUG_INPUT_MIME_INVALID");
        return store(current,session,null,0,"INPUT",null,filename,type,bytes,maximum,() -> liveSession(session));
    }
    public Artifact store(SecurityContext requester,Run run,int jobAttempt,String role,String type,byte[] bytes,Runnable fence) {
        var session=repository.session(run.scope(),run.sessionId(),false).orElseThrow();
        var existing=repository.artifacts(run.scope(),run.id(),0,1000).stream().filter(a->a.role().equals(role)&&a.contentType().equals(type)&&a.digest().equals(Sha256Digests.bytes(bytes))).findFirst();
        if(existing.isPresent()){fence.run();requireAvailable(requester,existing.get(),false);return existing.get();}
        return store(requester,session,run,jobAttempt,role,run.inputArtifactId(),"tool-debug-"+role.toLowerCase(java.util.Locale.ROOT)+extension(type),type,bytes,
                "OUTPUT".equals(role)?262144:MAXIMUM_RUN_BYTES,fence).artifact();
    }
    private Uploaded store(SecurityContext requester,Session session,Run run,int jobAttempt,String role,Long parent,String filename,String type,byte[] bytes,long maximum,Runnable fence) {
        outside();
        if(bytes==null || bytes.length>maximum || bytes.length>MAXIMUM_RUN_BYTES || role==null || !role.matches("[A-Z][A-Z0-9_]{0,63}"))throw new IllegalArgumentException("TOOL_DEBUG_FILE_BUDGET_EXCEEDED");
        Long id=ids.get();String digest=Sha256Digests.bytes(bytes);
        String executionRef=run==null?"tool-debug-session:"+session.id()+":upload:"+id:"async-job:"+run.asyncJobId()+":attempt:"+jobAttempt+":tool-debug:"+run.id();
        var execution=SecurityContext.systemExecution(requester.tenantContext(),requester.appContext(),requester.traceId(),executionRef);
        String canonical=FileContentTypeSupport.normalizeDeclared(type);
        var staged=tx.execute(status -> {
            repository.session(session.scope(),session.id(),true).orElseThrow();
            if(run!=null)repository.run(run.scope(),run.id(),true).orElseThrow();
            fence.run();
            var prior=repository.stagedFiles(session.scope(),session.id(),run==null?null:run.id());
            if(prior.size()>=200 || prior.stream().mapToLong(Staging::sizeBytes).sum()>MAXIMUM_RUN_BYTES-bytes.length)throw new IllegalArgumentException("TOOL_DEBUG_TOTAL_FILE_BUDGET_EXCEEDED");
            var asset=files.reserveInternalDirectUpload(new ReserveFileUploadCommand(execution,filename,canonical,(long)bytes.length,digest,
                    "file_parse_tool_debug",binding(run==null?null:run.id(),session.id(),role,id),FileVisibility.OWNER_API,FileSensitivityLevel.RESTRICTED,"tool-debug-file:"+id));
            var now=clock.instant();var deadline=run==null?session.expiresAt():run.deadline();
            var value=new Staging(id,session.scope(),session.id(),run==null?null:run.id(),run==null?null:run.asyncJobId(),jobAttempt,role,parent,asset.fileId(),asset.fileCode(),asset.originalFilename(),canonical,bytes.length,digest,executionRef,FileState.RESERVED,now,deadline,deadline.plusSeconds(60),null,0,requester.tenantContext(),requester.appContext());
            repository.insertStaging(value);return value;
        });
        tx.executeWithoutResult(status -> transition(staged,FileState.UPLOADING));
        files.writeReservedInternalUpload(execution,staged.fileCode(),binding(staged),bytes);
        tx.executeWithoutResult(status -> transition(repository.staging(staged.scope(),id,true).orElseThrow(),FileState.UPLOADED));
        return tx.execute(status -> {
            repository.session(session.scope(),session.id(),true).orElseThrow();
            if(run!=null)repository.run(run.scope(),run.id(),true).orElseThrow();
            fence.run();
            var current=repository.staging(staged.scope(),id,false).orElseThrow();
            if(current.state()!=FileState.UPLOADED || !current.hardDeadline().isAfter(clock.instant()))throw new IllegalStateException("TOOL_DEBUG_FILE_PUBLICATION_EXPIRED");
            var asset=files.completeReservedInternalUpload(execution,current.fileCode(),binding(current));
            if(!current.equals(repository.staging(staged.scope(),id,true).orElseThrow()))throw new IllegalStateException("TOOL_DEBUG_STAGING_CHANGED");
            fence.run();
            var artifact=new Artifact(id,current.scope(),current.sessionId(),current.runId(),role,parent,asset.fileId(),asset.fileCode(),asset.originalFilename(),asset.contentType(),asset.sizeBytes(),asset.checksumSha256(),executionRef,clock.instant());
            repository.insertArtifact(artifact);transition(current,FileState.PUBLISHED);return new Uploaded(artifact,asset);
        });
    }
    public void requireAvailable(SecurityContext current,Artifact artifact,boolean lock) {
        requireScope(current,artifact);
        var command=new DescribeInternalFileCommand(artifact.scope().tenantId(),InternalFileReference.fileId(artifact.fileId()),binding(artifact),current.appContext());
        var actual=lock?files.lockInternalFile(command):files.describeInternalFile(command);
        if(!actual.fileCode().equals(artifact.fileCode()) || !actual.checksumSha256().equals(artifact.digest()) || actual.sizeBytes()!=artifact.sizeBytes() || !actual.contentType().equals(artifact.contentType()))throw new IllegalStateException("TOOL_DEBUG_FILE_CHANGED");
    }
    public byte[] read(SecurityContext current,Artifact artifact,int maximum) {
        outside();requireAvailable(current,artifact,false);
        var context=FileParseNativeFileExecution.of(current.appContext(),current.executionReference()==null?"tool-debug-read:"+artifact.id():current.executionReference());
        var result=files.readReferencedInternalFile(new ReadReferencedInternalFileCommand(context,artifact.scope().tenantId(),InternalFileReference.fileId(artifact.fileId()),binding(artifact),"file_parse_tool_debug",Set.of(artifact.contentType())),maximum);
        if(!artifact.digest().equals(result.checksumSha256()) || artifact.sizeBytes()!=result.sizeBytes())throw new IllegalStateException("TOOL_DEBUG_FILE_CHANGED");
        requireAvailable(current,artifact,false);return result.bytes();
    }
    public URI processingUrl(SecurityContext execution,Artifact artifact,java.time.Instant deadline) {
        requireAvailable(execution,artifact,false);
        return files.createInternalProcessingUrl(new CreateInternalFileProcessingUrlCommand(artifact.scope().tenantId(),artifact.fileCode(),"file_parse_tool_debug",Set.of(artifact.contentType()),binding(artifact),deadline),
                FileParseNativeFileExecution.of(execution.appContext(),execution.executionReference())).url();
    }
    private void liveSession(Session session) {var actual=repository.session(session.scope(),session.id(),false).orElseThrow();if(!actual.expiresAt().isAfter(clock.instant()))throw new IllegalStateException("TOOL_DEBUG_SESSION_EXPIRED");}
    private void transition(Staging before,FileState state) {
        var actual=repository.staging(before.scope(),before.id(),true).orElseThrow();
        if(actual.versionNo()!=before.versionNo() || !repository.updateStaging(before,new Staging(before.id(),before.scope(),before.sessionId(),before.runId(),before.asyncJobId(),before.jobAttempt(),before.role(),before.parentArtifactId(),before.fileId(),before.fileCode(),before.filename(),before.contentType(),before.sizeBytes(),before.digest(),before.executionReference(),state,before.createdAt(),before.hardDeadline(),before.nextCleanupAt(),before.cleanupJobId(),before.versionNo()+1,before.tenantContext(),before.appContext())))throw new IllegalStateException("TOOL_DEBUG_FILE_STATE_CONFLICT");
    }
    public static ExpectedFileBinding binding(Artifact a){return binding(a.runId(),a.sessionId(),a.role(),a.id());}
    public static ExpectedFileBinding binding(Staging a){return binding(a.runId(),a.sessionId(),a.role(),a.id());}
    private static ExpectedFileBinding binding(Long run,Long session,String role,Long id){return new ExpectedFileBinding(run==null?SESSION_BINDING:RUN_BINDING,(run==null?session:run).toString(),role+"_"+id);}
    private static void requireScope(SecurityContext c,Artifact a){if(!c.tenantId().equals(a.scope().tenantId())||!c.appId().equals(a.scope().sourceAppId()))throw new SecurityException("TOOL_DEBUG_FILE_SCOPE_MISMATCH");}
    private static String extension(String type){return "."+new io.saasforge.file.application.InternalArtifactFilenamePolicy().extension(type);}
    private static void outside(){if(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("TOOL_DEBUG_FILE_IO_REQUIRES_NO_TRANSACTION");}
}

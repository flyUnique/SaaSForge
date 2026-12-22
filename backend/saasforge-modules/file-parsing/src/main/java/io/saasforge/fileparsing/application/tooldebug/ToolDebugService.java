package io.saasforge.fileparsing.application.tooldebug;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugFilePort;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceWait;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugJson;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.Artifact;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.FileInput;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.NativeCall;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.Run;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.Session;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.State;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugScope;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugContext;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugOperation;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugOperationRegistry;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugRepository;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugRequesterResolver;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/** Independent single-tool owner. AsyncJob owns dispatch and its lifecycle; this service owns accepted results. */
public final class ToolDebugService {
    public static final String JOB_TYPE="file-parsing.tool-debug";
    public static final String BIZ_TYPE="FILE_PARSE_TOOL_DEBUG_RUN";
    public static final Duration SESSION_LIFETIME=Duration.ofMinutes(15);
    public static final Duration RETENTION=Duration.ofDays(1);
    private final ToolDebugRepository repository;
    private final ToolDebugOperationRegistry operations;
    private final ToolDebugFilePort files;
    private final AsyncJobService submission;
    private final AsyncJobRepository jobs;
    private final ToolDebugRequesterResolver requesters;
    private final TransactionTemplate tx;
    private final ObjectMapper json;
    private final Clock clock;
    private final Supplier<Long> ids;
    public ToolDebugService(ToolDebugRepository repository,ToolDebugOperationRegistry operations,ToolDebugFilePort files,
            AsyncJobService submission,AsyncJobRepository jobs,ToolDebugRequesterResolver requesters,TransactionTemplate tx,ObjectMapper json,Clock clock,Supplier<Long> ids) {
        this.repository=Objects.requireNonNull(repository);this.operations=Objects.requireNonNull(operations);this.files=Objects.requireNonNull(files);this.submission=Objects.requireNonNull(submission);this.jobs=Objects.requireNonNull(jobs);this.requesters=Objects.requireNonNull(requesters);this.tx=Objects.requireNonNull(tx);this.json=io.saasforge.common.json.JsonContractSupport.strictCopy(Objects.requireNonNull(json));this.clock=Objects.requireNonNull(clock);this.ids=Objects.requireNonNull(ids);
    }
    public ToolDebugOperation.Capability capability(SecurityContext current,String code,String version) {ToolDebugAuthorization.http(current,ToolDebugAuthorization.CATALOG);return operations.capability(current,code,version);}
    public List<ToolDebugOperation.Target> targets(SecurityContext current,String kind) {ToolDebugAuthorization.http(current,ToolDebugAuthorization.CATALOG);return operations.targets(current,kind);}
    public Session createSession(SecurityContext current,String code,String version,String digest) {
        var scope=ToolDebugAuthorization.http(current,ToolDebugAuthorization.EXECUTE);var capability=operations.capability(current,code,version);
        requireSupported(capability,digest);var now=clock.instant();var session=new Session(ids.get(),scope,code,version,digest,now,now.plus(SESSION_LIFETIME));
        tx.executeWithoutResult(status->repository.insertSession(session));return session;
    }
    public ToolDebugFilePort.Uploaded upload(SecurityContext current,Long sessionId,String filename,String type,byte[] bytes) {
        var scope=ToolDebugAuthorization.http(current,ToolDebugAuthorization.EXECUTE);var session=liveSession(scope,sessionId,false);var capability=operations.capability(current,session.toolCode(),session.toolVersion());requireSupported(capability,session.implementationDigest());
        if(!"FILE".equals(capability.inputKind()))throw new IllegalArgumentException("TOOL_DEBUG_FILE_NOT_ACCEPTED");
        return files.upload(current,session,filename,type,bytes,capability.contentTypes(),Math.min(ToolDebugFilePort.MAXIMUM_BYTES,capability.maximumInputBytes()));
    }
    public record Submit(String idempotencyKey,String fileCode,JsonNode input,JsonNode parameters,JsonNode execution,Long inputArtifactId) {
        public Submit(String key,String fileCode,JsonNode input,JsonNode parameters,JsonNode execution){this(key,fileCode,input,parameters,execution,null);}
    }
    public Run submit(SecurityContext current,Long sessionId,Submit submitted) {
        outside();var scope=ToolDebugAuthorization.http(current,ToolDebugAuthorization.EXECUTE);
        if(submitted.idempotencyKey()==null || !submitted.idempotencyKey().matches("[A-Za-z0-9._:-]{1,128}"))throw new IllegalArgumentException("TOOL_DEBUG_IDEMPOTENCY_KEY_INVALID");
        requireObject(submitted.input());requireObject(submitted.parameters());requireObject(submitted.execution());
        var request=json.createObjectNode().put("fileCode",submitted.fileCode()).put("inputArtifactId",submitted.inputArtifactId()==null?null:submitted.inputArtifactId().toString()).set("input",submitted.input()).set("parameters",submitted.parameters()).set("execution",submitted.execution());
        String requestDigest=ToolDebugJson.sha256Hex(request,262144);
        var existing=repository.byKey(scope,sessionId,submitted.idempotencyKey());if(existing.isPresent())return same(existing.get(),requestDigest);
        var session=liveSession(scope,sessionId,false);var capability=operations.capability(current,session.toolCode(),session.toolVersion());requireSupported(capability,session.implementationDigest());
        var selected=source(current,scope,session,submitted.fileCode(),submitted.inputArtifactId(),capability);
        selected.ifPresent(value->files.requireAvailable(current,value,false));
        var execution=operations.freeze(current,session.toolCode(),session.toolVersion(),submitted.input(),submitted.parameters(),submitted.execution());
        var command=request.deepCopy();command.set("execution",execution);command.put("requestDigest",requestDigest);
        if(selected.isPresent())command.put("inputArtifactId",selected.get().id().toString());else command.putNull("inputArtifactId");
        Duration timeout=operations.executionTimeout(session.toolCode(),session.toolVersion(),execution);
        if(timeout.isZero()||timeout.isNegative()||timeout.compareTo(Duration.ofSeconds(300))>0)throw new IllegalArgumentException("TOOL_DEBUG_TIMEOUT_INVALID");
        long inputLimit=executionLimit(execution,"maximumInputBytes",ToolDebugFilePort.MAXIMUM_BYTES);
        long artifactLimit=executionLimit(execution,"maximumArtifactBytes",ToolDebugFilePort.MAXIMUM_BYTES);
        if(selected.isPresent()&&selected.get().sizeBytes()>inputLimit)throw new IllegalArgumentException("TOOL_DEBUG_INPUT_BUDGET_EXCEEDED");
        if(selected.isEmpty()&&ToolDebugJson.canonicalBytes(submitted.input(),(int)Math.min(262144,Math.min(inputLimit,artifactLimit))).length<1)throw new IllegalArgumentException("TOOL_DEBUG_INPUT_REQUIRED");
        return tx.execute(status->{
            liveSession(scope,sessionId,true);var found=repository.byKey(scope,sessionId,submitted.idempotencyKey());if(found.isPresent())return same(found.get(),requestDigest);
            ToolDebugAuthorization.http(current,ToolDebugAuthorization.EXECUTE);
            requireSupported(operations.capability(current,session.toolCode(),session.toolVersion()),session.implementationDigest());
            selected.ifPresent(value->{if(value.runId()!=null){var sourceRun=repository.run(scope,value.runId(),true).orElseThrow();if(sourceRun.referencesReleasedAt()!=null)throw new SecurityException("TOOL_DEBUG_INPUT_EXPIRED");}files.requireAvailable(current,value,true);});
            Long id=ids.get();String digest=ToolDebugJson.sha256Hex(command,262144);
            var job=submission.submit(new SubmitAsyncJobCommand(scope.tenantId(),scope.sourceAppId(),JOB_TYPE,BIZ_TYPE,id.toString(),Map.of("runId",id.toString(),"commandDigest",digest,"workloadClass","HEAVY"),3,"tool-debug-run:"+id,AsyncJobTriggerMode.SCHEDULED,0,timeout),new AsyncJobRequester(PrincipalType.SYS_USER,scope.requestedBy()));
            var run=new Run(id,scope,sessionId,session.toolCode(),session.toolVersion(),session.implementationDigest(),submitted.idempotencyKey(),command,digest,job.jobId(),State.PENDING,job.createdAt(),job.timeoutAt(),null,null,null,null,0,0,null,null,null);
            repository.insertRun(run);return run;
        });
    }
    public Run query(SecurityContext current,Long id) {var scope=ToolDebugAuthorization.http(current,ToolDebugAuthorization.READ);var run=repository.run(scope,id,false).orElseThrow(()->new SecurityException("TOOL_DEBUG_RUN_UNAVAILABLE"));return run;}
    public List<Artifact> artifacts(SecurityContext current,Long runId,int offset,int limit) {var run=query(current,runId);if(run.referencesReleasedAt()!=null)return List.of();return repository.artifacts(run.scope(),run.id(),offset,limit);}
    public byte[] output(SecurityContext current,Long runId) {var run=query(current,runId);if(run.state()!=State.SUCCEEDED || run.outputArtifactId()==null || run.referencesReleasedAt()!=null)throw new IllegalStateException("TOOL_DEBUG_RESULT_UNAVAILABLE");return artifactContent(current,runId,run.outputArtifactId());}
    public byte[] artifactContent(SecurityContext current,Long runId,Long artifactId) {var run=query(current,runId);if(run.referencesReleasedAt()!=null)throw new IllegalStateException("TOOL_DEBUG_RESULT_EXPIRED");var artifact=repository.artifact(run.scope(),artifactId).filter(v->run.id().equals(v.runId())).orElseThrow(()->new SecurityException("TOOL_DEBUG_ARTIFACT_UNAVAILABLE"));return files.read(current,artifact,(int)Math.min(ToolDebugFilePort.MAXIMUM_RUN_BYTES,Integer.MAX_VALUE));}
    public Artifact artifactMetadata(SecurityContext current,Long runId,Long artifactId) {var run=query(current,runId);return repository.artifact(run.scope(),artifactId).filter(v->run.id().equals(v.runId())).orElseThrow(()->new SecurityException("TOOL_DEBUG_ARTIFACT_UNAVAILABLE"));}
    public AsyncJobResult execute(AsyncJob claimed) {
        outside();var scope=jobScope(claimed);Long id=jobRunId(claimed);
        var admitted=repository.run(scope,id,false).orElseThrow();
        Run run;
        try { run=tx.execute(status->{var before=repository.run(scope,id,false).orElseThrow();repository.session(scope,before.sessionId(),true).orElseThrow();before=repository.run(scope,id,true).orElseThrow();var actual=jobs.findByIdForUpdate(scope.tenantId(),scope.sourceAppId(),claimed.jobId()).orElseThrow();requireJob(before,claimed,actual,true);
            if(before.terminal())return before;
            var current=requesters.resolve(scope);if(!ToolDebugAuthorization.execution(current).equals(scope))throw new SecurityException("TOOL_DEBUG_REQUESTER_CHANGED");
            var next=change(before,State.RUNNING,before.startedAt()==null?clock.instant():before.startedAt(),null,null,null,claimed.attempts(),null,null,null);update(before,next);return next;});
        } catch(RuntimeException denied) {
            String code=denied instanceof SecurityException || denied instanceof io.saasforge.error.ApplicationException application && (application.errorType()==io.saasforge.error.ErrorType.FORBIDDEN || application.errorType()==io.saasforge.error.ErrorType.UNAUTHORIZED)?"TOOL_DEBUG_ACCESS_DENIED":safeCode(denied);
            // Authorization rejection closes execution, but does not erase an already known native outcome.
            // Validate the actual claim before the lookup; a stale attempt cannot refine a newer owner.
            var rejected = reconciliationContext(admitted, claimed);
            var proof = reconcileNativeFacts(rejected);
            return finishFailure(admitted,claimed,code,repository.hasUnresolvedNativeExcept(scope,id,proof.knownCallIdentities()));
        }
        if(run.terminal())return run.state()==State.SUCCEEDED?AsyncJobResult.success(Map.of("runId",id.toString())):AsyncJobResult.permanentFailure(run.errorCode()==null?"TOOL_DEBUG_ALREADY_TERMINAL":run.errorCode());
        var context=new Context(run,claimed);
        try {
            context.requireCurrent();operations.requireExecutable(run.toolCode(),run.toolVersion(),run.implementationDigest());var command=run.command();
            if(context.inputFile().isEmpty())context.store("TEST_INPUT","application/json",ToolDebugJson.canonicalBytes(command.path("input"),262144));
            var result=operations.execute(context,command.path("input"),command.path("parameters"),command.path("execution"));
            var output=context.store("OUTPUT","application/json",ToolDebugJson.canonicalBytes(result,262144));
            tx.executeWithoutResult(status->{context.requireCurrent();var before=repository.run(scope,id,true).orElseThrow();files.requireAvailable(context.systemExecution(),output,true);context.requireCurrent();update(before,change(before,State.SUCCEEDED,before.startedAt(),clock.instant(),null,output.id(),claimed.attempts(),clock.instant().plus(RETENTION),null,null));});
            return AsyncJobResult.success(Map.of("runId",id.toString(),"outputArtifactId",output.id().toString()));
        } catch(FileParseResourceWait wait) {
            Instant retry=wait.nextRunAt();if(!retry.isBefore(run.deadline()))return finishFailure(run,claimed,"TOOL_DEBUG_RESOURCE_DEADLINE",false);
            tx.executeWithoutResult(status->{var before=repository.run(scope,id,true).orElseThrow();var actual=jobs.findByIdForUpdate(scope.tenantId(),scope.sourceAppId(),claimed.jobId()).orElseThrow();requireJob(before,claimed,actual,true);if(before.state()==State.RUNNING)update(before,change(before,State.WAITING_RESOURCE,before.startedAt(),null,null,null,claimed.attempts(),null,null,null));});
            return AsyncJobResult.rescheduleAtPreservingRetryBudget(retry,Map.of("runId",id.toString()));
        } catch(RuntimeException failure) {
            var proof = reconcileNativeFacts(context);
            if (failure instanceof io.saasforge.file.application.FileStorageWriteUnknownException)
                return finishFailure(run, claimed, "FILE_STORAGE_WRITE_UNKNOWN", true);
            boolean unknown=(!proof.knownOutcome()&&isUnknown(failure))||repository.hasUnresolvedNativeExcept(scope,id,proof.knownCallIdentities());
            boolean recoverable=localRecoveryFailure(failure)||proof.pendingFailure()!=null&&localRecoveryFailure(proof.pendingFailure())||proof.returned()&&isUnknown(failure);
            if(!unknown&&recoverable&&operations.executable(run.toolCode(),run.toolVersion(),run.implementationDigest())&&recoverReturned(run,claimed,proof))return AsyncJobResult.rescheduleAtPreservingRetryBudget(clock.instant().plusSeconds(1),Map.of("runId",id.toString()));
            String code=unknown?"TOOL_DEBUG_NATIVE_UNKNOWN":proof.knownOutcome()&&isUnknown(failure)?"TOOL_DEBUG_NATIVE_ACCEPTANCE_FAILED":safeCode(failure);
            return finishFailure(run,claimed,code,unknown);
        }
    }
    /** Current persisted claim only; no requester reauthorization, dispatch, File read or publication. */
    private Context reconciliationContext(Run owner, AsyncJob claimed) {
        return tx.execute(status -> {
            repository.session(owner.scope(), owner.sessionId(), true).orElseThrow();
            var current = repository.run(owner.scope(), owner.id(), true).orElseThrow();
            var actual = jobs.findByIdForUpdate(owner.scope().tenantId(), owner.scope().sourceAppId(), claimed.jobId()).orElseThrow();
            requireJob(current, claimed, actual, false);
            if (!ToolDebugJson.sha256Hex(current.command(), 262144).equals(current.commandDigest()))
                throw new IllegalStateException("TOOL_DEBUG_OWNER_INACTIVE");
            return new Context(current, actual);
        });
    }
    private ToolDebugOperation.NativeReconciliation reconcileNativeFacts(ToolDebugContext context) {
        try {
            return operations.reconcileNative(context);
        } catch (RuntimeException unavailable) {
            return new ToolDebugOperation.NativeReconciliation(java.util.Set.of(), java.util.Set.of(), unavailable);
        }
    }
    private boolean recoverReturned(Run run,AsyncJob claimed,ToolDebugOperation.NativeReconciliation proof){
        if(!proof.returned()&&repository.nativeCalls(run.scope(),run.id()).stream().noneMatch(c->"RETURNED".equals(c.state())))return false;
        try{return Boolean.TRUE.equals(tx.execute(status->{repository.session(run.scope(),run.sessionId(),true).orElseThrow();var before=repository.run(run.scope(),run.id(),true).orElseThrow();var actual=jobs.findByIdForUpdate(run.scope().tenantId(),run.scope().sourceAppId(),claimed.jobId()).orElseThrow();requireJob(before,claimed,actual,true);
            var current=requesters.resolve(run.scope());if(!ToolDebugAuthorization.execution(current).equals(run.scope())||before.localRecoveryAttempts()>=3||!clock.instant().plusSeconds(1).isBefore(before.deadline())||repository.hasUnresolvedNativeExcept(before.scope(),before.id(),proof.knownCallIdentities()))return false;
            var pending=change(before,State.PENDING,before.startedAt(),null,null,null,claimed.attempts(),null,null,null);
            update(before,new Run(pending.id(),pending.scope(),pending.sessionId(),pending.toolCode(),pending.toolVersion(),pending.implementationDigest(),pending.idempotencyKey(),pending.command(),pending.commandDigest(),pending.asyncJobId(),pending.state(),pending.createdAt(),pending.deadline(),pending.startedAt(),pending.finishedAt(),pending.errorCode(),pending.outputArtifactId(),pending.jobAttempt(),pending.versionNo(),pending.retentionExpiresAt(),pending.referencesReleasedAt(),pending.cleanupJobId(),pending.inputArtifactId(),before.localRecoveryAttempts()+1));return true;
        }));}catch(RuntimeException unavailable){return false;}
    }
    private static boolean localRecoveryFailure(RuntimeException failure){return failure instanceof io.saasforge.file.application.FileStorageException
                && !(failure instanceof io.saasforge.file.application.FileStorageWriteUnknownException)
                ||failure instanceof org.springframework.dao.TransientDataAccessException||failure instanceof org.springframework.dao.RecoverableDataAccessException||failure instanceof org.springframework.dao.DataAccessResourceFailureException;}
    private AsyncJobResult finishFailure(Run run,AsyncJob claimed,String code,boolean unknown) {
        tx.executeWithoutResult(status->{var before=repository.run(run.scope(),run.id(),true).orElseThrow();var actual=jobs.findByIdForUpdate(run.scope().tenantId(),run.scope().sourceAppId(),claimed.jobId()).orElseThrow();
            if(before.terminal())return;requireJob(before,claimed,actual,false);
            update(before,change(before,unknown?State.UNKNOWN:State.FAILED,before.startedAt(),clock.instant(),code,null,claimed.attempts(),clock.instant().plus(RETENTION),null,null));});
        return AsyncJobResult.permanentFailure(code,Map.of("runId",run.id().toString()));
    }
    public void converge(AsyncJob job) {
        if (!JOB_TYPE.equals(job.jobType())) return;
        var scope = jobScope(job);
        Long id = jobRunId(job);
        var candidate = repository.run(scope, id, false).orElse(null);
        if (candidate == null) return;
        tx.executeWithoutResult(status -> {
            repository.session(scope, candidate.sessionId(), true).orElseThrow();
            var before = repository.run(scope, id, true).orElseThrow();
            if (before.terminal()) return;
            var actual = jobs.findByIdForUpdate(scope.tenantId(), scope.sourceAppId(), job.jobId()).orElseThrow();
            requireJob(before, job, actual, false);
            if (!List.of(AsyncJobStatus.FAILED, AsyncJobStatus.TIMEOUT, AsyncJobStatus.CANCELLED).contains(actual.status())) return;
            // Lookup and known-outcome confirmation only; terminal Job recovery never dispatches or publishes.
            var proof = reconcileNativeFacts(new Context(before, actual));
            boolean unknown = repository.hasUnresolvedNativeExcept(scope, id, proof.knownCallIdentities());
            update(before, change(before, unknown ? State.UNKNOWN : State.FAILED, before.startedAt(), clock.instant(),
                    unknown ? "TOOL_DEBUG_NATIVE_UNKNOWN" : "TOOL_DEBUG_JOB_" + actual.status().name(), null,
                    actual.attempts(), clock.instant().plus(RETENTION), null, null));
        });
    }

    public long reconcile(long after,int limit) {var values=repository.activeRuns(after,limit);for(var run:values)jobs.findById(run.scope().tenantId(),run.scope().sourceAppId(),run.asyncJobId()).ifPresent(this::converge);return values.size()<limit?0:values.getLast().id();}
    private final class Context implements ToolDebugContext {
        private final Run owner;private final AsyncJob captured;
        private Context(Run run,AsyncJob job){owner=run;captured=job;}
        @Override public Run run(){return owner;}
        @Override public AsyncJob job(){return captured;}
        @Override public SecurityContext requester(){var current=requesters.resolve(owner.scope());if(!ToolDebugAuthorization.execution(current).equals(owner.scope()))throw new SecurityException("TOOL_DEBUG_REQUESTER_CHANGED");return current;}
        @Override public String executionReference(){return "async-job:"+captured.jobId()+":attempt:"+captured.attempts()+":tool-debug:"+owner.id();}
        @Override public SecurityContext systemExecution(){var current=requester();return SecurityContext.systemExecution(current.tenantContext(),current.appContext(),current.traceId(),executionReference());}
        @Override public void requireCurrent(){
            tx.executeWithoutResult(status->{repository.session(owner.scope(),owner.sessionId(),true).orElseThrow();var actualRun=repository.run(owner.scope(),owner.id(),true).orElseThrow();var actualJob=jobs.findByIdForUpdate(owner.scope().tenantId(),owner.scope().sourceAppId(),captured.jobId()).orElseThrow();requireJob(actualRun,captured,actualJob,true);
                if(actualRun.state()!=State.RUNNING || actualRun.jobAttempt()!=captured.attempts() || !actualRun.deadline().isAfter(clock.instant()) || !ToolDebugJson.sha256Hex(actualRun.command(),262144).equals(actualRun.commandDigest()))throw new IllegalStateException("TOOL_DEBUG_OWNER_INACTIVE");
                var requester=requester();if(actualRun.inputArtifactId()!=null){var source=repository.artifact(owner.scope(),actualRun.inputArtifactId()).orElseThrow();requireFile(source.input());files.requireAvailable(requester,source,false);}
            });
        }
        @Override public Optional<FileInput> inputFile(){return inputArtifact().map(Artifact::input);}
        private Optional<Artifact> inputArtifact(){var id=owner.command().path("inputArtifactId");if(id.isNull()||id.isMissingNode())return repository.artifacts(owner.scope(),owner.id(),0,1000).stream().filter(a->a.role().equals("TEST_INPUT")).findFirst();return Optional.of(repository.artifact(owner.scope(),Long.valueOf(id.asString())).orElseThrow(()->new SecurityException("TOOL_DEBUG_INPUT_UNAVAILABLE")));}
        private Artifact requireFile(FileInput input){var artifact=repository.artifact(owner.scope(),input.artifactId()).orElseThrow();boolean source=Objects.equals(owner.inputArtifactId(),input.artifactId());
            if(!artifact.input().equals(input)||!source&&(!artifact.sessionId().equals(owner.sessionId())||!owner.id().equals(artifact.runId())))throw new SecurityException("TOOL_DEBUG_FILE_OWNER_MISMATCH");
            if(source&&artifact.runId()!=null&&!artifact.runId().equals(owner.id())){if(!requester().hasPermission(ToolDebugAuthorization.READ)||repository.run(owner.scope(),artifact.runId(),false).orElseThrow().referencesReleasedAt()!=null)throw new SecurityException("TOOL_DEBUG_SOURCE_READ_REVOKED");}
            return artifact;}
        @Override public byte[] readFile(FileInput input){requireCurrent();var value=files.read(systemExecution(),requireFile(input),(int)executionLimit(owner.command().path("execution"),"maximumInputBytes",ToolDebugFilePort.MAXIMUM_BYTES));requireCurrent();return value;}
        @Override public URI processingUrl(FileInput input){requireCurrent();return files.processingUrl(systemExecution(),requireFile(input),owner.deadline());}
        @Override public Artifact store(String role,String type,byte[] bytes){requireCurrent();long maximum=executionLimit(owner.command().path("execution"),"maximumArtifactBytes",ToolDebugFilePort.MAXIMUM_BYTES);if("OUTPUT".equals(role))maximum=Math.min(maximum,262144);if(bytes==null||bytes.length>maximum)throw new IllegalArgumentException("TOOL_DEBUG_ARTIFACT_BUDGET_EXCEEDED");return files.store(requester(),owner,captured.attempts(),role,type,bytes,this::requireCurrent);}
        @Override public Optional<NativeCall> nativeCall(String identity){return repository.nativeCalls(owner.scope(),owner.id()).stream().filter(v->v.callIdentity().equals(identity)).findFirst();}
        @Override public void associateNative(String identity,String kind,Long nativeId,String state,JsonNode fact){
            if(identity==null||!identity.matches("[A-Za-z0-9._:-]{1,200}")||kind==null||!kind.matches("[A-Z][A-Z0-9_]{0,63}")||nativeId==null||nativeId<1)throw new IllegalArgumentException("TOOL_DEBUG_NATIVE_IDENTITY_INVALID");
            ToolDebugJson.canonicalBytes(fact,262144);
            if(List.of("RESERVED","DISPATCHED").contains(state))requireCurrent();
            tx.executeWithoutResult(status->{var original=repository.run(owner.scope(),owner.id(),true).orElseThrow();if(!original.asyncJobId().equals(captured.jobId())||!original.commandDigest().equals(owner.commandDigest()))throw new IllegalStateException("TOOL_DEBUG_NATIVE_OWNER_CHANGED");
                var existing=nativeCall(identity);var now=clock.instant();repository.associateNative(new NativeCall(existing.map(NativeCall::id).orElseGet(ids),owner.scope(),owner.id(),identity,kind,nativeId,state,fact,existing.map(NativeCall::executionReference).orElse(executionReference()),existing.map(NativeCall::createdAt).orElse(now),now));});
        }
    }
    private Optional<Artifact> source(SecurityContext current,ToolDebugScope scope,Session session,String fileCode,Long inputArtifactId,ToolDebugOperation.Capability capability){
        if("FILE".equals(capability.inputKind())){
            if(inputArtifactId!=null&&fileCode!=null)throw new IllegalArgumentException("TOOL_DEBUG_INPUT_SELECTION_CONFLICT");
            Artifact artifact;
            if(inputArtifactId!=null){
                ToolDebugAuthorization.http(current,ToolDebugAuthorization.READ);artifact=repository.artifact(scope,inputArtifactId).filter(v->v.runId()!=null).orElseThrow(()->new SecurityException("TOOL_DEBUG_INPUT_NOT_OWNED"));
                if(repository.run(scope,artifact.runId(),false).orElseThrow().referencesReleasedAt()!=null)throw new SecurityException("TOOL_DEBUG_INPUT_EXPIRED");
            }else{
                if(fileCode==null||fileCode.isBlank())throw new IllegalArgumentException("TOOL_DEBUG_FILE_REQUIRED");artifact=repository.sessionInput(scope,session.id(),fileCode).orElseThrow(()->new SecurityException("TOOL_DEBUG_INPUT_NOT_OWNED"));
            }
            if(!capability.contentTypes().contains(artifact.contentType())||artifact.sizeBytes()>capability.maximumInputBytes())throw new IllegalArgumentException("TOOL_DEBUG_INPUT_POLICY_CHANGED");return Optional.of(artifact);
        }
        if(fileCode!=null||inputArtifactId!=null)throw new IllegalArgumentException("TOOL_DEBUG_UNEXPECTED_FILE");return Optional.empty();
    }
    private Session liveSession(ToolDebugScope scope,Long id,boolean lock){var value=repository.session(scope,id,lock).orElseThrow(()->new SecurityException("TOOL_DEBUG_SESSION_UNAVAILABLE"));if(!value.expiresAt().isAfter(clock.instant()))throw new IllegalStateException("TOOL_DEBUG_SESSION_EXPIRED");return value;}
    private static Run same(Run run,String digest){if(!digest.equals(run.command().path("requestDigest").asString()))throw new IllegalStateException("TOOL_DEBUG_IDEMPOTENCY_CONFLICT");return run;}
    private static void requireSupported(ToolDebugOperation.Capability c,String digest){if(!c.supported())throw new IllegalArgumentException(c.unavailableReason());if(!c.implementationDigest().equals(digest))throw new IllegalStateException("TOOL_DEBUG_IMPLEMENTATION_CHANGED");}
    private static ToolDebugScope jobScope(AsyncJob job){if(job.requestedBy().actorType()!=PrincipalType.SYS_USER||job.executionScope()!=ExecutionScope.APP)throw new SecurityException("TOOL_DEBUG_JOB_REQUESTER_INVALID");return new ToolDebugScope(job.tenantId(),job.sourceAppId(),job.requestedBy().actorId());}
    private static Long jobRunId(AsyncJob job){try{return Long.valueOf((String)job.payload().get("runId"));}catch(RuntimeException invalid){throw new IllegalStateException("TOOL_DEBUG_JOB_PAYLOAD_INVALID");}}
    private void requireJob(Run run,AsyncJob captured,AsyncJob actual,boolean active){
        if(!run.scope().equals(jobScope(actual))||!run.asyncJobId().equals(actual.jobId())||!JOB_TYPE.equals(actual.jobType())||!BIZ_TYPE.equals(actual.bizType())||!run.id().toString().equals(actual.bizId())||!run.id().equals(jobRunId(actual))||!run.commandDigest().equals(actual.payload().get("commandDigest"))||actual.attempts()!=captured.attempts()||!actual.jobId().equals(captured.jobId())||actual.timeoutAt()==null||!actual.timeoutAt().equals(run.deadline())
                ||active&&(actual.status()!=AsyncJobStatus.RUNNING||actual.cancellationRequestedAt()!=null||!run.deadline().isAfter(clock.instant())))throw new IllegalStateException("TOOL_DEBUG_JOB_FENCE_CHANGED");
    }
    static Run change(Run r,State state,Instant start,Instant finish,String error,Long output,int attempt,Instant retention,Instant released,Long cleanup){return new Run(r.id(),r.scope(),r.sessionId(),r.toolCode(),r.toolVersion(),r.implementationDigest(),r.idempotencyKey(),r.command(),r.commandDigest(),r.asyncJobId(),state,r.createdAt(),r.deadline(),start,finish,error,output,attempt,r.versionNo()+1,retention,released,cleanup,r.inputArtifactId(),r.localRecoveryAttempts());}
    private void update(Run before,Run after){if(!repository.updateRun(before,after))throw new IllegalStateException("TOOL_DEBUG_RUN_STATE_CONFLICT");}
    private static long executionLimit(JsonNode execution,String key,int ceiling){
        var limits=execution.path("_frozenLimits");if(limits.isMissingNode())return ceiling;
        var value=limits.path(key);if(!limits.isObject()||!value.isIntegralNumber()||!value.canConvertToLong()||value.longValue()<1)throw new IllegalArgumentException("TOOL_DEBUG_FROZEN_LIMIT_INVALID");
        return Math.min(ceiling,value.longValue());
    }
    private static void requireObject(JsonNode node){if(node==null||!node.isObject())throw new IllegalArgumentException("TOOL_DEBUG_OBJECT_REQUIRED");}
    private static boolean isUnknown(Throwable failure){for(Throwable c=failure;c!=null;c=c.getCause())if(c instanceof io.saasforge.fileparsing.port.tooldebug.ToolDebugToolFailure typed && typed.kind()==io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.FailureKind.UNKNOWN || c.getMessage()!=null&&(c.getMessage().contains("OUTCOME_UNKNOWN")||c.getMessage().equals("TOOL_DEBUG_NATIVE_UNKNOWN")))return true;return false;}
    private static String safeCode(RuntimeException failure){String code=failure instanceof io.saasforge.error.ApplicationException application?application.errorCode():failure.getMessage();return code!=null&&code.matches("[A-Z][A-Z0-9_]{0,127}")?code:"TOOL_DEBUG_EXECUTION_FAILED";}
    private static void outside(){if(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("TOOL_DEBUG_IO_REQUIRES_NO_TRANSACTION");}
}

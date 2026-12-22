package io.saasforge.fileparsing.application.debug;

import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.CaseState;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Run;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.RunCase;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.RunState;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/** Native Run/Job admission and read authority. Preparation does storage IO before the atomic owner transaction. */
public final class FileParseDebugRunService {
    public static final Duration DEADLINE = Duration.ofMinutes(30);
    public static final int MAXIMUM_BYTES = (int) FileParseDebugRecords.MAXIMUM_OUTPUT_BYTES;
    private final FileParseDebugRepository repository;
    private final FileParseDebugCaseService cases;
    private final FileParseDebugPlanFactory plans;
    private final FileParseDebugSourceService sources;
    private final FileParseDebugReferenceService references;
    private final FileParseDebugReuseService reuse;
    private final FileParseDebugOutputService outputs;
    private final AsyncJobService jobs;
    private final AsyncJobControlService controls;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;
    private final Clock clock;
    private final Supplier<Long> ids;
    public FileParseDebugRunService(FileParseDebugRepository repository, FileParseDebugCaseService cases,
            FileParseDebugPlanFactory plans, FileParseDebugSourceService sources, FileParseDebugReferenceService references,
            FileParseDebugReuseService reuse, FileParseDebugOutputService outputs, AsyncJobService jobs,
            AsyncJobControlService controls, TransactionTemplate transactions, ObjectMapper json, Clock clock, Supplier<Long> ids) {
        this.repository=repository; this.cases=cases; this.plans=plans; this.sources=sources; this.references=references;
        this.reuse=reuse; this.outputs=outputs; this.jobs=jobs; this.controls=controls; this.transactions=transactions;
        this.json=json; this.clock=clock; this.ids=ids;
    }
    public static final class Prepared {
        private final Scope scope;
        private final Long requestedBy;
        private final FileParseDebugRunCommands.Submit command;
        private final List<FileParseDebugPlanFactory.Prepared> sources;
        private final JsonNode frozen;
        private Prepared(Scope scope, Long requestedBy, FileParseDebugRunCommands.Submit command,
                List<FileParseDebugPlanFactory.Prepared> sources, JsonNode frozen) {
            this.scope=scope; this.requestedBy=requestedBy; this.command=command; this.sources=List.copyOf(sources); this.frozen=frozen.deepCopy();
        }
    }
    public Prepared prepare(SecurityContext current, FileParseDebugRunCommands.Submit command) {
        outside(); var scope=requireUser(current); var prepared=new ArrayList<FileParseDebugPlanFactory.Prepared>();
        var frozenCases=new ArrayList<FileParseDebugPlan.Case>();
        for (var selection:command.cases()) {
            var revision=cases.revision(current,selection.revisionId());
            if (repository.findCase(scope,revision.caseId()).orElseThrow().archived() || repository.isRevisionRetired(scope,revision.revisionId()))
                throw new IllegalStateException("DEBUG_REVISION_UNAVAILABLE");
            cases.readExpected(current,revision.revisionId());
            var body=plans.prepareRevisionHttp(current,selection.revisionId(),command.mode(),selection.targets());
            prepared.add(body); frozenCases.add(new FileParseDebugPlan.Case(frozenCases.size(),selection.revisionId(),body.plans()));
        }
        var frozen=json.createObjectNode(); frozen.put("version",1); frozen.put("commandDigest",commandDigest(command));
        frozen.set("cases",json.valueToTree(frozenCases));
        frozen.set("policy",json.valueToTree(Map.of("deadlineSeconds",DEADLINE.toSeconds(),"maximumOutputBytes",MAXIMUM_BYTES,
                "maximumRunBytes",FileParseDebugRecords.MAXIMUM_RUN_BYTES,"retentionSeconds",FileParseDebugRetentionService.RUN_RETENTION.toSeconds())));
        return new Prepared(scope,current.actor().actorId(),command,prepared,frozen);
    }
    public Run submit(SecurityContext current, FileParseDebugRunCommands.Submit command) {
        outside(); var scope=requireUser(current);
        var existing=repository.findByIdempotencyKey(scope,command.idempotencyKey());
        if (existing.isPresent()) return same(current,existing.get(),commandDigest(command),null);
        return submit(current,prepare(current,command));
    }
    public Run submit(SecurityContext current, Prepared prepared) {
        outside(); var scope=requireUser(current);
        if (!scope.equals(prepared.scope) || !current.actor().actorId().equals(prepared.requestedBy)) throw new SecurityException("DEBUG_PREPARATION_OWNER_CHANGED");
        try {
            return transactions.execute(status -> {
                var existing=repository.findByIdempotencyKey(scope,prepared.command.idempotencyKey());
                if (existing.isPresent()) throw new DuplicateKeyException("DEBUG_ADMISSION_ALREADY_EXISTS");
                var run=create(current,prepared.command.idempotencyKey(),prepared.command.mode(),prepared.frozen,null,0);
                for (int i=0;i<prepared.command.cases().size();i++) repository.insertRunCase(new RunCase(ids.get(),scope,run.runId(),i,
                        prepared.command.cases().get(i).revisionId(),CaseState.PENDING,0,null,null,null,null,null,null,null,0,null,null));
                references.acquireAdmission(current,run.runId());
                prepared.sources.forEach(value -> plans.revalidatePrepared(current,value));
                return repository.findRun(scope,run.runId()).orElseThrow();
            });
        } catch (DuplicateKeyException conflict) {
            return repository.findByIdempotencyKey(scope,prepared.command.idempotencyKey())
                    .map(value -> same(current,value,commandDigest(prepared.command),null)).orElseThrow(() -> conflict);
        }
    }
    public Run resume(SecurityContext current, Long previousRunId, FileParseDebugRunCommands.Resume command) {
        outside(); var scope=requireUser(current);
        var existing=repository.findByIdempotencyKey(scope,command.idempotencyKey());
        if (existing.isPresent()) return same(current,existing.get(),null,previousRunId);
        var previous=query(current,previousRunId);
        var prepared=reuse.prepare(current,previousRunId,MAXIMUM_BYTES);
        try {
            return transactions.execute(status -> {
                var run=create(current,command.idempotencyKey(),previous.mode(),previous.frozenDefinition(),previousRunId,previous.reuseDepth()+1);
                var caseIds=java.util.stream.IntStream.range(0,run.caseCount()).mapToObj(i -> ids.get()).toList();
                reuse.admit(current,prepared,run.runId(),caseIds); return repository.findRun(scope,run.runId()).orElseThrow();
            });
        } catch (DuplicateKeyException conflict) {
            return repository.findByIdempotencyKey(scope,command.idempotencyKey()).map(value -> same(current,value,null,previousRunId)).orElseThrow(() -> conflict);
        }
    }
    private Run create(SecurityContext current,String key,FileParseDebugRecords.Mode mode,JsonNode frozen,Long previous,int depth) {
        var scope=requireUser(current); Long id=ids.get(); String digest=CanonicalJson.sha256Hex(frozen);
        long seconds=frozen.path("policy").path("deadlineSeconds").asLong();
        if (seconds<1 || seconds>DEADLINE.toSeconds()) throw new IllegalArgumentException("DEBUG_FROZEN_DEADLINE_INVALID");
        var deadline=Duration.ofSeconds(seconds);
        var job=jobs.submit(new SubmitAsyncJobCommand(scope.tenantId(),scope.sourceAppId(),FileParseDebugExecutionOwner.JOB_TYPE,
                FileParseDebugExecutionOwner.BIZ_TYPE,id.toString(),Map.of("runId",id.toString(),"frozenDigest",digest,"mediaIdentityContractVersion",1,
                        "workloadClass","HEAVY"),3,"file-parse-debug:"+id,AsyncJobTriggerMode.SCHEDULED,0,deadline),
                new AsyncJobRequester(PrincipalType.SYS_USER,current.actor().actorId()));
        var run=new Run(id,scope,mode,RunState.PENDING,key,digest,frozen,current.actor().actorId(),job.jobId(),previous,depth,0,
                frozen.path("cases").size(),0,0,0,0,0,job.createdAt(),job.timeoutAt(),null,null,null);
        repository.insertRun(run); return run;
    }
    private Run same(SecurityContext current,Run value,String digest,Long previous) {
        if (!value.requestedBy().equals(current.actor().actorId()) || !Objects.equals(value.resumeFromRunId(),previous)
                || digest!=null && !digest.equals(value.frozenDefinition().path("commandDigest").asString()))
            throw new IllegalStateException("DEBUG_IDEMPOTENCY_CONFLICT");
        return query(current,value.runId());
    }
    public Run query(SecurityContext current,Long id) {
        var run=repository.findRun(requireUser(current),id).orElseThrow();
        for (var item:repository.pageRunCases(run.scope(),id,0,100)) {
            var material=outputs.material(run,item.runCaseId());
            sources.revalidateHistoricalHttp(current,material.source(),material.targets());
        }
        return run;
    }
    public record MetadataSnapshot(Run run,List<RunCase> cases) {
        public MetadataSnapshot { cases=List.copyOf(cases); }
    }
    public MetadataSnapshot metadataSnapshot(SecurityContext current,Long id) {
        var run=repository.findRun(requireUser(current),id).orElseThrow();
        return metadataSnapshot(run,sources.metadataRead(current),new java.util.HashMap<>());
    }
    public Run metadataRun(SecurityContext current,Long id) { return metadataSnapshot(current,id).run(); }
    public List<RunCase> metadataCases(SecurityContext current,Long id) { return metadataSnapshot(current,id).cases(); }
    private MetadataSnapshot metadataSnapshot(Run run,FileParseDebugMetadataRead read,Map<Long,FileParseDebugRecords.Revision> loaded) {
        var values=repository.pageRunCases(run.scope(),run.runId(),0,100);
        if (values.size()!=run.caseCount() || values.stream().map(RunCase::caseOrder).distinct().count()!=run.caseCount())
            throw new IllegalArgumentException("DEBUG_FROZEN_PLAN_INVALID");
        var index=FileParseDebugPlan.frozenCases(run);
        for (var item:values) {
            var revision=loaded.get(item.revisionId());
            if (revision==null) {
                revision=repository.findRevision(run.scope(),item.revisionId()).orElseThrow();
                if (loaded.size()<10 && revision.sourceSelection().toString().length()<=200_000) loaded.put(item.revisionId(),revision);
            }
            var selected=index.require(item,revision);
            var source=read.source(revision,cases::frozen);
            for (var plan:selected.plans()) for (Long artifactId:plan.artifactIds())
                if (source.pinDependencies().stream().noneMatch(pin -> pin.kind()==FileParseDebugRecords.DependencyKind.ARTIFACT
                        && pin.sourceRequestId().equals(plan.sourceRequestId()) && pin.dependencyId().equals(artifactId)))
                    throw new IllegalArgumentException("DEBUG_FROZEN_PLAN_INVALID");
            read.authorize(source,selected.plans().stream().map(FileParseDebugPlan::target).distinct().toList(),true);
        }
        return new MetadataSnapshot(run,values);
    }
    /** Filtered database offset page; authority and native bindings, without source body/execution closure reads. */
    public List<Run> page(SecurityContext current,int offset,int limit) {
        var scope=requireUser(current); var read=sources.metadataRead(current);
        var loaded=new java.util.HashMap<Long,FileParseDebugRecords.Revision>();
        return repository.pageRuns(scope,offset,limit).stream().filter(run -> {
            try { metadataSnapshot(run,read,loaded); return true; } catch (SecurityException denied) { return false; }
        }).toList();
    }
    public List<RunCase> cases(SecurityContext current,Long id) {
        var run=query(current,id); return repository.pageRunCases(run.scope(),id,0,100);
    }
    public byte[] read(SecurityContext current,Long runId,Long runCaseId,boolean diff) {
        query(current,runId); return outputs.read(current,runId,runCaseId,diff,MAXIMUM_BYTES);
    }
    public Run cancel(SecurityContext current,Long id) {
        var run=query(current,id);
        transactions.executeWithoutResult(status -> {
            var materials=repository.pageRunCases(run.scope(),id,0,100).stream().map(item -> outputs.material(run,item.runCaseId())).toList();
            repository.lockSourceRequests(run.scope(),materials.stream().map(value -> value.revision().sourceRequestId()).toList());
            materials.stream().map(value -> value.revision().caseId()).distinct().sorted().forEach(caseId -> repository.lockCase(run.scope(),caseId).orElseThrow());
            repository.lockRun(run.scope(),id).orElseThrow();
            materials.forEach(value -> sources.requireMetadataFreshInTransaction(current,value.source(),value.targets()));
            if (repository.cancel(run.scope(),id,current.actor().actorId(),clock.instant())) controls.cancel(run.scope().tenantId(),run.scope().sourceAppId(),run.asyncJobId());
        });
        return repository.findRun(run.scope(),id).orElseThrow();
    }
    private String commandDigest(FileParseDebugRunCommands.Submit command) { return CanonicalJson.sha256Hex(json.valueToTree(Map.of("mode",command.mode(),"cases",command.cases()))); }
    static Scope requireUser(SecurityContext current) {
        io.saasforge.fileparsing.application.security.FileParseHttpUserContexts.requireSession(current, "DEBUG_SYS_USER_SESSION_REQUIRED");
        return new Scope(current.tenantId(),current.appId());
    }
    private static void outside() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("DEBUG_PREPARE_OUTSIDE_TRANSACTION");
    }
}

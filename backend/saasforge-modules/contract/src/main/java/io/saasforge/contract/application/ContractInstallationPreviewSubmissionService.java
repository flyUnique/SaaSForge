package io.saasforge.contract.application;

import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.contract.port.ContractInstallationPreviewRepository;
import io.saasforge.contract.port.ContractInstallationPreviewRepository.Request;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.SecurityContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** A real preview request/job, without implying validation, rendered bytes or publication readiness. */
public final class ContractInstallationPreviewSubmissionService {
    public static final String JOB_TYPE="contract_installation_preview";
    public static final String BIZ_TYPE="CONTRACT_INSTALLATION_PREVIEW";
    public record Submission(Long requestId,Long jobId,String inputDigest,Instant expiresAt) { }
    private final ContractTemplateInstallationService contracts;
    private final ContractInstallationPreviewRepository requests;
    private final AsyncJobService jobs;
    private final AsyncJobRepository jobRepository;
    private final TransactionOperations transactions;
    private final Supplier<Long> ids;
    private final Clock clock;
    public ContractInstallationPreviewSubmissionService(ContractTemplateInstallationService contracts,ContractInstallationPreviewRepository requests,
            AsyncJobService jobs,AsyncJobRepository jobRepository,TransactionOperations transactions,Supplier<Long> ids,Clock clock) {
        this.contracts=Objects.requireNonNull(contracts);this.requests=Objects.requireNonNull(requests);this.jobs=Objects.requireNonNull(jobs);
        this.jobRepository=Objects.requireNonNull(jobRepository);this.transactions=Objects.requireNonNull(transactions);this.ids=Objects.requireNonNull(ids);this.clock=Objects.requireNonNull(clock);
    }
    public Submission submit(SecurityContext original,ContractTemplateInstallationService.Prepared prepared,
            io.saasforge.metadata.installation.NativeExecutionFence fence) {
        return submitTarget(original,prepared,ContractInstallationPreviewRepository.Purpose.INSTALL,fence);
    }
    public Submission submitRestoration(SecurityContext original,ContractTemplateInstallationService.Prepared prepared,
            io.saasforge.metadata.installation.NativeExecutionFence fence) {
        return submitTarget(original,prepared,ContractInstallationPreviewRepository.Purpose.RESTORE_PUBLISHED,fence);
    }
    private Submission submitTarget(SecurityContext original,ContractTemplateInstallationService.Prepared prepared,ContractInstallationPreviewRepository.Purpose purpose,
            io.saasforge.metadata.installation.NativeExecutionFence fence) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Preview submission requires an independent transaction boundary");
        contracts.previewTarget(original,prepared,purpose);
        return Objects.requireNonNull(transactions.execute(status -> {
            fence.requireCurrent(true);
            contracts.lock(original,prepared);var target=contracts.previewTarget(original,prepared,purpose);
            var dependencies=requests.dependenciesDigest(target.definition());var content=contracts.contentDigest(target.definition());
            var input=ContractInstallationPreviewInputs.calculate(original,prepared.versionId(),purpose,target.version().id(),target.publicationActionId(),target.baselineDigest(),content,dependencies);
            var now=clock.instant();var current=requests.current(original.appId(),prepared.versionId(),input,now);
            if (current.isPresent()) {
                var request=current.orElseThrow();verifyJob(original,request);return submission(request);
            }
            var id=ids.get();if (id==null || id<=0) throw changed();
            var request=new Request(id,original.appId(),prepared.versionId(),original.tenantId(),original.actor().actorId(),original.sessionId(),
                    purpose,target.version().id(),target.publicationActionId(),input,target.baselineDigest(),content,dependencies,now,now.plusSeconds(600),null);
            requests.insert(request);
            var job=jobs.submit(new SubmitAsyncJobCommand(original.tenantId(),original.appId(),JOB_TYPE,BIZ_TYPE,id.toString(),
                    Map.of("previewRequestId",id.toString(),"inputDigest",input),3,"ctip-"+id,AsyncJobTriggerMode.SCHEDULED,0,Duration.ofMinutes(5),null,false,ExecutionScope.APP),
                    new AsyncJobRequester(original.actor().actorType(),original.actor().actorId()));
            requests.attachJob(request,job);
            var persisted=requests.find(original.appId(),id).orElseThrow(ContractInstallationPreviewSubmissionService::changed);
            verifyJob(original,persisted);return submission(persisted);
        }));
    }
    private void verifyJob(SecurityContext original,Request request) {
        var job=jobRepository.findById(original.tenantId(),original.appId(),request.jobId()).orElseThrow(ContractInstallationPreviewSubmissionService::changed);
        if (!request.sessionId().equals(original.sessionId()) || !request.requestedBy().equals(original.actor().actorId())
                || !JOB_TYPE.equals(job.jobType()) || !BIZ_TYPE.equals(job.bizType()) || !request.id().toString().equals(job.bizId())
                || !job.payload().equals(Map.of("previewRequestId",request.id().toString(),"inputDigest",request.inputDigest()))
                || !job.requestedBy().equals(new AsyncJobRequester(original.actor().actorType(),original.actor().actorId()))) throw changed();
    }
    private static Submission submission(Request request) { return new Submission(request.id(),request.jobId(),request.inputDigest(),request.expiresAt()); }
    private static IllegalStateException changed() { return new IllegalStateException("CONTRACT_INSTALLATION_PREVIEW_CHANGED"); }
}

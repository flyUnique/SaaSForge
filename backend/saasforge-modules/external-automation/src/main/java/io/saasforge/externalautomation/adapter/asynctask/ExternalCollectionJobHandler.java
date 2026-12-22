package io.saasforge.externalautomation.adapter.asynctask;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.error.ErrorType;
import io.saasforge.externalautomation.application.ExternalAutomationException;
import io.saasforge.externalautomation.application.ExternalCollectionJobPayload;
import io.saasforge.externalautomation.core.ExternalSiteAccount;
import io.saasforge.externalautomation.port.ExternalAccountLockRegistry;
import io.saasforge.externalautomation.port.ExternalAutomationCredentialLease;
import io.saasforge.externalautomation.port.ExternalAutomationCredentialLeaseCodec;
import io.saasforge.externalautomation.port.ExternalAutomationExecutionRequest;
import io.saasforge.externalautomation.port.ExternalAutomationInvocationOutcome;
import io.saasforge.externalautomation.port.ExternalAutomationInvocationPort;
import io.saasforge.externalautomation.port.ExternalAccountCredentialPort;
import io.saasforge.externalautomation.port.ExternalSiteAccountRepository;

import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;

public final class ExternalCollectionJobHandler implements AsyncJobHandler {

    public static final String JOB_TYPE = "external-collection";

    private final ExternalAutomationInvocationPort orchestrator;
    private final ExternalSiteAccountRepository accountRepository;
    private final ExternalAccountCredentialPort credentials;
    private final ExternalAutomationCredentialLeaseCodec credentialLeaseCodec;
    private final ExternalAccountLockRegistry lockRegistry;
    private final Clock clock;
    private final io.saasforge.externalautomation.application.ExternalAutomationJobResultProcessor resultProcessor;

    public ExternalCollectionJobHandler(
            ExternalAutomationInvocationPort orchestrator,
            ObjectMapper objectMapper,
            ExternalSiteAccountRepository accountRepository,
            ExternalAccountCredentialPort credentials,
            ExternalAutomationCredentialLeaseCodec credentialLeaseCodec,
            ExternalAccountLockRegistry lockRegistry,
            Clock clock
    ) {
        this(orchestrator, objectMapper, accountRepository, credentials, credentialLeaseCodec, lockRegistry, clock,
                new ExternalCollectionJobResultProcessor(credentials));
    }
    public ExternalCollectionJobHandler(
            ExternalAutomationInvocationPort orchestrator, ObjectMapper objectMapper,
            ExternalSiteAccountRepository accountRepository, ExternalAccountCredentialPort credentials,
            ExternalAutomationCredentialLeaseCodec credentialLeaseCodec, ExternalAccountLockRegistry lockRegistry,
            Clock clock, io.saasforge.externalautomation.application.ExternalAutomationJobResultProcessor resultProcessor
    ) {
        this.orchestrator = Objects.requireNonNull(orchestrator, "orchestrator must not be null");
        Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.accountRepository = Objects.requireNonNull(accountRepository, "accountRepository must not be null");
        this.credentials = Objects.requireNonNull(credentials, "credentials must not be null");
        this.credentialLeaseCodec = Objects.requireNonNull(credentialLeaseCodec, "credentialLeaseCodec must not be null");
        this.lockRegistry = Objects.requireNonNull(lockRegistry, "lockRegistry must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.resultProcessor = Objects.requireNonNull(resultProcessor, "resultProcessor must not be null");
    }

    @Override
    public String jobType() {
        return JOB_TYPE;
    }

    @Override
    public AsyncJobResult handle(AsyncJob job) {
        ExternalCollectionJobPayload payload = ExternalCollectionJobPayload.from(job);
        if (payload.credentialRequired()) {
            return handleCredentialRequiredCollection(job, payload);
        }
        return invokeCollection(job, payload, null, UUID.randomUUID().toString());
    }

    private AsyncJobResult handleCredentialRequiredCollection(AsyncJob job, ExternalCollectionJobPayload payload) {
        Long accountId = payload.accountId();
        if (!lockRegistry.tryLock(accountId)) {
            return AsyncJobResult.failure("external account is busy");
        }
        try {
            ExternalSiteAccount account = accountRepository.findById(job.sourceAppId(), job.tenantId(), accountId)
                    .filter(accountRow -> job.sourceAppId().equals(accountRow.appId()) && job.tenantId().equals(accountRow.tenantId()))
                    .orElseThrow(() -> new ExternalAutomationException(ErrorType.NOT_FOUND, "EXTERNAL_SITE_ACCOUNT_NOT_FOUND", "external site account not found"));
            if (!payload.siteCode().equals(account.siteCode())) {
                return AsyncJobResult.permanentFailure("EXTERNAL_ACCOUNT_SITE_MISMATCH");
            }
            try {
                account.requireActive();
            } catch (IllegalStateException ex) {
                return AsyncJobResult.permanentFailure("EXTERNAL_ACCOUNT_NOT_ACTIVE");
            }
            if (!payload.identity().equals(credentials.current(account))) {
                return AsyncJobResult.permanentFailure("EXTERNAL_CREDENTIAL_VERSION_SUPERSEDED");
            }
            String nonce = UUID.randomUUID().toString();
            if(!account.credentialAssociation().isVerifiedFor(payload.identity()))return AsyncJobResult.permanentFailure("EXTERNAL_CREDENTIAL_NOT_VERIFIED");
            try(var material=credentials.openForJob(job,account,payload.identity())) {
                var binding=ExternalAutomationExecutionRequest.CredentialBinding.from(account.accountId().toString(),material.identity(),
                        encodeLease(new ExternalAutomationCredentialLease(job.sourceAppId(),job.tenantId(),job.jobId().toString(),account.accountId().toString(),material.identity(),material.credentialJson(),null,null,material.deadline().getEpochSecond(),nonce)));
                material.admit();
                return invokeCollection(job,payload,binding,nonce);
            }
        } finally {
            lockRegistry.unlock(accountId);
        }
    }

    private AsyncJobResult invokeCollection(
            AsyncJob job,
            ExternalCollectionJobPayload payload,
            ExternalAutomationExecutionRequest.CredentialBinding credentialBinding,
            String nonce
    ) {
        ExternalAutomationInvocationOutcome outcome = orchestrator.invoke(job, ExternalAutomationExecutionRequest.collection(
                job.jobId().toString(),
                payload.siteCode(),
                payload.operationCode(),
                payload.operationVersion(),
                credentialBinding,
                nonce,
                payload.parameters(),
                payload.executionOptions()
        ));
        return ExternalAutomationInvocationOutcomeMapper.map(outcome, result -> resultProcessor.process(job, result));
    }

    private String encodeLease(ExternalAutomationCredentialLease lease) {
        return credentialLeaseCodec.encode(lease);
    }

}

package io.saasforge.externalautomation.adapter.asynctask;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.error.ErrorType;
import io.saasforge.externalautomation.application.ExternalAccountVerificationJobPayload;
import io.saasforge.externalautomation.application.ExternalAuthChallengeService;
import io.saasforge.externalautomation.application.ExternalAutomationException;
import io.saasforge.externalautomation.core.ExternalSiteAccount;
import io.saasforge.externalautomation.core.ExternalSiteAccountStatus;
import io.saasforge.externalautomation.port.ExternalAccountLockRegistry;
import io.saasforge.externalautomation.port.ExternalAutomationCredentialLease;
import io.saasforge.externalautomation.port.ExternalAutomationCredentialLeaseCodec;
import io.saasforge.externalautomation.port.ExternalAutomationManualReviewQueue;
import io.saasforge.externalautomation.port.ExternalAutomationExecutionRequest;
import io.saasforge.externalautomation.port.ExternalAutomationInvocationPort;
import io.saasforge.externalautomation.port.ExternalAutomationInvocationOutcome;
import io.saasforge.externalautomation.port.ExternalAccountCredentialPort;
import io.saasforge.externalautomation.port.ExternalSiteAccountRepository;

import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class ExternalAccountVerifyJobHandler implements AsyncJobHandler {

    public static final String JOB_TYPE = "external-account-verify";

    private final ExternalSiteAccountRepository accountRepository;
    private final ExternalAutomationInvocationPort orchestrator;
    private final ExternalAuthChallengeService challengeService;
    private final ExternalAccountCredentialPort credentials;
    private final ExternalAutomationCredentialLeaseCodec credentialLeaseCodec;
    private final ExternalAccountLockRegistry lockRegistry;
    private final Clock clock;
    private final io.saasforge.externalautomation.application.ExternalAutomationJobResultProcessor resultProcessor;

    public ExternalAccountVerifyJobHandler(
            ExternalSiteAccountRepository accountRepository,
            ExternalAutomationInvocationPort orchestrator,
            ExternalAuthChallengeService challengeService,
            ExternalAccountCredentialPort credentials,
            ExternalAutomationCredentialLeaseCodec credentialLeaseCodec,
            ObjectMapper objectMapper,
            ExternalAutomationManualReviewQueue manualReviewQueue,
            ExternalAccountLockRegistry lockRegistry,
            Clock clock,
            int checkpointMaxBytes
    ) {
        this(accountRepository, orchestrator, challengeService, credentials, credentialLeaseCodec, objectMapper,
                manualReviewQueue, lockRegistry, clock, checkpointMaxBytes,
                new ExternalAccountVerifyJobResultProcessor(accountRepository, challengeService, manualReviewQueue, clock, checkpointMaxBytes, credentials));
    }

    public ExternalAccountVerifyJobHandler(
            ExternalSiteAccountRepository accountRepository, ExternalAutomationInvocationPort orchestrator,
            ExternalAuthChallengeService challengeService, ExternalAccountCredentialPort credentials,
            ExternalAutomationCredentialLeaseCodec credentialLeaseCodec, ObjectMapper objectMapper,
            ExternalAutomationManualReviewQueue manualReviewQueue, ExternalAccountLockRegistry lockRegistry,
            Clock clock, int checkpointMaxBytes, io.saasforge.externalautomation.application.ExternalAutomationJobResultProcessor resultProcessor
    ) {
        this.accountRepository = Objects.requireNonNull(accountRepository, "accountRepository must not be null");
        this.orchestrator = Objects.requireNonNull(orchestrator, "orchestrator must not be null");
        this.challengeService = Objects.requireNonNull(challengeService, "challengeService must not be null");
        this.credentials = Objects.requireNonNull(credentials, "credentials must not be null");
        this.credentialLeaseCodec = Objects.requireNonNull(credentialLeaseCodec, "credentialLeaseCodec must not be null");
        Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        Objects.requireNonNull(manualReviewQueue, "manualReviewQueue must not be null");
        this.lockRegistry = Objects.requireNonNull(lockRegistry, "lockRegistry must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        if (checkpointMaxBytes < 1) {
            throw new IllegalArgumentException("checkpointMaxBytes must be positive");
        }
        this.resultProcessor = Objects.requireNonNull(resultProcessor, "resultProcessor must not be null");
    }

    @Override
    public String jobType() {
        return JOB_TYPE;
    }

    @Override
    public AsyncJobResult handle(AsyncJob job) {
        ExternalAccountVerificationJobPayload payload = ExternalAccountVerificationJobPayload.from(job);
        Long accountId = payload.accountId();
        if (!lockRegistry.tryLock(accountId)) {
            return AsyncJobResult.failure("external account is busy");
        }
        try {
            ExternalSiteAccount account = accountRepository.findById(job.sourceAppId(), job.tenantId(), accountId)
                    .filter(accountRow -> job.sourceAppId().equals(accountRow.appId()) && job.tenantId().equals(accountRow.tenantId()))
                    .orElseThrow(() -> new ExternalAutomationException(ErrorType.NOT_FOUND, "EXTERNAL_SITE_ACCOUNT_NOT_FOUND", "external site account not found"));
            if (account.status() == ExternalSiteAccountStatus.REVOKED) {
                return AsyncJobResult.permanentFailure("EXTERNAL_ACCOUNT_REVOKED");
            }
            if (!payload.identity().equals(credentials.current(account))) {
                return AsyncJobResult.permanentFailure("EXTERNAL_CREDENTIAL_VERSION_SUPERSEDED");
            }
            Optional<ExternalAuthChallengeService.ExternalAuthResponse> input = Optional.ofNullable(
                    challengeService.consumeAnsweredResponse(job)
            ).orElse(Optional.empty());
            String nonce = UUID.randomUUID().toString();
            try(var material=credentials.openForJob(job,account,payload.identity())) {
                ExternalAutomationCredentialLease lease = new ExternalAutomationCredentialLease(job.sourceAppId(),job.tenantId(),job.jobId().toString(),account.accountId().toString(),material.identity(),material.credentialJson(),
                        input.map(ExternalAuthChallengeService.ExternalAuthResponse::checkpoint).orElse(null),input.map(ExternalAuthChallengeService.ExternalAuthResponse::code).orElse(null),material.deadline().getEpochSecond(),nonce);
                var request=ExternalAutomationExecutionRequest.verifyAccount(job.jobId().toString(),account.siteCode(),account.accountId().toString(),material.identity(),encodeLease(lease),nonce);
                material.admit();
                ExternalAutomationInvocationOutcome outcome=orchestrator.invoke(job,request);
                return mapInvocationOutcome(job,outcome);
            }
        } finally {
            lockRegistry.unlock(accountId);
        }
    }

    private AsyncJobResult mapInvocationOutcome(AsyncJob job, ExternalAutomationInvocationOutcome outcome) {
        return ExternalAutomationInvocationOutcomeMapper.map(outcome, result -> resultProcessor.process(job, result));
    }

    private String encodeLease(ExternalAutomationCredentialLease lease) {
        return credentialLeaseCodec.encode(lease);
    }
}

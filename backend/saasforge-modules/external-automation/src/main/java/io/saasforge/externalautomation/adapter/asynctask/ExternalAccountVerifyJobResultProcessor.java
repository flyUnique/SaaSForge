package io.saasforge.externalautomation.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.error.ErrorType;
import io.saasforge.externalautomation.application.ExternalAccountVerificationJobPayload;
import io.saasforge.externalautomation.application.ExternalAuthChallengeService;
import io.saasforge.externalautomation.application.ExternalAuthChallengeView;
import io.saasforge.externalautomation.application.ExternalAutomationException;
import io.saasforge.externalautomation.application.ExternalAutomationJobResultProcessor;
import io.saasforge.externalautomation.core.ExternalAuthChallengeType;
import io.saasforge.externalautomation.core.ExternalSiteAccount;
import io.saasforge.externalautomation.core.ExternalSiteAccountStatus;
import io.saasforge.externalautomation.port.ExternalAutomationExecutionOutcome;
import io.saasforge.externalautomation.port.ExternalAutomationExecutionResult;
import io.saasforge.externalautomation.port.ExternalAutomationManualReviewQueue;
import io.saasforge.externalautomation.port.ExternalSiteAccountRepository;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

@org.springframework.transaction.annotation.Transactional
public class ExternalAccountVerifyJobResultProcessor implements ExternalAutomationJobResultProcessor {
    private final io.saasforge.externalautomation.port.ExternalAccountCredentialPort credentials;
    private final ExternalSiteAccountRepository accountRepository; private final ExternalAuthChallengeService challengeService;
    private final ExternalAutomationManualReviewQueue manualReviewQueue; private final Clock clock; private final int checkpointMaxBytes;
    public ExternalAccountVerifyJobResultProcessor(ExternalSiteAccountRepository accountRepository, ExternalAuthChallengeService challengeService,
                                                   ExternalAutomationManualReviewQueue manualReviewQueue, Clock clock, int checkpointMaxBytes, io.saasforge.externalautomation.port.ExternalAccountCredentialPort credentials) {
        this.credentials=Objects.requireNonNull(credentials);
        this.accountRepository = Objects.requireNonNull(accountRepository); this.challengeService = Objects.requireNonNull(challengeService);
        this.manualReviewQueue = Objects.requireNonNull(manualReviewQueue); this.clock = Objects.requireNonNull(clock);
        if (checkpointMaxBytes < 1) throw new IllegalArgumentException("checkpointMaxBytes must be positive"); this.checkpointMaxBytes = checkpointMaxBytes;
    }
    @Override public String jobType() { return ExternalAccountVerifyJobHandler.JOB_TYPE; }
    @Override public AsyncJobResult process(AsyncJob job, ExternalAutomationExecutionResult result) {
        ExternalAccountVerificationJobPayload payload = ExternalAccountVerificationJobPayload.from(job);
        ExternalSiteAccount account=credentials.lockAccountAfterJob(job,payload.accountId());
        credentials.requireCurrentExecution(job);
        String unavailable = io.saasforge.externalautomation.application.ExternalCredentialResultGuard.unavailableReason(credentials, account);
        if (unavailable != null) return AsyncJobResult.permanentFailure(unavailable);
        var current=credentials.current(account);
        if(result.credentialIdentity()==null || !result.credentialIdentity().accountId().equals(account.accountId().toString())
                || !result.credentialIdentity().identity().equals(payload.identity()))return AsyncJobResult.permanentFailure("EXTERNAL_RESULT_IDENTITY_MISMATCH");
        if (account.status() == ExternalSiteAccountStatus.REVOKED) {
            return AsyncJobResult.permanentFailure("EXTERNAL_ACCOUNT_REVOKED");
        }
        if (!payload.identity().equals(current)) {
            return AsyncJobResult.permanentFailure("EXTERNAL_CREDENTIAL_VERSION_SUPERSEDED");
        }
        return switch (result.outcome()) {
            case VERIFIED -> { accountRepository.save(account.markVerified(payload.identity(),current,io.saasforge.security.SecurityActor.system(), "async-job:" + job.jobId(), clock.instant())); yield AsyncJobResult.success(Map.of("outcome", ExternalAutomationExecutionOutcome.VERIFIED.name())); }
            case SUCCEEDED, PARTIAL_SUCCEEDED -> AsyncJobResult.success(Map.of("outcome", result.outcome().name()));
            case MFA_REQUIRED -> mfa(job, account, result);
            case CAPTCHA_REQUIRED -> manual(job, account, "CAPTCHA_REQUIRED");
            case AUTHENTICATION_FAILED -> {
                ExternalSiteAccount updated = account.markReauthRequired(io.saasforge.security.SecurityActor.system(), "async-job:" + job.jobId(), clock.instant());
                accountRepository.save(updated);
                yield AsyncJobResult.permanentFailure("EXTERNAL_AUTHENTICATION_FAILED", failurePayload(updated, result));
            }
            case RETRYABLE_FAILURE -> AsyncJobResult.failure("external automation retryable failure");
            case PERMANENT_FAILURE -> AsyncJobResult.permanentFailure(
                    result.message() == null ? "EXTERNAL_AUTOMATION_PERMANENT_FAILURE" : result.message(), failurePayload(account, result));
            case MANUAL_REQUIRED -> manual(job, account, result.message() == null ? "MANUAL_REQUIRED" : result.message());
        };
    }
    private static Map<String, Object> failurePayload(ExternalSiteAccount account, ExternalAutomationExecutionResult result) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("outcome", result.outcome().name()); payload.put("summary", result.summary());
        put(payload, "message", result.message()); put(payload, "siteCode", result.siteCode()); put(payload, "operationCode", result.operationCode());
        put(payload, "operationVersion", result.operationVersion());
        payload.put("externalSiteAccountId", account.accountId().toString()); payload.put("accountStatus", account.status().name());
        return payload;
    }
    private AsyncJobResult mfa(AsyncJob job, ExternalSiteAccount account, ExternalAutomationExecutionResult result) {
        if (result.checkpoint() == null || result.checkpoint().getBytes(StandardCharsets.UTF_8).length > checkpointMaxBytes) return AsyncJobResult.permanentFailure("EXTERNAL_MFA_CHECKPOINT_INVALID");
        try { ExternalAuthChallengeView challenge = challengeService.createPendingChallenge(job, account.accountId(), credentials.current(account), ExternalAuthChallengeType.SMS, result.checkpoint());
            return AsyncJobResult.waitingForInput("customer MFA required", Map.of("outcome", ExternalAutomationExecutionOutcome.MFA_REQUIRED.name(), "challengeId", challenge.challengeId().toString()));
        } catch (ExternalAutomationException ex) { if (!"EXTERNAL_AUTH_MAX_ATTEMPTS_REACHED".equals(ex.errorCode())) throw ex; return manual(job, account, "MFA_MAX_ATTEMPTS_REACHED"); }
    }
    private static void put(Map<String, Object> payload, String key, Object value) { if (value != null) payload.put(key, value); }
    private AsyncJobResult manual(AsyncJob job, ExternalSiteAccount account, String reason) { manualReviewQueue.open(job.tenantId(), job.sourceAppId(), account.accountId(), job.jobId(), reason); return AsyncJobResult.permanentFailure("MANUAL_REQUIRED", Map.of("outcome", "MANUAL_REQUIRED", "reason", reason, "externalSiteAccountId", account.accountId().toString())); }
}

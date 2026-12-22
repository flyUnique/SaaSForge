package io.saasforge.externalautomation.application;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.error.ErrorType;
import io.saasforge.externalautomation.core.ExternalSiteAccount;
import io.saasforge.externalautomation.port.ExternalSiteAccountRepository;
import io.saasforge.security.PrincipalType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;

@org.springframework.transaction.annotation.Transactional
public class ExternalCollectionTaskService {

    public static final String JOB_TYPE = "external-collection";
    private static final Logger log = LoggerFactory.getLogger(ExternalCollectionTaskService.class);

    private final AsyncJobService asyncJobService;
    private final ExternalOperationRegistry operationRegistry;
    private final ExternalSiteAccountRepository accountRepository;
    private final Duration callbackTimeout;
    private final io.saasforge.externalautomation.port.ExternalAccountCredentialPort credentials;

    public ExternalCollectionTaskService(AsyncJobService jobs,ExternalOperationRegistry registry,ExternalSiteAccountRepository accounts,Duration timeout,
            io.saasforge.externalautomation.port.ExternalAccountCredentialPort credentials) {
        this.asyncJobService=Objects.requireNonNull(jobs);this.operationRegistry=Objects.requireNonNull(registry);this.accountRepository=Objects.requireNonNull(accounts);
        this.callbackTimeout=Objects.requireNonNull(timeout);this.credentials=Objects.requireNonNull(credentials);
    }

    public ExternalCollectionTaskView submit(ExternalCollectionTaskCommand command) {
        if (command.context().actor().actorType() != PrincipalType.SYS_USER) {
            throw new ExternalAutomationAccessDeniedException("external collection requires a system user");
        }
        ExternalOperationDefinition operation = operationRegistry
                .find(command.siteCode(), command.operationCode(), command.operationVersion())
                .orElseThrow(() -> new ExternalAutomationException(
                        ErrorType.BAD_REQUEST,
                        "EXTERNAL_COLLECTION_OPERATION_UNSUPPORTED",
                        "external collection operation is not supported"
                ));
        validatePageSize(command.parameters(), operation);
        validateCaptchaOptions(command.executionOptions(), operation);
        ExternalSiteAccount credentialAccount = credentialAccount(command, operation);
        ExternalCollectionJobPayload payload = new ExternalCollectionJobPayload(
                operation.siteCode(), operation.operationCode(), operation.operationVersion(), operation.operationType(),
                operation.credentialRequired(), credentialAccount == null ? null : credentialAccount.accountId(),
                credentialAccount == null ? null : credentials.current(credentialAccount), command.parameters(), command.executionOptions());
        AsyncJob job = asyncJobService.submit(new SubmitAsyncJobCommand(
                command.context().tenantId(),
                command.context().appId(),
                JOB_TYPE,
                command.bizType(),
                command.bizId(),
                payload.toMap(),
                3,
                command.idempotencyKey(),
                AsyncJobTriggerMode.SCHEDULED,
                0,
                callbackTimeout
        ));
        log.info(
                "externalCollectionSubmitted tenantId={} jobId={} jobStatus={} siteCode={} operationCode={} operationVersion={} operationType={} credentialRequired={} accountId={} bizType={} bizId={} traceId={}",
                command.context().tenantId(),
                job.jobId(),
                job.status(),
                operation.siteCode(),
                operation.operationCode(),
                operation.operationVersion(),
                operation.operationType(),
                operation.credentialRequired(),
                credentialAccount == null ? null : credentialAccount.accountId(),
                command.bizType(),
                command.bizId(),
                command.context().traceId()
        );
        return new ExternalCollectionTaskView(job.jobId(), job.status().name());
    }

    private ExternalSiteAccount credentialAccount(ExternalCollectionTaskCommand command, ExternalOperationDefinition operation) {
        if (!operation.credentialRequired()) {
            return null;
        }
        if (command.externalSiteAccountId() == null) {
            throw new ExternalAutomationException(
                    ErrorType.BAD_REQUEST,
                    "EXTERNAL_COLLECTION_ACCOUNT_REQUIRED",
                    "external site account is required for this operation"
            );
        }
        if (accountRepository == null) {
            throw new ExternalAutomationException(
                    ErrorType.BAD_REQUEST,
                    "EXTERNAL_SITE_ACCOUNT_REPOSITORY_REQUIRED",
                    "external site account repository is required for this operation"
            );
        }
        ExternalSiteAccount account=credentials.lockAccount(command.context().appId(),command.context().tenantId(),command.externalSiteAccountId(),null);
        credentials.requireUsable(account);
        if(!account.credentialAssociation().isVerifiedFor(credentials.current(account)))throw new ExternalAutomationException(ErrorType.CONFLICT,"EXTERNAL_CREDENTIAL_NOT_VERIFIED","current credential identity must be verified");
        if (!operation.siteCode().equals(account.siteCode())) {
            throw new ExternalAutomationException(
                    ErrorType.BAD_REQUEST,
                    "EXTERNAL_COLLECTION_ACCOUNT_SITE_MISMATCH",
                    "external site account does not match operation site"
            );
        }
        try {
            account.requireActive();
        } catch (IllegalStateException ex) {
            throw new ExternalAutomationException(
                    ErrorType.BAD_REQUEST,
                    "EXTERNAL_SITE_ACCOUNT_NOT_ACTIVE",
                    "external site account is not active"
            );
        }
        return account;
    }

    private static void validatePageSize(Map<String, Object> parameters, ExternalOperationDefinition operation) {
        Object value = parameters.get("pageSize");
        if (value == null) {
            return;
        }
        int pageSize = Integer.parseInt(String.valueOf(value));
        if (pageSize < 1 || pageSize > operation.maxPageSize()) {
            throw new ExternalAutomationException(
                    ErrorType.BAD_REQUEST,
                    "EXTERNAL_COLLECTION_PAGE_SIZE_INVALID",
                    "pageSize exceeds operation limit"
            );
        }
    }

    private static void validateCaptchaOptions(Map<String, Object> executionOptions, ExternalOperationDefinition operation) {
        Object captchaMode = executionOptions.get("captchaMode");
        if ("AUTO_SOLVE".equals(String.valueOf(captchaMode)) && !operation.captchaAutoSolveAllowed()) {
            throw new ExternalAutomationException(
                    ErrorType.BAD_REQUEST,
                    "EXTERNAL_COLLECTION_CAPTCHA_AUTO_SOLVE_NOT_ALLOWED",
                    "captcha auto solve is not allowed for this operation"
            );
        }
    }
}

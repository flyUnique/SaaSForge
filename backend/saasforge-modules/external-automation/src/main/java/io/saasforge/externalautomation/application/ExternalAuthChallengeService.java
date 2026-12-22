package io.saasforge.externalautomation.application;

import io.saasforge.externalautomation.core.ExternalAccountOwner;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.error.ErrorType;
import io.saasforge.externalautomation.core.ExternalAuthChallenge;
import io.saasforge.externalautomation.core.ExternalAuthChallengeStatus;
import io.saasforge.externalautomation.core.ExternalAuthChallengeType;
import io.saasforge.externalautomation.port.ExternalAuthChallengeRepository;
import io.saasforge.externalautomation.port.ExternalCredentialCipher;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.List;
import java.util.function.Supplier;

public class ExternalAuthChallengeService {

    private static final Logger log = LoggerFactory.getLogger(ExternalAuthChallengeService.class);

    private final io.saasforge.externalautomation.port.ExternalAccountOwnershipChecker ownershipChecker;
    private final ExternalAuthChallengeRepository repository;
    private final io.saasforge.externalautomation.port.ExternalSiteAccountRepository accounts;
    private final io.saasforge.asynctask.port.AsyncJobRepository jobs;
    private final ExternalCredentialCipher credentialCipher;
    private final io.saasforge.externalautomation.port.ExternalAccountCredentialPort credentials;
    private final Supplier<Long> idSupplier;
    private final Supplier<AsyncJobControlService> jobControlServiceSupplier;
    private final Clock clock;
    private final Duration challengeTtl;
    private final int maxMfaAttempts;

    public ExternalAuthChallengeService(
            ExternalAuthChallengeRepository repository,
            io.saasforge.externalautomation.port.ExternalSiteAccountRepository accounts,
            io.saasforge.asynctask.port.AsyncJobRepository jobs,
            io.saasforge.externalautomation.port.ExternalAccountOwnershipChecker ownershipChecker,
            ExternalCredentialCipher credentialCipher,
            Supplier<Long> idSupplier,
            AsyncJobControlService jobControlService,
            Clock clock,
            Duration challengeTtl,
            int maxMfaAttempts, io.saasforge.externalautomation.port.ExternalAccountCredentialPort credentials
    ) {
        this(repository, accounts, jobs, ownershipChecker, credentialCipher, idSupplier, () -> Objects.requireNonNull(jobControlService, "jobControlService must not be null"),
                clock, challengeTtl, maxMfaAttempts, credentials);
    }

    public ExternalAuthChallengeService(
            ExternalAuthChallengeRepository repository,
            io.saasforge.externalautomation.port.ExternalSiteAccountRepository accounts,
            io.saasforge.asynctask.port.AsyncJobRepository jobs,
            io.saasforge.externalautomation.port.ExternalAccountOwnershipChecker ownershipChecker,
            ExternalCredentialCipher credentialCipher,
            Supplier<Long> idSupplier,
            Supplier<AsyncJobControlService> jobControlServiceSupplier,
            Clock clock,
            Duration challengeTtl,
            int maxMfaAttempts, io.saasforge.externalautomation.port.ExternalAccountCredentialPort credentials
    ) {
        this.credentials=Objects.requireNonNull(credentials);
        this.accounts = Objects.requireNonNull(accounts, "accounts must not be null");
        this.jobs = Objects.requireNonNull(jobs, "jobs must not be null");
        this.ownershipChecker = Objects.requireNonNull(ownershipChecker, "ownershipChecker must not be null");
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.credentialCipher = Objects.requireNonNull(credentialCipher, "credentialCipher must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.jobControlServiceSupplier = Objects.requireNonNull(jobControlServiceSupplier, "jobControlServiceSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.challengeTtl = requirePositive(challengeTtl, "challengeTtl");
        if (maxMfaAttempts < 1) {
            throw new IllegalArgumentException("maxMfaAttempts must be at least 1");
        }
        this.maxMfaAttempts = maxMfaAttempts;
    }

    @Transactional
    public ExternalAuthChallengeView createPendingChallenge(
            io.saasforge.asynctask.core.AsyncJob job, Long accountId, io.saasforge.externalautomation.core.CredentialIdentity identity,
            ExternalAuthChallengeType type, String checkpoint
    ) {
        io.saasforge.asynctask.core.AsyncJob liveJob = liveJob(job.sourceAppId(), job.tenantId(), job.jobId());
        if (!liveJob.payload().equals(job.payload()) || !liveJob.jobType().equals(job.jobType()) || liveJob.attempts() != job.attempts()) {
            throw new IllegalArgumentException("challenge job must match its persisted acceptance");
        }
        var account = verifiedAccount(liveJob, accountId, identity);
        Long sourceAppId = liveJob.sourceAppId();
        Long tenantId = liveJob.tenantId();
        Long jobId = liveJob.jobId();
        ExternalAccountOwner owner = account.owner();
        Optional<ExternalAuthChallenge> active = repository.findActiveByJobId(sourceAppId, tenantId, jobId);
        if (active.isPresent() && active.get().isExpiredAt(clock.instant())) {
            expireChallengeAndTimeoutJob(active.get(), "EXTERNAL_AUTH_CHALLENGE_EXPIRED");
            active = Optional.empty();
        }
        if (active.isPresent()) {
            if (!accountId.equals(active.get().externalSiteAccountId()) || !owner.equals(active.get().owner())
                    || !sourceAppId.equals(active.get().sourceAppId())) {
                throw new IllegalArgumentException("active challenge must match its accepted account and owner");
            }
            log.info(
                    "externalAuthChallengeReused tenantId={} challengeId={} owner={} accountId={} jobId={} type={} status={}",
                    tenantId,
                    active.get().challengeId(),
                    active.get().owner(),
                    active.get().externalSiteAccountId(),
                    active.get().jobId(),
                    active.get().type(),
                    active.get().status()
            );
            return ExternalAuthChallengeView.from(active.get());
        }
        if (repository.countAttemptsByJobId(sourceAppId, tenantId, jobId) >= maxMfaAttempts) {
            throw new ExternalAutomationException(ErrorType.BUSINESS, "EXTERNAL_AUTH_MAX_ATTEMPTS_REACHED", "maximum MFA attempts reached");
        }
        Instant now = clock.instant();
        ExternalAuthChallenge challenge = ExternalAuthChallenge.create(
                sourceAppId, tenantId, nextId(),
                Objects.requireNonNull(owner, "owner must not be null"), Objects.requireNonNull(accountId, "accountId must not be null"),
                Objects.requireNonNull(jobId, "jobId must not be null"), identity, Objects.requireNonNull(type, "type must not be null"),
                checkpoint == null ? null : credentialCipher.encrypt(checkpoint),
                checkpoint == null ? null : credentialCipher.activeKeyVersion(), now.plus(challengeTtl), now
        );
        repository.save(challenge);
        log.info(
                "externalAuthChallengeCreated tenantId={} challengeId={} owner={} accountId={} jobId={} type={} status={} expiresAt={}",
                challenge.tenantId(),
                challenge.challengeId(),
                challenge.owner(),
                challenge.externalSiteAccountId(),
                challenge.jobId(),
                challenge.type(),
                challenge.status(),
                challenge.expiresAt()
        );
        return ExternalAuthChallengeView.from(challenge);
    }

    @Transactional(noRollbackFor = ExternalAuthChallengeExpiredException.class)
    public ExternalAuthChallengeView get(SecurityContext context, Long challengeId) {
        requireInteractivePermission(context, "external-automation:account:read");
        return ExternalAuthChallengeView.from(ownedPendingOrAnswered(context, challengeId));
    }

    @Transactional(noRollbackFor = ExternalAuthChallengeExpiredException.class)
    public ExternalAuthChallengeView answer(SecurityContext context, Long challengeId, String code, boolean confirmed) {
        requireInteractivePermission(context, "external-automation:account:update");
        if (!confirmed) {
            throw new ExternalAutomationException(ErrorType.BAD_REQUEST, "EXTERNAL_AUTH_CONFIRMATION_REQUIRED", "MFA confirmation is required");
        }
        if (code == null || code.isBlank()) {
            throw new ExternalAutomationException(ErrorType.BAD_REQUEST, "EXTERNAL_AUTH_CODE_REQUIRED", "MFA code is required");
        }
        ExternalAuthChallenge challenge = ownedPendingOrAnswered(context, challengeId);
        if (challenge.status() != ExternalAuthChallengeStatus.PENDING) {
            throw new ExternalAutomationException(ErrorType.CONFLICT, "EXTERNAL_AUTH_CHALLENGE_ALREADY_ANSWERED", "external auth challenge has already been answered");
        }
        if (challenge.attemptCount() >= maxMfaAttempts) {
            throw new ExternalAutomationException(ErrorType.BUSINESS, "EXTERNAL_AUTH_MAX_ATTEMPTS_REACHED", "maximum MFA attempts reached");
        }
        if (!Objects.requireNonNull(jobControlServiceSupplier.get(), "jobControlServiceSupplier returned null")
                .isWaitingInput(challenge.tenantId(), challenge.sourceAppId(), challenge.jobId())) {
            throw new ExternalAutomationException(ErrorType.CONFLICT, "EXTERNAL_AUTH_CHALLENGE_NOT_READY", "external auth challenge is not ready to accept input");
        }
        ExternalAuthChallenge answered = challenge.answer(credentialCipher.encrypt(code), credentialCipher.activeKeyVersion(), context.actor(), clock.instant());
        repository.save(answered);
        Objects.requireNonNull(jobControlServiceSupplier.get(), "jobControlServiceSupplier returned null")
                .resumeWaitingInput(answered.tenantId(), answered.sourceAppId(), answered.jobId());
        log.info(
                "externalAuthChallengeAnswered tenantId={} challengeId={} owner={} accountId={} jobId={} type={} attemptCount={} status={} traceId={}",
                answered.tenantId(),
                answered.challengeId(),
                answered.owner(),
                answered.externalSiteAccountId(),
                answered.jobId(),
                answered.type(),
                answered.attemptCount(),
                answered.status(),
                context.traceId()
        );
        return ExternalAuthChallengeView.from(answered);
    }

    @Transactional
    public String consumeAnsweredCode(io.saasforge.asynctask.core.AsyncJob job) {
        return consumeAnsweredResponse(job).map(ExternalAuthResponse::code)
                .orElseThrow(() -> new ExternalAutomationException(ErrorType.CONFLICT,
                        "EXTERNAL_AUTH_RESPONSE_NOT_AVAILABLE", "external auth response is not available"));
    }

    @Transactional
    public Optional<ExternalAuthResponse> consumeAnsweredResponse(io.saasforge.asynctask.core.AsyncJob job) {
        credentials.requireCurrentExecution(job);
        var liveJob = liveJob(job.sourceAppId(), job.tenantId(), job.jobId());
        if (!liveJob.payload().equals(job.payload()) || !liveJob.jobType().equals(job.jobType())
                || liveJob.attempts() != job.attempts() || liveJob.status() != io.saasforge.asynctask.core.AsyncJobStatus.RUNNING) {
            throw new IllegalArgumentException("challenge consumption must match its persisted job acceptance and attempt");
        }
        Long sourceAppId = liveJob.sourceAppId();
        Long tenantId = liveJob.tenantId();
        Long jobId = liveJob.jobId();
        return repository.findActiveByJobId(sourceAppId, tenantId, jobId)
                .flatMap(challenge -> {
                    if (challenge.isExpiredAt(clock.instant())) {
                        expireChallengeAndTimeoutJob(challenge, "EXTERNAL_AUTH_CHALLENGE_EXPIRED");
                        return Optional.empty();
                    }
                    return Optional.of(challenge);
                })
                .filter(challenge -> challenge.status() == ExternalAuthChallengeStatus.ANSWERED && challenge.responseCiphertext() != null)
                .map(challenge -> {
                    validateLinks(challenge);
                    ExternalAuthResponse response = new ExternalAuthResponse(
                            challenge.checkpointCiphertext() == null ? null : credentialCipher.decrypt(challenge.checkpointCiphertext(), challenge.checkpointKeyVersion()),
                            credentialCipher.decrypt(challenge.responseCiphertext(), challenge.responseKeyVersion())
                    );
                    repository.save(challenge.consume(clock.instant()));
                    log.info(
                            "externalAuthChallengeConsumed tenantId={} challengeId={} owner={} accountId={} jobId={} type={} attemptCount={}",
                            challenge.tenantId(),
                            challenge.challengeId(),
                            challenge.owner(),
                            challenge.externalSiteAccountId(),
                            challenge.jobId(),
                            challenge.type(),
                            challenge.attemptCount()
                    );
                    return response;
                });
    }

    @Transactional
    public int expireDueChallenges(int limit) {
        Instant now = clock.instant();
        int expired = 0;
        for (var candidate : repository.findExpiredActive(now, limit)) {
            if (expireChallengeAndTimeoutJob(candidate, "EXTERNAL_AUTH_CHALLENGE_EXPIRED")) expired++;
        }
        if (expired > 0) log.info("externalAuthChallengesExpired count={} limit={}", expired, limit);
        return expired;
    }

    @Transactional
    public boolean expireActiveChallengeForTimedOutJob(Long sourceAppId, Long tenantId, Long jobId, String reason) {
        io.saasforge.security.ExecutionScope.APP.validate(tenantId, sourceAppId);
        jobs.findByIdForUpdate(tenantId, sourceAppId, jobId);
        ExternalAuthChallenge challenge = repository.findActiveByJobId(
                sourceAppId, Objects.requireNonNull(tenantId, "tenantId must not be null"),
                Objects.requireNonNull(jobId, "jobId must not be null")
        ).orElse(null);
        if (challenge == null) {
            return false;
        }
        repository.save(challenge.expire(clock.instant()));
        log.warn(
                "externalAuthChallengeExpiredAfterAsyncJobTimeout tenantId={} challengeId={} owner={} accountId={} jobId={} type={} reason={}",
                challenge.tenantId(),
                challenge.challengeId(),
                challenge.owner(),
                challenge.externalSiteAccountId(),
                challenge.jobId(),
                challenge.type(),
                hasText(reason) ? reason : "ASYNC_JOB_TIMEOUT"
        );
        return true;
    }

    private static void requireInteractivePermission(SecurityContext context, String permissionCode) {
        SecurityContext trustedContext = Objects.requireNonNull(context, "context must not be null");
        if (trustedContext.actor().actorType() == PrincipalType.SYS_USER && !trustedContext.hasPermission(permissionCode)) {
            throw new ExternalAutomationAccessDeniedException("external challenge operation requires permission: " + permissionCode);
        }
    }

    private ExternalAuthChallenge ownedPendingOrAnswered(SecurityContext context, Long challengeId) {
        SecurityContext trustedContext = Objects.requireNonNull(context, "context must not be null");
        if (trustedContext.actor().actorType() != PrincipalType.SYS_USER && trustedContext.actor().actorType() != PrincipalType.CUSTOMER) {
            throw new ExternalAutomationAccessDeniedException("external challenge requires a registered interactive actor");
        }
        ExternalAuthChallenge challenge = repository.findById(trustedContext.appId(), trustedContext.tenantId(), Objects.requireNonNull(challengeId, "challengeId must not be null"))
                .filter(row -> trustedContext.appId().equals(row.sourceAppId()) && trustedContext.tenantId().equals(row.tenantId()))
                .orElseThrow(() -> new ExternalAutomationException(ErrorType.NOT_FOUND, "EXTERNAL_AUTH_CHALLENGE_NOT_FOUND", "external auth challenge not found"));
        ownershipChecker.requireAccess(trustedContext, challenge.owner());
        if (challenge.isExpiredAt(clock.instant())) {
            expireChallengeAndTimeoutJob(challenge, "EXTERNAL_AUTH_CHALLENGE_EXPIRED");
            throw new ExternalAuthChallengeExpiredException();
        }
        validateLinks(challenge);
        return challenge;
    }

    private boolean expireChallengeAndTimeoutJob(ExternalAuthChallenge candidate, String reason) {
        // Match callback/answer order. A retained challenge can still be erased after its job history was removed.
        jobs.findByIdForUpdate(candidate.tenantId(), candidate.sourceAppId(), candidate.jobId());
        var challenge = repository.findByIdForUpdate(candidate.sourceAppId(), candidate.tenantId(), candidate.challengeId())
                .filter(row -> row.status() == ExternalAuthChallengeStatus.PENDING || row.status() == ExternalAuthChallengeStatus.ANSWERED)
                .filter(row -> row.isExpiredAt(clock.instant())).orElse(null);
        if (challenge == null) return false;
        repository.save(challenge.expire(clock.instant()));
        timeoutLinkedJob(challenge, reason);
        log.warn("externalAuthChallengeExpired tenantId={} challengeId={} accountId={} jobId={} reason={}",
                challenge.tenantId(), challenge.challengeId(), challenge.externalSiteAccountId(), challenge.jobId(), reason);
        return true;
    }

    private void timeoutLinkedJob(ExternalAuthChallenge challenge, String reason) {
        try {
            Objects.requireNonNull(jobControlServiceSupplier.get(), "jobControlServiceSupplier returned null")
                    .timeoutWaitingInput(challenge.tenantId(), challenge.sourceAppId(), challenge.jobId(), reason);
        } catch (io.saasforge.asynctask.core.AsyncJobNotFoundException missingHistoryLink) {
            // Task retention does not prevent independent challenge expiry and secret erasure.
            log.debug("expired challenge has no retained task challengeId={}", challenge.challengeId());
        }
    }

    private io.saasforge.asynctask.core.AsyncJob liveJob(Long sourceAppId, Long tenantId, Long jobId) {
        io.saasforge.security.ExecutionScope.APP.validate(tenantId, sourceAppId);
        return jobs.findById(tenantId, sourceAppId, jobId)
                .filter(job -> job.executionScope() == io.saasforge.security.ExecutionScope.APP
                        && sourceAppId.equals(job.sourceAppId()) && tenantId.equals(job.tenantId())
                        && !java.util.Set.of(io.saasforge.asynctask.core.AsyncJobStatus.SUCCEEDED,
                                io.saasforge.asynctask.core.AsyncJobStatus.FAILED,
                                io.saasforge.asynctask.core.AsyncJobStatus.CANCELLED,
                                io.saasforge.asynctask.core.AsyncJobStatus.TIMEOUT).contains(job.status()))
                .orElseThrow(() -> new ExternalAutomationException(ErrorType.NOT_FOUND,
                        "EXTERNAL_AUTH_JOB_NOT_AVAILABLE", "external auth job is not available"));
    }

    private io.saasforge.externalautomation.core.ExternalSiteAccount verifiedAccount(
            io.saasforge.asynctask.core.AsyncJob job, Long accountId, io.saasforge.externalautomation.core.CredentialIdentity identity
    ) {
        Long acceptedAccount;
        io.saasforge.externalautomation.core.CredentialIdentity acceptedIdentity;
        if (ExternalSiteAccountService.VERIFY_JOB_TYPE.equals(job.jobType())) {
            var payload = ExternalAccountVerificationJobPayload.from(job);
            acceptedAccount = payload.accountId();
            acceptedIdentity = payload.identity();
        } else {
            var payload = ExternalCollectionJobPayload.from(job);
            if (!payload.credentialRequired()) {
                throw new IllegalArgumentException("accountless operation cannot create a credential challenge");
            }
            acceptedAccount = payload.accountId();
            acceptedIdentity = payload.identity();
        }
        if (!Objects.equals(accountId, acceptedAccount) || !identity.equals(acceptedIdentity)) {
            throw new IllegalArgumentException("challenge must match the accepted account and credential version");
        }
        var locked=credentials.lockAccountAfterJob(job,accountId);
        return Optional.of(locked)
                .filter(account -> job.sourceAppId().equals(account.appId()) && job.tenantId().equals(account.tenantId())
                        && identity.equals(credentials.current(account))
                        && account.status() != io.saasforge.externalautomation.core.ExternalSiteAccountStatus.REVOKED)
                .orElseThrow(() -> new ExternalAutomationException(ErrorType.NOT_FOUND,
                        "EXTERNAL_AUTH_ACCOUNT_NOT_AVAILABLE", "external auth account is not available"));
    }

    private void validateLinks(ExternalAuthChallenge challenge) {
        var job = liveJob(challenge.sourceAppId(), challenge.tenantId(), challenge.jobId());
        var identity=ExternalSiteAccountService.VERIFY_JOB_TYPE.equals(job.jobType())?ExternalAccountVerificationJobPayload.from(job).identity():ExternalCollectionJobPayload.from(job).identity();
        if(!Objects.equals(identity,challenge.credentialIdentity()))throw new IllegalArgumentException("EXTERNAL_CHALLENGE_IDENTITY_STALE");
        var account=verifiedAccount(job,challenge.externalSiteAccountId(),identity);
        if (!account.owner().equals(challenge.owner())) {
            throw new IllegalArgumentException("challenge owner must match its registered account");
        }
    }

    private Long nextId() {
        return Objects.requireNonNull(idSupplier.get(), "generated external auth challenge ID must not be null");
    }

    private static Duration requirePositive(Duration duration, String name) {
        Objects.requireNonNull(duration, name + " must not be null");
        if (duration.isZero() || duration.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return duration;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    public record ExternalAuthResponse(String checkpoint, String code) {
    }
}

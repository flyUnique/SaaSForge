package io.saasforge.externalautomation.application;

import io.saasforge.externalautomation.core.ExternalAccountOwner;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.error.ErrorType;
import io.saasforge.externalautomation.core.ExternalSiteAccount;
import io.saasforge.externalautomation.port.ExternalAccountCredentialPort;
import io.saasforge.externalautomation.port.ExternalAccountOwnershipChecker;
import io.saasforge.externalautomation.port.ExternalSiteAccountFilter;
import io.saasforge.externalautomation.port.ExternalSiteAccountRepository;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.time.Duration;
import java.util.function.Supplier;

@org.springframework.transaction.annotation.Transactional
public class ExternalSiteAccountService {

    public static final String VERIFY_JOB_TYPE = "external-account-verify";
    private static final Logger log = LoggerFactory.getLogger(ExternalSiteAccountService.class);
    private static final TypeReference<Map<String, Object>> SITE_PROFILE_TYPE = new TypeReference<>() {
    };

    private final ExternalSiteAccountRepository repository;
    private final ExternalAccountCredentialPort credentials;
    private final ObjectMapper objectMapper;
    private final Supplier<Long> idSupplier;
    private final Clock clock;
    private final byte[] loginFingerprintKey;
    private final AsyncJobService jobService;
    private final Duration callbackTimeout;
    private final ExternalAccountOwnershipChecker ownershipChecker;

    public ExternalSiteAccountService(
            ExternalSiteAccountRepository repository, ExternalAccountCredentialPort credentials, ObjectMapper objectMapper,
            Supplier<Long> idSupplier, Clock clock, String loginFingerprintSecret,
            ExternalAccountOwnershipChecker ownershipChecker, AsyncJobService jobService, Duration callbackTimeout
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.credentials = Objects.requireNonNull(credentials, "credentials must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        if (loginFingerprintSecret == null || loginFingerprintSecret.isBlank()) {
            throw new IllegalArgumentException("loginFingerprintSecret must not be blank");
        }
        this.loginFingerprintKey = loginFingerprintSecret.getBytes(StandardCharsets.UTF_8);
        this.ownershipChecker = Objects.requireNonNull(ownershipChecker, "ownershipChecker must not be null");
        this.jobService = Objects.requireNonNull(jobService, "jobService must not be null");
        this.callbackTimeout = Objects.requireNonNull(callbackTimeout, "callbackTimeout must not be null");
        if (callbackTimeout.isNegative() || callbackTimeout.isZero()) {
            throw new IllegalArgumentException("callbackTimeout must be positive");
        }
    }

    public ExternalSiteAccountView create(CreateExternalSiteAccountCommand command) {
        SecurityContext context = requireSystemUser(command.context());
        ownershipChecker.requireAccess(context, command.owner());
        Instant now = clock.instant();
        ExternalSiteAccount account = ExternalSiteAccount.create(
                context.appId(), context.tenantId(), nextId(), command.owner(), command.siteCode(), command.accountAlias(),
                mask(command.loginId()), fingerprint(command.loginId()), command.authMode(), writeSiteProfileJson(command.siteProfile()), context.actor(), context.executionReference(), now
        );
        account = credentials.createAccount(context, account, command.credentialId(), command.oauthConnectionId());
        log.info(
                "externalSiteAccountCreated tenantId={} accountId={} owner={} siteCode={} authMode={} credentialIdentity={} status={} operatorId={} traceId={}",
                account.tenantId(),
                account.accountId(),
                account.owner(),
                account.siteCode(),
                account.authMode(),
                credentials.current(account),
                account.status(),
                context.actor().actorId(),
                context.traceId()
        );
        return view(account);
    }

    public ExternalSiteAccountView update(UpdateExternalSiteAccountCommand command) {
        SecurityContext context = requireSystemUser(command.context());
        ExternalSiteAccount original = credentials.lockAccount(context.appId(), context.tenantId(), command.accountId(), null);
        ownershipChecker.requireAccess(context, original.owner());
        ExternalSiteAccount updated = original.updateMetadata(command.accountAlias(), writeSiteProfileJson(command.siteProfile()), context.actor(), context.executionReference(), clock.instant());
        repository.save(updated);
        log.info(
                "externalSiteAccountUpdated tenantId={} accountId={} owner={} siteCode={} status={} operatorId={} traceId={}",
                updated.tenantId(),
                updated.accountId(),
                updated.owner(),
                updated.siteCode(),
                updated.status(),
                context.actor().actorId(),
                context.traceId()
        );
        return view(updated);
    }

    public ExternalSiteAccountView replaceCredentials(ReplaceExternalCredentialsCommand command) {
        var context=requireSystemUser(command.context());
        var account=credentials.lockAccount(context.appId(),context.tenantId(),command.accountId(),command.credentialId());
        ownershipChecker.requireAccess(context,account.owner());
        if(account.versionNo()!=command.expectedVersion())throw new ExternalAutomationException(ErrorType.CONFLICT,"EXTERNAL_ACCOUNT_CAS_CONFLICT","external account was modified concurrently");
        var association=credentials.bind(context,account,command.credentialId(),command.oauthConnectionId());
        var changed=account.associate(association,context.actor(),context.executionReference(),clock.instant());
        repository.save(changed);return view(changed);
    }

    public ExternalSiteAccountView get(SecurityContext context, Long accountId) {
        SecurityContext trustedContext = requireSystemUser(context);
        var account = account(trustedContext.appId(), trustedContext.tenantId(), accountId);
        ownershipChecker.requireAccess(trustedContext, account.owner());
        return view(account);
    }

    public ExternalSiteAccountPage list(SecurityContext context, ExternalSiteAccountFilter filter, int offset, int limit) {
        SecurityContext trustedContext = requireSystemUser(context);
        ExternalSiteAccountRepository.ExternalSiteAccountPage page = repository.findPage(
                trustedContext.appId(), trustedContext.tenantId(),
                Objects.requireNonNullElse(filter, ExternalSiteAccountFilter.empty()),
                offset,
                limit
        );
        List<ExternalSiteAccountView> views = page.records().stream().peek(account -> ownershipChecker.requireAccess(trustedContext, account.owner())).map(this::view).toList();
        return new ExternalSiteAccountPage(views, page.total());
    }

    public AsyncJob verify(SecurityContext context, Long accountId) {
        SecurityContext trustedContext = requireSystemUser(context);
        ExternalSiteAccount account = credentials.lockAccount(trustedContext.appId(),trustedContext.tenantId(),accountId,null);
        ownershipChecker.requireAccess(trustedContext,account.owner());credentials.requireUsable(account);account.requireActive();
        AsyncJob job = jobService.submit(new SubmitAsyncJobCommand(
                trustedContext.tenantId(), trustedContext.appId(), VERIFY_JOB_TYPE, ExternalAccountVerificationJobPayload.BIZ_TYPE, account.accountId().toString(),
                new ExternalAccountVerificationJobPayload(account.accountId(), credentials.current(account)).toMap(),
                3, null,
                AsyncJobTriggerMode.SCHEDULED, 0, callbackTimeout
        ));
        log.info(
                "externalSiteAccountVerifySubmitted tenantId={} accountId={} owner={} siteCode={} credentialIdentity={} jobId={} jobStatus={} operatorId={} traceId={}",
                trustedContext.tenantId(),
                account.accountId(),
                account.owner(),
                account.siteCode(),
                credentials.current(account),
                job.jobId(),
                job.status(),
                trustedContext.actor().actorId(),
                trustedContext.traceId()
        );
        return job;
    }

    public ExternalSiteAccountView disable(SecurityContext context, Long accountId) {
        SecurityContext trustedContext = requireSystemUser(context);
        ExternalSiteAccount original = credentials.lockAccount(trustedContext.appId(), trustedContext.tenantId(), accountId, null);
        ownershipChecker.requireAccess(trustedContext, original.owner());
        ExternalSiteAccount revoked = original.revoke(trustedContext.actor(), trustedContext.executionReference(), clock.instant());
        repository.save(revoked);
        log.info(
                "externalSiteAccountStatusChanged tenantId={} accountId={} owner={} siteCode={} status={} operatorId={} traceId={}",
                trustedContext.tenantId(),
                revoked.accountId(),
                revoked.owner(),
                revoked.siteCode(),
                revoked.status(),
                trustedContext.actor().actorId(),
                trustedContext.traceId()
        );
        return view(revoked);
    }

    public ExternalSiteAccountView activate(SecurityContext context, Long accountId) {
        SecurityContext trustedContext = requireSystemUser(context);
        ExternalSiteAccount original = credentials.lockAccount(trustedContext.appId(), trustedContext.tenantId(), accountId, null);
        ownershipChecker.requireAccess(trustedContext, original.owner());
        ExternalSiteAccount activated = original.activate(trustedContext.actor(), trustedContext.executionReference(), clock.instant());
        repository.save(activated);
        log.info(
                "externalSiteAccountStatusChanged tenantId={} accountId={} owner={} siteCode={} status={} operatorId={} traceId={}",
                trustedContext.tenantId(),
                activated.accountId(),
                activated.owner(),
                activated.siteCode(),
                activated.status(),
                trustedContext.actor().actorId(),
                trustedContext.traceId()
        );
        return view(activated);
    }

    public void delete(SecurityContext context, Long accountId) {
        SecurityContext trustedContext = requireSystemUser(context);
        var account=credentials.lockAccount(trustedContext.appId(),trustedContext.tenantId(),accountId,null);
        ownershipChecker.requireAccess(trustedContext,account.owner());credentials.unbind(trustedContext,account);
        boolean deleted = repository.deleteById(
                trustedContext.appId(), trustedContext.tenantId(),
                Objects.requireNonNull(accountId, "accountId must not be null")
        );
        if (!deleted) {
            throw new ExternalAutomationException(ErrorType.NOT_FOUND, "EXTERNAL_SITE_ACCOUNT_NOT_FOUND", "external site account not found");
        }
        log.info(
                "externalSiteAccountDeleted tenantId={} accountId={} operatorId={} traceId={}",
                trustedContext.tenantId(),
                accountId,
                trustedContext.actor().actorId(),
                trustedContext.traceId()
        );
    }

    private ExternalSiteAccountView view(ExternalSiteAccount account) {
        return ExternalSiteAccountView.from(account, readSiteProfileJson(account.siteProfilePayload()), account.credentialAssociation().credentialId()==null ? null : credentials.current(account));
    }

    private ExternalSiteAccount account(Long appId, Long tenantId, Long accountId) {
        return repository.findById(appId, tenantId, Objects.requireNonNull(accountId, "accountId must not be null"))
                .orElseThrow(() -> new ExternalAutomationException(ErrorType.NOT_FOUND, "EXTERNAL_SITE_ACCOUNT_NOT_FOUND", "external site account not found"));
    }

    private Long nextId() {
        return Objects.requireNonNull(idSupplier.get(), "generated external site account ID must not be null");
    }

    private String writeJson(Map<String, Object> value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException ex) {
            throw new ExternalAutomationException(ErrorType.BAD_REQUEST, "EXTERNAL_AUTOMATION_PAYLOAD_INVALID", "external automation payload is invalid");
        }
    }

    private String writeSiteProfileJson(Map<String, Object> siteProfile) {
        rejectSensitiveProfileFields(siteProfile);
        return writeJson(siteProfile);
    }

    private Map<String, Object> readSiteProfileJson(String siteProfilePayload) {
        try {
            Map<String, Object> siteProfile = objectMapper.readValue(siteProfilePayload, SITE_PROFILE_TYPE);
            if (siteProfile == null) {
                throw new ExternalAutomationException(
                        ErrorType.BAD_REQUEST,
                        "EXTERNAL_SITE_PROFILE_INVALID",
                        "external site profile is invalid"
                );
            }
            return JsonPayloadMaps.copyObject(siteProfile, "siteProfile");
        } catch (JacksonException ex) {
            throw new ExternalAutomationException(
                    ErrorType.BAD_REQUEST,
                    "EXTERNAL_SITE_PROFILE_INVALID",
                    "external site profile is invalid"
            );
        }
    }

    private static void rejectSensitiveProfileFields(Object value) {
        if (value instanceof Map<?, ?> values) {
            for (Map.Entry<?, ?> entry : values.entrySet()) {
                if (entry.getKey() instanceof String key && isSensitiveProfileField(key)) {
                    throw new ExternalAutomationException(
                            ErrorType.BAD_REQUEST,
                            "EXTERNAL_SITE_PROFILE_SENSITIVE_FIELD",
                            "site profile must not contain sensitive fields"
                    );
                }
                rejectSensitiveProfileFields(entry.getValue());
            }
            return;
        }
        if (value instanceof Collection<?> values) {
            for (Object item : values) {
                rejectSensitiveProfileFields(item);
            }
        }
    }

    private static boolean isSensitiveProfileField(String key) {
        String normalized = key.replaceAll("[^A-Za-z0-9]", "").toLowerCase(java.util.Locale.ROOT);
        return normalized.contains("password")
                || normalized.contains("secret")
                || normalized.contains("token")
                || normalized.contains("cookie")
                || normalized.contains("credential")
                || normalized.contains("certificate")
                || normalized.contains("privatekey")
                || normalized.contains("apikey")
                || normalized.contains("otp")
                || normalized.contains("verificationcode");
    }

    private String fingerprint(String loginId) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(loginFingerprintKey, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(loginId.trim().toLowerCase(java.util.Locale.ROOT).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("failed to fingerprint external login ID", ex);
        }
    }

    private static String mask(String loginId) {
        String normalized = loginId.trim();
        return normalized.substring(0, 1) + "***";
    }

    private static SecurityContext requireSystemUser(SecurityContext context) {
        SecurityContext trustedContext = Objects.requireNonNull(context, "context must not be null");
        if (trustedContext.actor().actorType() != PrincipalType.SYS_USER) {
            throw new ExternalAutomationAccessDeniedException("external site accounts require a system user");
        }
        return trustedContext;
    }
}

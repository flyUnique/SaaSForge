package io.saasforge.app.credential.external;

import io.saasforge.app.credential.oauth.ManagedOAuthExecution;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.http.HttpsOrigins;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialConsumerAuthorizationPort;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.oauth.OAuthRepository;
import io.saasforge.error.ErrorType;
import io.saasforge.externalautomation.application.ExternalAccountVerificationJobPayload;
import io.saasforge.externalautomation.application.ExternalCollectionJobPayload;
import io.saasforge.externalautomation.application.ExternalCollectionTaskService;
import io.saasforge.externalautomation.application.ExternalSiteAccountService;
import io.saasforge.externalautomation.core.CredentialIdentity;
import io.saasforge.externalautomation.core.ExternalSiteAccount;
import io.saasforge.externalautomation.port.ExternalAccountOwnershipChecker;
import io.saasforge.externalautomation.port.ExternalSiteAccountRepository;
import io.saasforge.externalautomation.port.ExternalSiteCredentialPolicyPort;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.SecurityContext;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/** App-owned authorization for the external account consumer. It never decrypts material. */
public final class ExternalCredentialAuthority implements CredentialConsumerAuthorizationPort {
    public static final String TYPE = "EXTERNAL_SITE_ACCOUNT";
    public static final String PURPOSE = "EXTERNAL_LOGIN";
    private final ExternalSiteAccountRepository accounts;
    private final CredentialRepository credentials;
    private final CredentialBindingRepository bindings;
    private final AsyncJobRepository jobs;
    private final ExternalSiteCredentialPolicyPort policies;
    private final CurrentCredentialUser users;
    private final ExternalAccountOwnershipChecker ownership;
    private final AppContextResolver apps;
    private final IamTenantService tenants;
    private final ManagedOAuthExecution oauthExecution;
    private final OAuthRepository oauth;
    private final Clock clock;

    public ExternalCredentialAuthority(ExternalSiteAccountRepository accounts, CredentialRepository credentials,
            CredentialBindingRepository bindings, AsyncJobRepository jobs, ExternalSiteCredentialPolicyPort policies,
            CurrentCredentialUser users, ExternalAccountOwnershipChecker ownership, AppContextResolver apps,
            IamTenantService tenants, ManagedOAuthExecution oauthExecution, OAuthRepository oauth, Clock clock) {
        this.accounts = Objects.requireNonNull(accounts); this.credentials = Objects.requireNonNull(credentials);
        this.bindings = Objects.requireNonNull(bindings); this.jobs = Objects.requireNonNull(jobs);
        this.policies = Objects.requireNonNull(policies); this.users = Objects.requireNonNull(users);
        this.ownership = Objects.requireNonNull(ownership); this.apps = Objects.requireNonNull(apps);
        this.tenants = Objects.requireNonNull(tenants); this.oauthExecution = Objects.requireNonNull(oauthExecution);
        this.oauth = Objects.requireNonNull(oauth); this.clock = Objects.requireNonNull(clock);
    }

    @Override public String consumerType() { return TYPE; }

    public static CredentialScope scope(ExternalSiteAccount account) { return new CredentialScope(account.appId(), account.tenantId()); }

    public CredentialIdentity current(ExternalSiteAccount account) {
        var association = account.credentialAssociation();
        if (association.credentialId() == null) throw denied("EXTERNAL_CREDENTIAL_UNBOUND");
        var root = credentials.find(scope(account), association.credentialId())
                .orElseThrow(() -> denied("CREDENTIAL_NOT_FOUND"));
        if (!root.scope().equals(scope(account))) throw denied("CREDENTIAL_SCOPE_MISMATCH");
        return new CredentialIdentity(root.id(), root.currentVersion(), association.bindingGeneration());
    }

    public ExternalSiteAccount lockAccount(Long appId, Long tenantId, Long accountId, Long selectedCredentialId) {
        var scope = new CredentialScope(appId, tenantId);
        var snapshot = accounts.findById(appId, tenantId, accountId).orElseThrow(() -> denied("EXTERNAL_SITE_ACCOUNT_NOT_FOUND"));
        var owners = new TreeSet<Long>();
        if (snapshot.credentialAssociation().credentialId() != null) owners.add(snapshot.credentialAssociation().credentialId());
        if (selectedCredentialId != null) owners.add(selectedCredentialId);
        for (Long id : owners) credentials.findForUpdate(scope, id).orElseThrow(() -> denied("CREDENTIAL_NOT_FOUND"));
        if (snapshot.credentialAssociation().bindingId() != null) bindings.findForUpdate(scope, snapshot.credentialAssociation().bindingId())
                .orElseThrow(() -> denied("CREDENTIAL_BINDING_NOT_FOUND"));
        var locked = accounts.findForUpdate(appId, tenantId, accountId).orElseThrow(() -> denied("EXTERNAL_SITE_ACCOUNT_NOT_FOUND"));
        var before = snapshot.credentialAssociation(); var after = locked.credentialAssociation();
        if (!Objects.equals(before.credentialId(), after.credentialId()) || !Objects.equals(before.bindingId(), after.bindingId())
                || before.bindingGeneration() != after.bindingGeneration()) throw denied("EXTERNAL_ACCOUNT_BINDING_CHANGED");
        return locked;
    }

    public ExternalSiteAccount lockAccountAfterJob(AsyncJob expected, Long accountId) {
        var live = jobs.findByIdForUpdate(expected.tenantId(), expected.sourceAppId(), expected.jobId()).orElseThrow(() -> denied("EXTERNAL_JOB_NOT_AVAILABLE"));
        requireSameExecution(expected, live, false);
        return lockAccount(live.sourceAppId(), live.tenantId(), accountId, null);
    }

    public AsyncJob requireCurrentExecution(AsyncJob expected) {
        var live = jobs.findById(expected.tenantId(), expected.sourceAppId(), expected.jobId()).orElseThrow(() -> denied("EXTERNAL_JOB_NOT_AVAILABLE"));
        requireSameExecution(expected, live, true);
        return live;
    }

    public ExternalSiteCredentialPolicyPort.Policy policy(ExternalSiteAccount account) {
        return policies.require(account.appId(), account.siteCode(), account.authMode());
    }

    public CredentialBinding requireUsable(ExternalSiteAccount account) {
        account.requireActive();
        var association = account.credentialAssociation();
        var root = credentials.find(scope(account), association.credentialId()).orElseThrow(() -> denied("CREDENTIAL_NOT_FOUND"));
        var binding = bindings.find(scope(account), association.bindingId()).orElseThrow(() -> denied("CREDENTIAL_BINDING_NOT_FOUND"));
        var policy = policy(account);
        if (!root.scope().equals(scope(account)) || !binding.scope().equals(scope(account)) || root.status() != CredentialStatus.ACTIVE || root.expiresAt() != null && !clock.instant().isBefore(root.expiresAt())
                || binding.status() != CredentialBinding.Status.ACTIVE || !binding.credentialId().equals(root.id())
                || !binding.consumer().type().equals(TYPE) || !binding.consumer().id().equals(account.accountId())
                || !binding.purpose().equals(PURPOSE) || binding.policyGeneration() != root.policyGeneration()
                || !binding.allowedScopes().equals(policy.scopes()) || !Objects.equals(binding.audience(), policy.audience())
                || !binding.targetOrigin().equals(HttpsOrigins.canonical(policy.target()))
                || binding.scheme() != scheme(account, root, binding.oauthConnectionId())) throw denied("EXTERNAL_CREDENTIAL_UNAVAILABLE");
        return binding;
    }

    public CredentialAuthenticationScheme scheme(ExternalSiteAccount account, CredentialRecord root, Long connectionId) {
        return switch (account.authMode()) {
            case PASSWORD, MFA -> {
                if (root.kind() != io.saasforge.credential.core.model.CredentialKind.USERNAME_PASSWORD || connectionId != null) throw denied("CREDENTIAL_KIND_MISMATCH");
                yield CredentialAuthenticationScheme.USERNAME_PASSWORD;
            }
            case CERTIFICATE -> {
                if (root.kind() != io.saasforge.credential.core.model.CredentialKind.CLIENT_CERTIFICATE || connectionId != null) throw denied("CREDENTIAL_KIND_MISMATCH");
                yield CredentialAuthenticationScheme.TLS_CLIENT_CERTIFICATE;
            }
            case OAUTH -> {
                if (root.kind() == io.saasforge.credential.core.model.CredentialKind.BEARER_TOKEN && connectionId == null) yield CredentialAuthenticationScheme.BEARER;
                if (root.kind() != io.saasforge.credential.core.model.CredentialKind.OAUTH2_CLIENT) throw denied("CREDENTIAL_KIND_MISMATCH");
                yield connectionId == null ? CredentialAuthenticationScheme.OAUTH2_CLIENT_CREDENTIALS : CredentialAuthenticationScheme.OAUTH2_AUTHORIZATION_CODE;
            }
        };
    }

    public ExternalSiteAccount stageNewAccount(SecurityContext context, ExternalSiteAccount draft, CredentialBinding binding) {
        if (!context.appId().equals(draft.appId()) || !context.tenantId().equals(draft.tenantId())
                || draft.versionNo() != 0 || draft.credentialAssociation().bindingGeneration() != 0
                || !binding.scope().equals(scope(draft)) || !binding.consumer().id().equals(draft.accountId())
                || accounts.findById(draft.appId(), draft.tenantId(), draft.accountId()).isPresent()) throw denied("EXTERNAL_ACCOUNT_CREATION_INVALID");
        var created = draft.associate(draft.credentialAssociation().bind(binding.credentialId(), binding.id()),
                context.actor(), context.executionReference(), clock.instant());
        accounts.save(created);
        return created;
    }

    @Override public void authorizeBinding(SecurityContext context, BindCredentialCommand command) {
        var account = accounts.findForUpdate(context.appId(), context.tenantId(), command.consumer().id()).orElseThrow(() -> denied("EXTERNAL_SITE_ACCOUNT_NOT_FOUND"));
        boolean creating = account.versionNo() == 1 && account.credentialAssociation().bindingGeneration() == 1
                && bindings.find(command.scope(), account.credentialAssociation().bindingId()).isEmpty();
        users.require(context, creating ? "external-automation:account:create" : "external-automation:account:update-credentials",
                "credential:binding:write", "credential:material:use");
        ownership.requireAccess(context, account.owner());
        var root = credentials.find(command.scope(), command.credentialId()).orElseThrow(() -> denied("CREDENTIAL_NOT_FOUND"));
        if (!TYPE.equals(command.consumer().type()) || !PURPOSE.equals(command.purpose())
                || !HttpsOrigins.canonical(policy(account).target()).equals(HttpsOrigins.canonical(command.target()))
                || command.scheme() != scheme(account, root, command.oauthConnectionId()) || !command.allowedScopes().equals(policy(account).scopes()) || !Objects.equals(command.audience(), policy(account).audience())) throw denied("CREDENTIAL_BINDING_MISMATCH");
    }

    @Override public void authorizeUnbinding(SecurityContext context, CredentialBinding binding) {
        users.require(context, context.hasPermission("external-automation:account:delete") ? "external-automation:account:delete" : "external-automation:account:update-credentials", "credential:binding:write");
        var account = accounts.findForUpdate(context.appId(), context.tenantId(), binding.consumer().id()).orElseThrow(() -> denied("EXTERNAL_SITE_ACCOUNT_NOT_FOUND"));
        ownership.requireAccess(context, account.owner());
        if (!TYPE.equals(binding.consumer().type()) || !Objects.equals(account.credentialAssociation().bindingId(), binding.id())) throw denied("CREDENTIAL_BINDING_MISMATCH");
    }

    @Override public void authorizeUse(CredentialUseContext use, CredentialBinding binding) {
        if (use.securityContext().authMethod() != AuthenticationMethod.SYSTEM_EXECUTION
                || !use.executionReference().equals(use.securityContext().executionReference())) throw denied("EXTERNAL_JOB_REQUIRED");
        String requested = use.executionReference();
        if (requested.startsWith("credential-oauth-operation:")) {
            oauthExecution.authorize(use);
            Long id = LongValueContract.positiveString(requested.substring("credential-oauth-operation:".length()), "operationId");
            requested = oauth.operation(use.scope(), id, false).orElseThrow(() -> denied("OAUTH_OPERATION_NOT_FOUND")).requestedExecutionReference();
        }
        var job = jobForReference(use.scope(), requested);
        if (job.status() != AsyncJobStatus.RUNNING) throw denied("EXTERNAL_JOB_NOT_RUNNING");
        var account = accounts.findForUpdate(use.scope().appId(), use.scope().tenantId(), use.consumer().id()).orElseThrow(() -> denied("EXTERNAL_SITE_ACCOUNT_NOT_FOUND"));
        if (!TYPE.equals(use.consumer().type()) || !PURPOSE.equals(use.purpose()) || use.consumerVersion() != account.versionNo()
                || !Objects.equals(account.credentialAssociation().bindingId(), binding.id()) || !requireUsable(account).equals(binding)) throw denied("EXTERNAL_ACCOUNT_CHANGED");
        requireAccepted(job, account, current(account));
        apps.requireAppContext(job.sourceAppId()); tenants.requireActiveTenantContext(job.tenantId());
    }

    public CredentialUseContext use(AsyncJob expected, ExternalSiteAccount account, Instant deadline) {
        var live = requireCurrentExecution(expected);
        if (live.status() != AsyncJobStatus.RUNNING || !clock.instant().isBefore(deadline)) throw denied("EXTERNAL_JOB_NOT_RUNNING");
        requireAccepted(live, account, current(account));
        String reference = reference(live);
        var context = SecurityContext.systemExecution(tenants.requireActiveTenantContext(live.tenantId()), apps.requireAppContext(live.sourceAppId()), reference, reference);
        return new CredentialUseContext(context, new io.saasforge.credential.core.model.CredentialConsumerRef(TYPE, account.accountId()),
                PURPOSE, policy(account).target(), deadline, reference, account.versionNo());
    }

    public static String reference(AsyncJob job) { return "async-job:" + job.jobId() + ":attempt:" + job.attempts(); }

    private AsyncJob jobForReference(CredentialScope scope, String reference) {
        String[] fields = reference.split(":", -1);
        if (fields.length != 4 || !"async-job".equals(fields[0]) || !"attempt".equals(fields[2])) throw denied("EXTERNAL_EXECUTION_REFERENCE_INVALID");
        Long id = LongValueContract.positiveString(fields[1], "jobId");
        Long attempt = LongValueContract.positiveString(fields[3], "attempt");
        var job = jobs.findById(scope.tenantId(), scope.appId(), id).orElseThrow(() -> denied("EXTERNAL_JOB_NOT_AVAILABLE"));
        if (job.attempts() != attempt || !reference(job).equals(reference)) throw denied("EXTERNAL_JOB_ATTEMPT_CHANGED");
        requireSameExecution(job, job, true);
        return job;
    }

    public static void requireAccepted(AsyncJob job, ExternalSiteAccount account, CredentialIdentity identity) {
        Long id; CredentialIdentity accepted;
        if (ExternalSiteAccountService.VERIFY_JOB_TYPE.equals(job.jobType())) {
            var payload = ExternalAccountVerificationJobPayload.from(job); id = payload.accountId(); accepted = payload.identity();
        } else if (ExternalCollectionTaskService.JOB_TYPE.equals(job.jobType())) {
            var payload = ExternalCollectionJobPayload.from(job); id = payload.accountId(); accepted = payload.identity();
            if (!payload.credentialRequired() || !account.credentialAssociation().isVerifiedFor(identity)) throw denied("EXTERNAL_ACCOUNT_NOT_VERIFIED");
        } else throw denied("EXTERNAL_JOB_TYPE_INVALID");
        if (!Objects.equals(id, account.accountId()) || !Objects.equals(identity, accepted)
                || !job.sourceAppId().equals(account.appId()) || !job.tenantId().equals(account.tenantId())) throw denied("EXTERNAL_CREDENTIAL_IDENTITY_STALE");
    }

    private void requireSameExecution(AsyncJob expected, AsyncJob live, boolean executing) {
        if (live.executionScope() != ExecutionScope.APP || !live.sourceAppId().equals(expected.sourceAppId()) || !live.tenantId().equals(expected.tenantId())
                || !live.jobId().equals(expected.jobId()) || live.attempts() != expected.attempts() || !live.jobType().equals(expected.jobType())
                || !Objects.equals(live.bizType(), expected.bizType()) || !Objects.equals(live.bizId(), expected.bizId()) || !live.payload().equals(expected.payload())
                || !Objects.equals(live.timeoutAt(), expected.timeoutAt()) || live.cancellationRequestedAt() != null
                || live.timeoutAt() != null && !clock.instant().isBefore(live.timeoutAt())
                || !Set.of(AsyncJobStatus.RUNNING, AsyncJobStatus.WAITING_CALLBACK, AsyncJobStatus.WAITING_INPUT).contains(live.status())
                || executing && live.status() == AsyncJobStatus.WAITING_INPUT) throw denied("EXTERNAL_JOB_EXECUTION_CHANGED");
    }

    private static CredentialException denied(String code) { return new CredentialException(ErrorType.FORBIDDEN, code); }
}

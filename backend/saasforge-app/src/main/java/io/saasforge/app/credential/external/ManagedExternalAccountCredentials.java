package io.saasforge.app.credential.external;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.core.service.CredentialUsePermit;
import io.saasforge.credential.core.service.OAuthTokenService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialMaterialCodec;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.error.ErrorType;
import io.saasforge.externalautomation.core.CredentialIdentity;
import io.saasforge.externalautomation.core.ExternalCredentialAssociation;
import io.saasforge.externalautomation.core.ExternalSiteAccount;
import io.saasforge.externalautomation.port.ExternalAccountCredentialPort;
import io.saasforge.security.SecurityContext;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** External automation owns account semantics; the generic capability owns every long-term secret. */
public final class ManagedExternalAccountCredentials implements ExternalAccountCredentialPort {
    private final ExternalCredentialAuthority authority;
    private final CredentialRepository credentials;
    private final CredentialBindingRepository bindings;
    private final CredentialBindingService bindingService;
    private final CredentialAccessService access;
    private final OAuthTokenService tokens;
    private final CredentialMaterialCodec codec;
    private final CredentialUnitOfWork transactions;
    private final ObjectMapper json;
    private final Clock clock;

    public ManagedExternalAccountCredentials(ExternalCredentialAuthority authority, CredentialRepository credentials,
            CredentialBindingRepository bindings, CredentialBindingService bindingService, CredentialAccessService access,
            OAuthTokenService tokens, CredentialMaterialCodec codec, CredentialUnitOfWork transactions, ObjectMapper json, Clock clock) {
        this.authority = Objects.requireNonNull(authority); this.credentials = Objects.requireNonNull(credentials);
        this.bindings = Objects.requireNonNull(bindings); this.bindingService = Objects.requireNonNull(bindingService);
        this.access = Objects.requireNonNull(access); this.tokens = Objects.requireNonNull(tokens); this.codec = Objects.requireNonNull(codec);
        this.transactions = Objects.requireNonNull(transactions); this.json = Objects.requireNonNull(json); this.clock = Objects.requireNonNull(clock);
    }

    @Override public ExternalSiteAccount lockAccount(Long app, Long tenant, Long account, Long selected) { return authority.lockAccount(app, tenant, account, selected); }
    @Override public ExternalSiteAccount lockAccountAfterJob(AsyncJob job, Long account) { return authority.lockAccountAfterJob(job, account); }
    @Override public void requireCurrentExecution(AsyncJob job) { authority.requireCurrentExecution(job); }
    @Override public CredentialIdentity current(ExternalSiteAccount account) { return authority.current(account); }
    @Override public void requireUsable(ExternalSiteAccount account) { authority.requireUsable(account); }

    @Override public ExternalSiteAccount createAccount(SecurityContext context, ExternalSiteAccount draft, Long credentialId, Long connectionId) {
        var scope = new CredentialScope(context.appId(), context.tenantId());
        var root = credentials.find(scope, credentialId).orElseThrow(() -> new CredentialException(ErrorType.NOT_FOUND, "CREDENTIAL_NOT_FOUND"));
        var policy = authority.policy(draft);
        var command = new BindCredentialCommand(scope, root.id(), new CredentialConsumerRef(ExternalCredentialAuthority.TYPE, draft.accountId()),
                ExternalCredentialAuthority.PURPOSE, policy.target(), authority.scheme(draft, root, connectionId), connectionId, policy.scopes(), policy.audience());
        var created = new java.util.concurrent.atomic.AtomicReference<ExternalSiteAccount>();
        bindingService.bindCreatingConsumer(context, command, binding -> created.set(authority.stageNewAccount(context, draft, binding)));
        return Objects.requireNonNull(created.get());
    }

    @Override public ExternalCredentialAssociation bind(SecurityContext context, ExternalSiteAccount account, Long credentialId, Long connectionId) {
        if (!context.appId().equals(account.appId()) || !context.tenantId().equals(account.tenantId())) throw stale();
        var scope = new CredentialScope(context.appId(), context.tenantId());
        var root = credentials.findForUpdate(scope, credentialId).orElseThrow(() -> new CredentialException(ErrorType.NOT_FOUND, "CREDENTIAL_NOT_FOUND"));
        var policy = authority.policy(account);
        var scheme = authority.scheme(account, root, connectionId);
        unbind(context, account);
        var binding = bindingService.bind(context, new BindCredentialCommand(scope, root.id(), new CredentialConsumerRef(ExternalCredentialAuthority.TYPE,
                account.accountId()), ExternalCredentialAuthority.PURPOSE, policy.target(), scheme, connectionId, policy.scopes(), policy.audience()));
        return account.credentialAssociation().bind(root.id(), binding.id());
    }

    @Override public void unbind(SecurityContext context, ExternalSiteAccount account) {
        if (!context.appId().equals(account.appId()) || !context.tenantId().equals(account.tenantId())) throw stale();
        if (account.credentialAssociation().bindingId() == null) return;
        var scope = ExternalCredentialAuthority.scope(account);
        var old = bindings.findForUpdate(scope, account.credentialAssociation().bindingId()).orElseThrow(() -> new CredentialException(ErrorType.NOT_FOUND, "CREDENTIAL_BINDING_NOT_FOUND"));
        bindingService.unbind(context, scope, old.id(), old.versionNo());
    }

    @Override public MaterialLease openForJob(AsyncJob job, ExternalSiteAccount account, CredentialIdentity expected) {
        transactions.requireNoTransaction();
        Instant deadline = clock.instant().plusSeconds(60);
        if (job.timeoutAt() != null && job.timeoutAt().isBefore(deadline)) deadline = job.timeoutAt();
        if (!expected.equals(current(account))) throw stale();
        var binding = authority.requireUsable(account);
        var use = authority.use(job, account, deadline);
        if (binding.scheme() == CredentialAuthenticationScheme.OAUTH2_CLIENT_CREDENTIALS || binding.scheme() == CredentialAuthenticationScheme.OAUTH2_AUTHORIZATION_CODE) {
            var token = tokens.acquire(use, binding.id());
            try {
                if (token.requiredTlsIdentity() != null) throw new CredentialException(ErrorType.CONFLICT, "EXTERNAL_TOKEN_TLS_BINDING_REQUIRED");
                String material = json.writeValueAsString(Map.of("accessToken", token.token(), "tokenType", "Bearer"));
                Instant expiry = token.expiresAt().isBefore(deadline) ? token.expiresAt() : deadline;
                return lease(job, account, expected, material, expiry, token.permit(), token);
            } catch (RuntimeException | Error failure) { token.close(); throw failure; }
        }
        var material = access.openMaterial(use, binding.id(), (root, selected) -> {
            if (!expected.credentialId().equals(root.id()) || expected.materialVersion() != root.currentVersion()) throw stale();
        });
        try {
            byte[] bytes = codec.encode(material.material());
            String value;
            try { value = new String(bytes, StandardCharsets.UTF_8); }
            finally { Arrays.fill(bytes, (byte) 0); }
            return lease(job, account, expected, value, material.permit().expiresAt(), material.permit(), material);
        } catch (RuntimeException | Error failure) { material.close(); throw failure; }
    }

    private MaterialLease lease(AsyncJob job, ExternalSiteAccount snapshot, CredentialIdentity expected, String material,
            Instant deadline, CredentialUsePermit permit, AutoCloseable owner) {
        Runnable admission = () -> {
            transactions.requireNoTransaction();
            var denied = transactions.required(() -> {
                // Generic result writeback already locks the job first. Admission uses the same order.
                var live = authority.lockAccountAfterJob(job, snapshot.accountId());
                authority.requireCurrentExecution(job);
                if (!expected.equals(current(live)) || live.versionNo() != snapshot.versionNo()) throw stale();
                try { permit.consume(); return null; }
                catch (CredentialException rejected) { return rejected; }
            });
            // A denied material admission is an audit fact and commits before reporting the denial.
            if (denied != null) throw denied;
        };
        return new ManagedMaterialLease(expected, material, deadline, clock, admission, owner);
    }

    /** A static holder avoids javac's additional final plaintext capture in anonymous classes. */
    private static final class ManagedMaterialLease implements MaterialLease {
        private final CredentialIdentity identity;
        private final Instant deadline;
        private final Clock clock;
        private String value;
        private Runnable admission;
        private AutoCloseable owner;
        private boolean consumed;
        ManagedMaterialLease(CredentialIdentity identity, String value, Instant deadline, Clock clock,
                Runnable admission, AutoCloseable owner) {
            this.identity = identity; this.value = value; this.deadline = deadline; this.clock = clock;
            this.admission = admission; this.owner = owner;
        }
        @Override public CredentialIdentity identity() { return identity; }
        @Override public Instant deadline() { return deadline; }
        @Override public synchronized String credentialJson() { if (value == null) throw stale(); return value; }
        @Override public synchronized void admit() {
            if (value == null || !clock.instant().isBefore(deadline)) throw stale();
            if (consumed) throw new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_PERMIT_CONSUMED");
            consumed = true;
            admission.run();
            if (!clock.instant().isBefore(deadline)) throw stale();
        }
        @Override public synchronized void close() {
            value = null; admission = null;
            var cleanup = owner; owner = null;
            if (cleanup == null) return;
            try { cleanup.close(); } catch (Exception failure) { throw new IllegalStateException("EXTERNAL_CREDENTIAL_LEASE_CLOSE_FAILED"); }
        }
        @Override public String toString() { return "ExternalManagedMaterialLease[REDACTED]"; }
    }

    private static CredentialException stale() { return new CredentialException(ErrorType.CONFLICT, "EXTERNAL_CREDENTIAL_IDENTITY_STALE"); }
}

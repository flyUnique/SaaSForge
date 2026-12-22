package io.saasforge.credential.core.service;

import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialKind;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialPurpose;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.oauth.model.OAuthClientConfiguration;
import io.saasforge.credential.core.oauth.model.OAuthClientRegistration;
import io.saasforge.credential.core.oauth.model.OAuthConnection;
import io.saasforge.credential.core.oauth.model.OAuthRefreshGrant;
import io.saasforge.credential.core.oauth.model.OAuthTokenCacheKey;
import io.saasforge.credential.core.oauth.model.OAuthTokenOperation;
import io.saasforge.credential.core.oauth.model.OAuthTokenResponse;
import io.saasforge.credential.core.oauth.model.OAuthTokenSet;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialCipherPort;
import io.saasforge.credential.port.CredentialLifecyclePort;
import io.saasforge.credential.port.CredentialBindingLifecyclePort;
import io.saasforge.credential.port.CredentialMaterialCodec;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.credential.port.oauth.OAuthExecutionContextPort;
import io.saasforge.credential.port.oauth.OAuthRepository;
import io.saasforge.credential.port.oauth.OAuthTokenEndpointPort;
import io.saasforge.credential.port.oauth.OAuthTokenResponseCodec;
import io.saasforge.credential.port.oauth.OAuthOperationJobPort;
import io.saasforge.credential.port.oauth.OAuthAuthorizationOperationPort;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.PrincipalType;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Supplier;

/** Native OAuth calls use their own durable ledger; they never replay a business HTTP request. */
public final class OAuthTokenService implements CredentialLifecyclePort, CredentialBindingLifecyclePort {
    private static final Duration RETURNED_MATERIAL_RETENTION = Duration.ofHours(24);
    private record Selection(OAuthClientRegistration registration, OAuthConnection connection, OAuthTokenCacheKey key,
            OAuthTokenSet token, OAuthTokenOperation operation, String error) {
        Selection(OAuthClientRegistration registration, OAuthConnection connection, OAuthTokenCacheKey key,
                OAuthTokenSet token, OAuthTokenOperation operation) { this(registration, connection, key, token, operation, null); }
    }
    private static final Set<String> NON_CONSUMING_ERRORS = Set.of("OAUTH_INVALID_REQUEST", "OAUTH_INVALID_CLIENT",
            "OAUTH_UNAUTHORIZED_CLIENT", "OAUTH_UNSUPPORTED_GRANT_TYPE", "OAUTH_INVALID_SCOPE", "OAUTH_INVALID_TARGET");
    private final CredentialRepository records;
    private final CredentialBindingRepository bindings;
    private final OAuthRepository oauth;
    private final CredentialAccessService access;
    private final CredentialCipherPort cipher;
    private final OAuthTokenResponseCodec responses;
    private final OAuthTokenEndpointPort endpoint;
    private final OAuthExecutionContextPort execution;
    private final OAuthOperationJobPort jobs;
    private final OAuthAuthorizationOperationPort authorizations;
    private final CredentialUnitOfWork transactions;
    private final Supplier<Long> ids;
    private final Clock clock;
    private final OAuthTlsSupport tls;

    public OAuthTokenService(CredentialRepository records, CredentialBindingRepository bindings, OAuthRepository oauth,
            CredentialAccessService access, CredentialCipherPort cipher, CredentialMaterialCodec materialCodec,
            OAuthTokenResponseCodec responses, OAuthTokenEndpointPort endpoint, OAuthExecutionContextPort execution, OAuthOperationJobPort jobs,
            OAuthAuthorizationOperationPort authorizations,
            CredentialUnitOfWork transactions, Supplier<Long> ids, Clock clock, OAuthTlsSupport tls) {
        this.records = Objects.requireNonNull(records);
        this.bindings = Objects.requireNonNull(bindings);
        this.oauth = Objects.requireNonNull(oauth);
        this.access = Objects.requireNonNull(access);
        this.cipher = Objects.requireNonNull(cipher);
        Objects.requireNonNull(materialCodec);
        this.responses = Objects.requireNonNull(responses);
        this.endpoint = Objects.requireNonNull(endpoint);
        this.execution = Objects.requireNonNull(execution);
        this.jobs = Objects.requireNonNull(jobs);
        this.authorizations = Objects.requireNonNull(authorizations);
        this.transactions = Objects.requireNonNull(transactions);
        this.ids = Objects.requireNonNull(ids);
        this.clock = Objects.requireNonNull(clock);
        this.tls = Objects.requireNonNull(tls);
    }

    public OAuthTokenLease acquire(CredentialUseContext context, Long bindingId) {
        transactions.requireNoTransaction();
        long waitBudget = Math.max(0, Duration.between(clock.instant(), context.deadline()).toNanos());
        long started = System.nanoTime();
        OAuthTokenOperation observed = null;
        for (;;) {
            if (observed != null) {
                var current = oauth.operation(context.scope(), observed.id(), false).orElseThrow(() -> failure("OAUTH_OPERATION_NOT_FOUND"));
                if (current.state() == OAuthTokenOperation.State.UNKNOWN || current.state() == OAuthTokenOperation.State.FAILED
                        || current.state() == OAuthTokenOperation.State.CANCELLED) {
                    // UNKNOWN terminates this demand. Only a later independent CC demand may create another generation.
                    boolean unused = "OAUTH_NOT_SENT".equals(current.errorCode()) || "OAUTH_QUEUE_DEADLINE".equals(current.errorCode())
                            || "OAUTH_EXECUTION_DEADLINE_NOT_SENT".equals(current.errorCode());
                    if (current.refreshGrantId() != null && !unused && !definiteRequestRejection(current, current.errorCode())) throw failure("OAUTH_REAUTH_REQUIRED");
                    throw failure(!unused && current.errorCode() != null && !"OAUTH_RESULT_UNKNOWN".equals(current.errorCode())
                            ? current.errorCode() : "OAUTH_TOKEN_UNAVAILABLE");
                }
            }
            Selection selection;
            try (var lease = access.openMaterial(context, bindingId)) {
                selection = transactions.required(() -> select(context, lease.credential(), lease.binding(), true));
            }
            if (selection.error() != null) throw failure(selection.error());
            if (selection.token() != null) return lease(context, bindingId, selection.token());
            if (selection.operation() != null) {
                var operation = selection.operation();
                observed = operation;
                if (operation.state() == OAuthTokenOperation.State.RETURNED || !clock.instant().isBefore(operation.effectiveDeadline())) {
                    recover(context.scope(), operation.id());
                    continue;
                }
                if (System.nanoTime() - started >= waitBudget || !clock.instant().isBefore(context.deadline())) {
                    throw failure("OAUTH_TOKEN_WAIT_DEADLINE");
                }
                if (Thread.currentThread().isInterrupted()) throw failure("OAUTH_TOKEN_WAIT_INTERRUPTED");
                LockSupport.parkNanos(Math.min(25_000_000L, Math.max(1, waitBudget - (System.nanoTime() - started))));
            }
        }
    }

    public Long prepareOperation(CredentialUseContext context, Long bindingId) {
        try (var lease = access.openMaterial(context, bindingId)) {
            var selected = transactions.required(() -> select(context, lease.credential(), lease.binding(), true));
            if (selected.error() != null) throw failure(selected.error());
            if (selected.operation() == null) throw failure("OAUTH_OPERATION_NOT_REQUIRED");
            return selected.operation().id();
        }
    }

    private Selection select(CredentialUseContext context, CredentialRecord snapshot, CredentialBinding snapshotBinding, boolean create) {
        tls.lock(context.scope(), snapshot.id(), snapshotBinding.id());
        var root = root(context.scope(), snapshot.id());
        var binding = bindings.findForUpdate(context.scope(), snapshotBinding.id()).orElseThrow(() -> failure("CREDENTIAL_BINDING_NOT_FOUND"));
        if (root.currentVersion() != snapshot.currentVersion() || root.versionNo() != snapshot.versionNo()
                || binding.versionNo() != snapshotBinding.versionNo() || binding.status() != CredentialBinding.Status.ACTIVE) {
            throw failure("CREDENTIAL_PERMIT_STALE");
        }
        var registration = oauth.registration(context.scope(), root.id(), true).orElseThrow(() -> failure("OAUTH_REGISTRATION_REQUIRED"));
        requirePolicy(root, binding, registration);
        var config = registration.configuration();
        OAuthConnection connection = null;
        if (binding.scheme() == CredentialAuthenticationScheme.OAUTH2_AUTHORIZATION_CODE) {
            connection = connection(context.scope(), binding.oauthConnectionId());
            if (!connection.credentialId().equals(root.id()) || !connection.registrationId().equals(registration.id())
                    || connection.status() != OAuthConnection.Status.READY || !connection.consentScopes().containsAll(binding.allowedScopes())
                    || binding.audience() != null && !connection.consentAudiences().contains(binding.audience())) {
                throw failure("OAUTH_REAUTH_REQUIRED");
            }
        }
        String tlsIdentity = tls.identity(context.scope(), root.id(), true);
        if (connection != null && !Objects.equals(connection.authorizedTlsIdentity(), tlsIdentity)) throw failure("OAUTH_REAUTH_REQUIRED");
        var key = new OAuthTokenCacheKey(context.scope(), root.id(), root.currentVersion(), root.policyGeneration(),
                OAuthTokenCacheKey.Owner.BINDING, connection == null ? null : connection.id(),
                connection == null ? null : connection.generation(), binding.id(), binding.bindingGeneration(),
                binding.allowedScopes(), binding.audience(), tlsIdentity);
        Instant now = clock.instant();
        var cached = oauth.token(context.scope(), key.hash(), true).orElse(null);
        if (cached != null && cached.usableAt(now, binding.allowedScopes()) && now.isBefore(cached.refreshAfter())) {
            return new Selection(registration, connection, key, cached, null);
        }
        // Initial code exchange may succeed without a refresh token. Reuse only an explicitly consented seed.
        if (cached == null && connection != null) {
            var seed = seed(root, connection, binding, tlsIdentity, now);
            if (seed != null) {
                cached = copySeed(key, seed, now);
                return new Selection(registration, connection, key, cached, null);
            }
        }
        OAuthRefreshGrant grant = connection == null ? null : oauth.grant(context.scope(), connection.id(), true)
                .orElseThrow(() -> failure("OAUTH_REAUTH_REQUIRED"));
        Long family = grant == null ? null : grant.id();
        var active = oauth.activeOperation(context.scope(), root.id(), key.hash(), family).orElse(null);
        if (active != null) {
            return new Selection(registration, connection, key,
                    cached != null && cached.usableAt(now, binding.allowedScopes()) ? cached : null, active);
        }
        if (grant != null && (grant.state() != OAuthRefreshGrant.State.READY
                || grant.expiresAt() != null && !grant.expiresAt().isAfter(now))) {
            if (cached != null && cached.usableAt(now, binding.allowedScopes())) return new Selection(registration, connection, key, cached, null);
            markUnrefreshableConnection(root, connection, grant, "credential-oauth-expired:" + connection.id(), now);
            return new Selection(registration, connection, key, null, null, "OAUTH_REAUTH_REQUIRED");
        }
        if (!create) return new Selection(registration, connection, key, cached, null);
        var history = oauth.acquisitionHistory(context.scope(), root.id(), key.hash(), now.minusSeconds(300));
        if (history.configurationFailure()) throw failure("OAUTH_CONFIGURATION_CORRECTION_REQUIRED");
        if (grant == null && history.recentAttempts() >= 3) throw failure("OAUTH_ACQUISITION_COOLDOWN");
        Long id = ids.get();
        Instant deadline = context.deadline();
        if (!now.isBefore(deadline)) throw failure("OAUTH_OPERATION_DEADLINE");
        long generation = grant == null ? Math.addExact(history.maximumGeneration(), 1) : Math.addExact(grant.generation(), 1);
        var operation = new OAuthTokenOperation(id, key, registration.id(), grant == null ? OAuthTokenOperation.Kind.CLIENT_CREDENTIALS
                : OAuthTokenOperation.Kind.REFRESH, family, grant == null ? null : grant.refreshVersion(), generation, null,
                context.consumer(), context.consumerVersion(), context.purpose(), java.net.URI.create(binding.targetOrigin()),
                context.securityContext().actor().actorType() == PrincipalType.SYS_USER ? context.securityContext().actor().actorId() : null,
                context.executionReference(), deadline, OAuthTokenOperation.State.PREPARED, null, null, null, null, null, 0, now, now, null, config.tokenPolicy().timeoutSeconds(), null);
        if (grant != null) save(grant.claim(id, deadline, operation.nativeExecutionReference(), now), grant.versionNo());
        oauth.insertOperation(operation);
        jobs.schedule(operation);
        return new Selection(registration, connection, key, null, operation);
    }

    public void dispatchAndRecord(CredentialScope scope, Long operationId, Long jobId, int attempt) {
        transactions.requireNoTransaction();
        var initial = oauth.operation(scope, operationId, false).orElseThrow(() -> failure("OAUTH_OPERATION_NOT_FOUND"));
        if (initial.state() != OAuthTokenOperation.State.PREPARED) return;
        var snapshot = transactions.required(() -> {
            execution.requireRunningJob(scope, operationId, jobId, attempt);
            tls.lockOperation(initial);
            root(scope, initial.key().credentialId());
            var current = oauth.operation(scope, operationId, true).orElseThrow();
            if (current.state() != OAuthTokenOperation.State.PREPARED || current.execution() != null) return null;
            if (!clock.instant().isBefore(current.deadline())) {
                terminate(current, OAuthTokenOperation.State.CANCELLED, "OAUTH_QUEUE_DEADLINE");
                return null;
            }
            requireFence(current);
            var started = current.startExecution(jobId, attempt, clock.instant());
            save(started, current.versionNo());
            if (current.refreshGrantId() != null && current.kind() != OAuthTokenOperation.Kind.REVOKE) {
                var grant = oauth.grant(scope, current.key().connectionId(), true).orElseThrow();
                save(grant.executionDeadline(current.id(), current.generation(), started.requestDeadline(),
                        current.nativeExecutionReference(), clock.instant()), grant.versionNo());
            }
            return started;
        });
        if (snapshot == null) return;
        boolean dispatchedByThisCall = false;
        try (var client = nativeClient(snapshot); var certificate = tls.open(snapshot)) {
            var registration = oauth.registration(scope, snapshot.key().credentialId(), false).orElseThrow();
            var material = client.client();
            if (material.authentication() != registration.configuration().clientAuthentication()) throw failure("OAUTH_CLIENT_MATERIAL_MISMATCH");
            String refresh = null;
            if (snapshot.kind() == OAuthTokenOperation.Kind.REFRESH) {
                var grant = oauth.grant(scope, snapshot.key().connectionId(), false).orElseThrow();
                refresh = decrypt(scope, grant.id(), grant.refreshVersion(), "REFRESH_TOKEN", CredentialPurpose.OAUTH_REFRESH_TOKEN, grant.secret());
            }
            String revocation = snapshot.kind() == OAuthTokenOperation.Kind.REVOKE
                    ? decrypt(scope, snapshot.id(), snapshot.generation(), "REVOCATION_TOKEN", CredentialPurpose.OAUTH_REVOCATION_TOKEN, snapshot.revocation().token()) : null;
            try (var prepared = endpoint.prepare(new OAuthTokenEndpointPort.Request(snapshot, registration.configuration(), material, refresh, client.code(), client.verifier(), revocation, certificate.sslContext()))) {
                transactions.required(() -> {
                    execution.requireRunningJob(scope, operationId, jobId, attempt);
                    tls.lockOperation(snapshot);
                    certificate.admit();
                    client.admit();
                    var current = oauth.operation(scope, operationId, true).orElseThrow();
                    if (current.state() != OAuthTokenOperation.State.PREPARED || !clock.instant().isBefore(current.requestDeadline())
                            || !snapshot.execution().equals(current.execution())) throw failure("OAUTH_OPERATION_DEADLINE");
                    requireFence(current);
                    save(current.dispatched(clock.instant()), current.versionNo());
                    return null;
                });
                dispatchedByThisCall = true;
                OAuthTokenEndpointPort.Response result = prepared.send();
                byte[] bytes = result.body();
                try {
                    if (bytes.length > registration.configuration().tokenPolicy().maximumResponseBytes()) throw new OAuthTokenEndpointPort.Failure(false);
                    var envelope = cipher.encrypt(scope, snapshot.id(), snapshot.generation(), "NATIVE_RESPONSE", CredentialPurpose.OAUTH_RETURNED_RESPONSE, bytes);
                    transactions.required(() -> {
                        root(scope, snapshot.key().credentialId());
                        var current = oauth.operation(scope, operationId, true).orElseThrow();
                        if (current.state() != OAuthTokenOperation.State.DISPATCHED) return null;
                        if (!clock.instant().isBefore(current.requestDeadline())) terminate(current, OAuthTokenOperation.State.UNKNOWN, "OAUTH_LATE_RESPONSE");
                        else save(current.returned(result.status(), envelope, clock.instant()), current.versionNo());
                        return null;
                    });
                } finally { Arrays.fill(bytes, (byte) 0); }
            }
        } catch (RuntimeException error) {
            boolean notSent = !dispatchedByThisCall || error instanceof OAuthTokenEndpointPort.Failure transport && transport.definitelyNotSent();
            boolean ownsDispatch = dispatchedByThisCall;
            transactions.required(() -> {
                root(scope, snapshot.key().credentialId());
                var current = oauth.operation(scope, operationId, true).orElseThrow();
                if (current.state() == OAuthTokenOperation.State.PREPARED || ownsDispatch && notSent && current.state() == OAuthTokenOperation.State.DISPATCHED) {
                    String reason = current.state() == OAuthTokenOperation.State.PREPARED && error instanceof CredentialException known
                            && known.getMessage().startsWith("OAUTH_") ? safeError(known.getMessage()) : "OAUTH_NOT_SENT";
                    terminate(current, OAuthTokenOperation.State.FAILED, reason);
                } else if (ownsDispatch && current.state() == OAuthTokenOperation.State.DISPATCHED) terminate(current, OAuthTokenOperation.State.UNKNOWN, "OAUTH_RESULT_UNKNOWN");
                return null;
            });
            throw failure(snapshot.refreshGrantId() != null && !notSent ? "OAUTH_REAUTH_REQUIRED" : "OAUTH_TOKEN_UNAVAILABLE");
        }
    }

    private OAuthNativeClientLease nativeClient(OAuthTokenOperation snapshot) {
        if (snapshot.kind() == OAuthTokenOperation.Kind.CODE_EXCHANGE || snapshot.kind() == OAuthTokenOperation.Kind.REVOKE) return authorizations.openClient(snapshot);
        var context = execution.restore(snapshot);
        if (!context.scope().equals(snapshot.scope()) || !context.executionReference().equals(snapshot.nativeExecutionReference())) throw failure("OAUTH_EXECUTION_SOURCE_INVALID");
        var lease = access.openMaterial(context, snapshot.key().bindingId(), (record, binding) -> {
            requireIdentity(record, snapshot);
            var current = oauth.operation(snapshot.scope(), snapshot.id(), true).orElseThrow();
            if (current.state() != OAuthTokenOperation.State.PREPARED) throw failure("OAUTH_OPERATION_BUSY");
            requireFence(current);
        });
        try {
            if (!(lease.material() instanceof CredentialMaterial.OAuth2Client client)) throw failure("OAUTH_CLIENT_MATERIAL_MISMATCH");
            return new OAuthNativeClientLease(client, null, null, snapshot.requestDeadline(), clock, lease.permit()::consume, lease::close);
        } catch (RuntimeException error) { lease.close(); throw error; }
    }

    public void publish(CredentialScope scope, Long operationId) {
        publish(scope, operationId, false);
    }

    private void publish(CredentialScope scope, Long operationId, boolean inCleanup) {
        var snapshot = oauth.operation(scope, operationId, false).orElseThrow(() -> failure("OAUTH_OPERATION_NOT_FOUND"));
        String error;
        try {
            error = publicationUnit(inCleanup, () -> {
                tls.lock(scope, snapshot.key().credentialId(), snapshot.key().bindingId());
                var root = root(scope, snapshot.key().credentialId());
                var current = oauth.operation(scope, operationId, true).orElseThrow();
                if (current.state() != OAuthTokenOperation.State.RETURNED) return null;
                if (expireReturned(current)) return null;
                // Publication may recover after the deadline, but only a response returned before it is evidence.
                if (current.kind() == OAuthTokenOperation.Kind.REVOKE) {
                    authorizations.validatePublication(current);
                    if (!current.returnedAt().isBefore(current.requestDeadline())) throw failure("OAUTH_LATE_RESPONSE");
                    if (current.responseStatus() == 200) { finishPublication(current); return null; }
                    terminate(current, current.responseStatus() >= 500 ? OAuthTokenOperation.State.UNKNOWN : OAuthTokenOperation.State.FAILED, "OAUTH_REMOTE_REVOCATION_FAILED");
                    return "OAUTH_REMOTE_REVOCATION_FAILED";
                }
                requireIdentity(root, current);
                try { if (!Objects.equals(tls.identity(scope, root.id(), false), current.key().tlsIdentity())) throw failure("OAUTH_TLS_IDENTITY_STALE"); }
                catch (CredentialException unavailable) { throw failure("OAUTH_TLS_IDENTITY_STALE"); }
                requireFence(current);
                if (current.kind() == OAuthTokenOperation.Kind.CODE_EXCHANGE) authorizations.validatePublication(current);
                if (!current.returnedAt().isBefore(current.requestDeadline())) throw failure("OAUTH_LATE_RESPONSE");
                var registration = oauth.registration(scope, root.id(), true).orElseThrow();
                byte[] response = cipher.decrypt(scope, current.id(), current.generation(), "NATIVE_RESPONSE", CredentialPurpose.OAUTH_RETURNED_RESPONSE, current.returnedResponse());
                OAuthTokenResponse result;
                try { result = responses.decode(current.responseStatus(), response); }
                finally { Arrays.fill(response, (byte) 0); }
                if (result instanceof OAuthTokenResponse.Failure rejected) {
                    String code = "OAUTH_" + rejected.error().name();
                    boolean uncertain = current.responseStatus() >= 500;
                    terminate(current, uncertain ? OAuthTokenOperation.State.UNKNOWN : OAuthTokenOperation.State.FAILED, code);
                    return current.refreshGrantId() != null && !definiteRequestRejection(current, code) ? "OAUTH_REAUTH_REQUIRED" : code;
                }
                var success = (OAuthTokenResponse.Success) result;
                Long ttl = success.expiresIn() == null ? registration.configuration().tokenPolicy().fixedTtlSeconds() : success.expiresIn();
                if (ttl == null) throw failure("OAUTH_TOKEN_EXPIRY_REQUIRED");
                Set<String> granted = success.scopes() == null ? current.key().scopes() : success.scopes();
                boolean codeExchange = current.kind() == OAuthTokenOperation.Kind.CODE_EXCHANGE;
                if (codeExchange ? !current.key().scopes().containsAll(granted) : !granted.containsAll(current.key().scopes())) throw failure("OAUTH_TOKEN_SCOPE_INSUFFICIENT");
                if (current.refreshGrantId() != null) {
                    var grant = oauth.grant(scope, current.key().connectionId(), true).orElseThrow();
                    long version = grant.refreshVersion();
                    var secret = grant.secret();
                    Instant expiry = grant.expiresAt();
                    if (success.refreshToken() != null) {
                        version = Math.addExact(version, 1);
                        secret = encrypt(scope, grant.id(), version, "REFRESH_TOKEN", CredentialPurpose.OAUTH_REFRESH_TOKEN, success.refreshToken());
                        expiry = success.refreshExpiresIn() == null ? null : current.returnedAt().plusSeconds(success.refreshExpiresIn());
                    }
                    save(grant.resolve(version, secret, codeExchange ? granted : grant.consentScopes(), expiry, secret == null ? OAuthRefreshGrant.State.NO_REFRESH_TOKEN
                            : OAuthRefreshGrant.State.READY, current.nativeExecutionReference(), clock.instant()), grant.versionNo());
                }
                if (codeExchange) authorizations.publishAuthorization(current, granted);
                var old = oauth.token(scope, current.key().hash(), true).orElse(null);
                if (!cachePublicationAllowed(root, current)) {
                    if (old != null && old.state() == OAuthTokenSet.State.AVAILABLE
                            && !oauth.updateToken(old.invalidate(current.nativeExecutionReference(), clock.instant()), old.tokenVersion())) {
                        throw failure("OAUTH_CAS_CONFLICT");
                    }
                    finishPublication(current);
                    return null;
                }
                long tokenVersion = old == null ? 1 : Math.addExact(old.tokenVersion(), 1);
                Long tokenId = old == null ? ids.get() : old.id();
                Instant expiry = current.returnedAt().plusSeconds(ttl);
                var token = new OAuthTokenSet(tokenId, current.key(), tokenVersion,
                        encrypt(scope, tokenId, tokenVersion, "ACCESS_TOKEN", CredentialPurpose.OAUTH_ACCESS_TOKEN, success.accessToken()),
                        expiry, expiry.minus(Duration.ofSeconds(ttl).dividedBy(10).compareTo(Duration.ofSeconds(60)) < 0
                                ? Duration.ofSeconds(ttl).dividedBy(10) : Duration.ofSeconds(60)), granted, OAuthTokenSet.State.AVAILABLE,
                        current.id(), current.nativeExecutionReference(), old == null ? clock.instant() : old.createdAt(), clock.instant());
                if (old == null) oauth.insertToken(token); else if (!oauth.updateToken(token, old.tokenVersion())) throw failure("OAUTH_CAS_CONFLICT");
                finishPublication(current);
                return null;
            });
        } catch (RuntimeException rejected) {
            String code = rejected instanceof CredentialException known ? known.getMessage() : null;
            if (code == null || !code.startsWith("OAUTH_") || "OAUTH_CAS_CONFLICT".equals(code)) {
                // Roll back every partial cache/grant write. A durable returned fact remains recoverable.
                throw failure("OAUTH_PUBLICATION_UNAVAILABLE");
            }
            try {
                error = publicationUnit(inCleanup, () -> {
                    root(scope, snapshot.key().credentialId());
                    var current = oauth.operation(scope, operationId, true).orElseThrow();
                    if (current.state() != OAuthTokenOperation.State.RETURNED) return null;
                    terminate(current, OAuthTokenOperation.State.UNKNOWN, safeError(code));
                    return current.refreshGrantId() == null ? safeError(code) : "OAUTH_REAUTH_REQUIRED";
                });
            } catch (RuntimeException terminalizationFailure) {
                if (!inCleanup) throw terminalizationFailure;
                // The terminalization savepoint also rolls back partial grant and connection changes.
                throw failure("OAUTH_PUBLICATION_UNAVAILABLE");
            }
        }
        if (error != null) throw failure(error);
    }

    private <T> T publicationUnit(boolean inCleanup, Supplier<T> operation) {
        // Native publication owns its normal transaction. Cleanup must retain its original job and resource locks.
        return inCleanup ? transactions.nested(operation) : transactions.required(operation);
    }

    public void recover(CredentialScope scope, Long operationId) {
        var snapshot = oauth.operation(scope, operationId, false).orElseThrow(() -> failure("OAUTH_OPERATION_NOT_FOUND"));
        if (snapshot.state() == OAuthTokenOperation.State.RETURNED) { publish(scope, operationId); return; }
        transactions.required(() -> {
            root(scope, snapshot.key().credentialId());
            var current = oauth.operation(scope, operationId, true).orElseThrow();
            expireOperation(current, clock.instant());
            return null;
        });
    }

    private boolean expireOperation(OAuthTokenOperation current, Instant cutoff) {
        if (cutoff.isBefore(current.effectiveDeadline())) return false;
        if (current.state() == OAuthTokenOperation.State.DISPATCHED) {
            terminate(current, OAuthTokenOperation.State.UNKNOWN, "OAUTH_RESULT_UNKNOWN");
            return true;
        }
        if (current.state() == OAuthTokenOperation.State.PREPARED) {
            terminate(current, OAuthTokenOperation.State.CANCELLED,
                    current.execution() == null ? "OAUTH_QUEUE_DEADLINE" : "OAUTH_EXECUTION_DEADLINE_NOT_SENT");
            return true;
        }
        return false;
    }

    private boolean expireReturned(OAuthTokenOperation current) {
        if (current.state() != OAuthTokenOperation.State.RETURNED
                || clock.instant().isBefore(current.returnedAt().plus(RETURNED_MATERIAL_RETENTION))) {
            return false;
        }
        terminate(current, OAuthTokenOperation.State.UNKNOWN, "OAUTH_RETURNED_MATERIAL_EXPIRED");
        return true;
    }

    public void jobTerminated(CredentialScope scope, Long operationId, Long jobId, int attempt) {
        transactions.required(() -> {
            execution.requireTerminatedJob(scope, operationId, jobId, attempt);
            var snapshot = oauth.operation(scope, operationId, false).orElseThrow(() -> failure("OAUTH_OPERATION_NOT_FOUND"));
            root(scope, snapshot.key().credentialId());
            var current = oauth.operation(scope, operationId, true).orElseThrow();
            if (current.execution() != null && (!current.execution().jobId().equals(jobId) || current.execution().attempt() != attempt)) return null;
            if (current.state() == OAuthTokenOperation.State.PREPARED) terminate(current, OAuthTokenOperation.State.CANCELLED, "OAUTH_NOT_SENT");
            else if (current.state() == OAuthTokenOperation.State.DISPATCHED) terminate(current, OAuthTokenOperation.State.UNKNOWN, "OAUTH_RESULT_UNKNOWN");
            return null;
        });
        // A known returned fact is recovered by its native publication path, never overwritten by the Job outcome.
        recover(scope, operationId);
    }

    public void lockForMaintenance(CredentialScope scope,Long credentialId) {
        var snapshot=records.find(scope,credentialId).orElseThrow(() -> failure("CREDENTIAL_NOT_FOUND"));
        if (snapshot.kind() == CredentialKind.OAUTH2_CLIENT && oauth.registration(scope, credentialId, false).isPresent()) {
            tls.lock(scope, credentialId, null);
        } else {
            beforeLock(scope, credentialId);
            root(scope, credentialId);
            if (snapshot.kind() == CredentialKind.OAUTH2_CLIENT && oauth.registration(scope, credentialId, false).isPresent()) {
                throw failure("OAUTH_TLS_PLAN_CHANGED");
            }
        }
        root(scope,credentialId);
    }
    /** Publication/recovery only, never native dispatch. Returned secret copies have a bounded 24h recovery window. */
    public int cleanupSecrets(CredentialScope scope, Long credentialId, String source) {
        return cleanupSecrets(scope, credentialId, clock.instant(), source);
    }

    int cleanupSecrets(CredentialScope scope, Long credentialId, Instant cutoff, String source) {
        return transactions.required(() -> {
            lockForMaintenance(scope, credentialId);
            int count = 0;
            for (var snapshot : oauth.activeOperations(scope, credentialId, null)) {
                var current = oauth.operation(scope, snapshot.id(), true).orElseThrow();
                if (expireReturned(current) || expireOperation(current, cutoff)) {
                    count++;
                } else if (current.state() == OAuthTokenOperation.State.RETURNED) {
                    try {
                        publish(scope, current.id(), true);
                    } catch (CredentialException unavailable) {
                        // Publication rolls back to its savepoint; a bounded return can still be recovered.
                    }
                    if (oauth.operation(scope, current.id(), false).orElseThrow().state() != current.state()) count++;
                }
            }
            var now = clock.instant();
            for (var token : oauth.availableTokens(scope, credentialId, null, null)) {
                if (token.state() == OAuthTokenSet.State.AVAILABLE && !cutoff.isBefore(token.expiresAt())) {
                    if (!oauth.updateToken(token.invalidate(source, now), token.tokenVersion())) throw failure("OAUTH_CAS_CONFLICT");
                    count++;
                }
            }
            for (var snapshot : oauth.connections(scope, credentialId)) {
                var connection = connection(scope, snapshot.id());
                var grant = oauth.grant(scope, connection.id(), true).orElse(null);
                if (grant != null && grant.state() == OAuthRefreshGrant.State.READY && grant.expiresAt() != null
                        && !cutoff.isBefore(grant.expiresAt())) {
                    save(grant.invalidate(OAuthRefreshGrant.State.REAUTH_REQUIRED, source, now), grant.versionNo());
                    grant = oauth.grant(scope, connection.id(), true).orElseThrow();
                    count++;
                }
                if (grant != null && markUnrefreshableConnection(records.find(scope, credentialId).orElseThrow(),
                        connection, grant, source, now)) count++;
            }
            return count;
        });
    }

    private OAuthTokenLease lease(CredentialUseContext context, Long bindingId, OAuthTokenSet token) {
        io.saasforge.credential.port.CredentialUseConstraint constraint = (root, binding) -> {
            if (!root.id().equals(token.key().credentialId()) || !root.scope().equals(token.scope())
                    || !binding.id().equals(token.key().bindingId()) || !binding.scope().equals(token.scope())
                    || root.currentVersion() != token.key().credentialVersion() || root.policyGeneration() != token.key().policyGeneration()
                    || binding.bindingGeneration() != token.key().bindingGeneration()) throw failure("OAUTH_TOKEN_STALE");
            if (!Objects.equals(tls.identity(context.scope(), root.id(), true), token.key().tlsIdentity())) throw failure("OAUTH_TOKEN_STALE");
            var live = oauth.token(context.scope(), token.key().hash(), true).orElseThrow(() -> failure("OAUTH_TOKEN_STALE"));
            if (live.tokenVersion() != token.tokenVersion() || !live.usableAt(clock.instant(), binding.allowedScopes())) throw failure("OAUTH_TOKEN_STALE");
            if (token.key().connectionId() != null) {
                var connection = connection(context.scope(), token.key().connectionId());
                if (connection.status() != OAuthConnection.Status.READY || connection.generation() != token.key().connectionGeneration()) throw failure("OAUTH_REAUTH_REQUIRED");
            }
        };
        var material = access.openMaterial(context, bindingId, constraint);
        try {
            var registration = oauth.registration(context.scope(), token.key().credentialId(), false).orElseThrow(() -> failure("OAUTH_REGISTRATION_REQUIRED"));
            String requiredTls = registration.configuration().tokenPolicy().certificateBoundAccessTokens() ? token.key().tlsIdentity() : null;
            if (registration.configuration().tokenPolicy().certificateBoundAccessTokens() && requiredTls == null) throw failure("OAUTH_TLS_IDENTITY_UNAVAILABLE");
            String plaintext = decrypt(context.scope(), token.id(), token.tokenVersion(), "ACCESS_TOKEN", CredentialPurpose.OAUTH_ACCESS_TOKEN, token.secret());
            return new OAuthTokenLease(plaintext, token.expiresAt(), material, () -> invalidate(token, "oauth-resource-401:" + token.operationId()), constraint, requiredTls);
        } catch (RuntimeException error) { material.close(); throw error; }
    }

    private void invalidate(OAuthTokenSet token, String source) {
        transactions.required(() -> {
            root(token.scope(), token.key().credentialId());
            var live = oauth.token(token.scope(), token.key().hash(), true).orElse(null);
            if (live != null && live.tokenVersion() == token.tokenVersion() && live.state() == OAuthTokenSet.State.AVAILABLE) {
                if (!oauth.updateToken(live.invalidate(source, clock.instant()), live.tokenVersion())) throw failure("OAUTH_CAS_CONFLICT");
            }
            return null;
        });
    }

    private static boolean definiteRequestRejection(OAuthTokenOperation operation, String error) {
        return operation.kind() == OAuthTokenOperation.Kind.REFRESH && operation.responseStatus() != null
                && operation.responseStatus() >= 400 && operation.responseStatus() < 500 && NON_CONSUMING_ERRORS.contains(error);
    }
    private boolean markUnrefreshableConnection(CredentialRecord root, OAuthConnection connection,
            OAuthRefreshGrant grant, String source, Instant now) {
        if (connection.status() != OAuthConnection.Status.READY
                || grant.state() == OAuthRefreshGrant.State.IN_FLIGHT
                || grant.state() == OAuthRefreshGrant.State.READY && (grant.expiresAt() == null || now.isBefore(grant.expiresAt()))
                || oauth.hasUsableConnectionToken(root, connection, now)) return false;
        var next = connection.withStatus(OAuthConnection.Status.REAUTH_REQUIRED, MetadataMaintenanceActor.system(source), now);
        if (!oauth.updateConnection(next, connection.versionNo())) throw failure("OAUTH_CAS_CONFLICT");
        return true;
    }

    private void terminate(OAuthTokenOperation operation, OAuthTokenOperation.State state, String error) {
        String source = operation.nativeExecutionReference();
        if (operation.refreshGrantId() != null) {
            var grant = oauth.grant(operation.scope(), operation.key().connectionId(), true).orElseThrow();
            if (grant.generation() == operation.generation() && operation.id().equals(grant.operationId())) {
                boolean materialDefinitelyUnused = operation.state() == OAuthTokenOperation.State.PREPARED || "OAUTH_NOT_SENT".equals(error) || definiteRequestRejection(operation, error);
                if (state == OAuthTokenOperation.State.UNKNOWN || !materialDefinitelyUnused) {
                    save(grant.invalidate(OAuthRefreshGrant.State.REAUTH_REQUIRED, source, clock.instant()), grant.versionNo());
                    var connection = connection(operation.scope(), grant.connectionId());
                    if (connection.status() != OAuthConnection.Status.REVOKED) {
                        var next = connection.withStatus(OAuthConnection.Status.REAUTH_REQUIRED, MetadataMaintenanceActor.system(source), clock.instant());
                        if (!oauth.updateConnection(next, connection.versionNo())) throw failure("OAUTH_CAS_CONFLICT");
                    }
                    invalidateTokens(operation.scope(), operation.key().credentialId(), grant.connectionId(), source);
                } else {
                    save(grant.resolve(grant.refreshVersion(), grant.secret(), grant.consentScopes(), grant.expiresAt(),
                            grant.secret() == null ? OAuthRefreshGrant.State.NO_REFRESH_TOKEN : OAuthRefreshGrant.State.READY, source, clock.instant()), grant.versionNo());
                }
            }
        }
        var terminal = operation.terminal(state, error, clock.instant());
        save(terminal, operation.versionNo());
        if (terminal.authorizationAttemptId() != null) authorizations.operationFinished(terminal);
    }

    private void requireFence(OAuthTokenOperation operation) {
        if (operation.refreshGrantId() == null) return;
        var connection = connection(operation.scope(), operation.key().connectionId());
        var grant = oauth.grant(operation.scope(), connection.id(), true).orElseThrow();
        if (operation.kind() == OAuthTokenOperation.Kind.REVOKE) {
            if (connection.status() != OAuthConnection.Status.REVOKED || connection.generation() != operation.key().connectionGeneration()
                    || grant.state() != OAuthRefreshGrant.State.REVOKED || grant.generation() != operation.generation()) throw failure("OAUTH_FENCE_STALE");
            return;
        }
        var requiredStatus = operation.kind() == OAuthTokenOperation.Kind.CODE_EXCHANGE ? OAuthConnection.Status.PENDING_AUTHORIZATION : OAuthConnection.Status.READY;
        if (connection.status() != requiredStatus || connection.generation() != operation.key().connectionGeneration()
                || grant.state() != OAuthRefreshGrant.State.IN_FLIGHT || grant.generation() != operation.generation()
                || !operation.id().equals(grant.operationId()) || grant.refreshVersion() != operation.refreshVersion()) throw failure("OAUTH_FENCE_STALE");
    }
    private static void requireIdentity(CredentialRecord root, OAuthTokenOperation operation) {
        if (root.status() == CredentialStatus.REVOKED || root.currentVersion() != operation.key().credentialVersion()
                || root.policyGeneration() != operation.key().policyGeneration()) throw failure("OAUTH_FENCE_STALE");
    }
    private static void requirePolicy(CredentialRecord root, CredentialBinding binding, OAuthClientRegistration registration) {
        var config = registration.configuration();
        if (root.kind() != CredentialKind.OAUTH2_CLIENT || root.policyGeneration() != registration.policyGeneration()
                || binding.policyGeneration() != root.policyGeneration() || !config.allowedScopes().containsAll(binding.allowedScopes())
                || binding.audience() != null && !config.allowedAudiences().contains(binding.audience())
                || binding.scheme() != (config.grantType() == OAuthClientConfiguration.GrantType.CLIENT_CREDENTIALS
                    ? CredentialAuthenticationScheme.OAUTH2_CLIENT_CREDENTIALS : CredentialAuthenticationScheme.OAUTH2_AUTHORIZATION_CODE)) {
            throw failure("OAUTH_BINDING_POLICY_MISMATCH");
        }
    }
    private OAuthTokenSet seed(CredentialRecord root, OAuthConnection connection, CredentialBinding binding, String tls, Instant now) {
        var requested = new OAuthTokenCacheKey(root.scope(), root.id(), root.currentVersion(), root.policyGeneration(),
                OAuthTokenCacheKey.Owner.BINDING, connection.id(), connection.generation(), binding.id(),
                binding.bindingGeneration(), binding.allowedScopes(), binding.audience(), tls);
        return oauth.usableSeed(requested, now).orElse(null);
    }
    private OAuthTokenSet copySeed(OAuthTokenCacheKey key, OAuthTokenSet seed, Instant now) {
        Long id = ids.get();
        String value = decrypt(seed.scope(), seed.id(), seed.tokenVersion(), "ACCESS_TOKEN", CredentialPurpose.OAUTH_ACCESS_TOKEN, seed.secret());
        var token = new OAuthTokenSet(id, key, 1, encrypt(key.scope(), id, 1, "ACCESS_TOKEN", CredentialPurpose.OAUTH_ACCESS_TOKEN, value),
                seed.expiresAt(), seed.refreshAfter(), seed.scopes(), OAuthTokenSet.State.AVAILABLE, seed.operationId(),
                seed.executionReference(), now, now);
        oauth.insertToken(token);
        return token;
    }
    private java.util.List<OAuthClientRegistration> certificateDependents(CredentialScope scope, Long id) {
        return oauth.registrationsUsingTlsBindings(scope, bindings.forCredential(scope,id).stream().map(CredentialBinding::id).toList());
    }
    @Override public void beforeLock(CredentialScope scope, Long id) {
        if (scope.ownerScope() != MetadataScope.TENANT) return;
        var root = records.find(scope,id).orElseThrow(() -> failure("CREDENTIAL_NOT_FOUND"));
        if (root.kind() != CredentialKind.CLIENT_CERTIFICATE) return;
        var plan = certificateDependents(scope,id);
        var roots = new java.util.ArrayList<Long>(); roots.add(id); plan.forEach(r -> roots.add(r.credentialId()));
        roots.stream().distinct().sorted().forEach(owner -> root(scope,owner));
        if (!new java.util.HashSet<>(roots).containsAll(certificateDependents(scope,id).stream().map(OAuthClientRegistration::credentialId).toList())) {
            throw failure("OAUTH_TLS_PLAN_CHANGED");
        }
    }
    @Override public void beforeRotate(CredentialRecord current, CredentialMaterial replacement) {
        if (current.scope().ownerScope() != MetadataScope.TENANT) return;
        if (current.kind() == CredentialKind.CLIENT_CERTIFICATE) {
            if (certificateDependents(current.scope(), current.id()).stream().anyMatch(r -> oauth.hasActiveOperation(current.scope(),r.credentialId(),null))) {
                throw failure("OAUTH_OPERATION_BUSY");
            }
            return;
        }
        if (current.kind() != CredentialKind.OAUTH2_CLIENT) return;
        if (oauth.hasActiveOperation(current.scope(),current.id(),null)) throw failure("OAUTH_OPERATION_BUSY");
        var registration = oauth.registration(current.scope(), current.id(), true).orElse(null);
        if (registration != null && registration.configuration().clientAuthentication() != ((CredentialMaterial.OAuth2Client) replacement).authentication()) {
            throw failure("OAUTH_CLIENT_MATERIAL_MISMATCH");
        }
    }
    @Override public void afterChange(CredentialRecord previous, CredentialRecord current, String source) {
        if (current.scope().ownerScope() != MetadataScope.TENANT) return;
        if (current.kind() == CredentialKind.CLIENT_CERTIFICATE) {
            for (var registration : certificateDependents(current.scope(),current.id())) {
                invalidateTokens(current.scope(),registration.credentialId(),null,source);
                if (current.status() == CredentialStatus.REVOKED || current.currentVersion() != previous.currentVersion()) {
                    for (var snapshot : oauth.connections(current.scope(),registration.credentialId())) {
                        var connection = connection(current.scope(),snapshot.id());
                        if (connection.status() == OAuthConnection.Status.REVOKED) continue;
                        if (!oauth.updateConnection(connection.withStatus(OAuthConnection.Status.REAUTH_REQUIRED,MetadataMaintenanceActor.system(source),clock.instant()),connection.versionNo())) throw failure("OAUTH_CAS_CONFLICT");
                        var grant = oauth.grant(current.scope(),connection.id(),true).orElse(null);
                        if (grant != null) save(grant.invalidate(OAuthRefreshGrant.State.REAUTH_REQUIRED,source,clock.instant()),grant.versionNo());
                    }
                }
            }
            return;
        }
        if (current.kind() != CredentialKind.OAUTH2_CLIENT) return;
        invalidateTokens(current.scope(), current.id(), null, source);
        authorizations.credentialChanged(previous, current, source);
        if (current.status() == CredentialStatus.REVOKED) {
            for (var connection : oauth.connections(current.scope(), current.id())) {
                var locked = connection(current.scope(), connection.id());
                if (locked.status() != OAuthConnection.Status.REVOKED && !oauth.updateConnection(locked.withStatus(OAuthConnection.Status.REVOKED,
                        MetadataMaintenanceActor.system(source), clock.instant()), locked.versionNo())) throw failure("OAUTH_CAS_CONFLICT");
                var grant = oauth.grant(current.scope(), locked.id(), true).orElse(null);
                if (grant != null) save(grant.invalidate(OAuthRefreshGrant.State.REVOKED, source, clock.instant()), grant.versionNo());
            }
        }
    }
    private void invalidateTokens(CredentialScope scope, Long credentialId, Long connectionId, String source) {
        for (var token : oauth.availableTokens(scope, credentialId, connectionId, null)) {
            if (token.state() == OAuthTokenSet.State.AVAILABLE && (connectionId == null || connectionId.equals(token.key().connectionId()))) {
                if (!oauth.updateToken(token.invalidate(source, clock.instant()), token.tokenVersion())) throw failure("OAUTH_CAS_CONFLICT");
            }
        }
    }
    @Override public void unbound(CredentialBinding binding) {
        if (binding.scoped()) return;
        for (var token : oauth.availableTokens(binding.scope(), binding.credentialId(), null, binding.id())) {
            if (binding.id().equals(token.key().bindingId()) && token.state() == OAuthTokenSet.State.AVAILABLE
                    && !oauth.updateToken(token.invalidate("credential-unbind:" + binding.id() + ":" + binding.versionNo(), clock.instant()), token.tokenVersion())) {
                throw failure("OAUTH_CAS_CONFLICT");
            }
        }
    }
    private boolean cachePublicationAllowed(CredentialRecord root, OAuthTokenOperation operation) {
        if (root.status() != CredentialStatus.ACTIVE || root.expiresAt() != null && !clock.instant().isBefore(root.expiresAt())) return false;
        try { if (!Objects.equals(tls.identity(root.scope(), root.id(), true), operation.key().tlsIdentity())) return false; }
        catch (CredentialException unavailable) { return false; }
        if (operation.key().owner() == OAuthTokenCacheKey.Owner.CONNECTION_SEED) return true;
        var binding = bindings.findForUpdate(operation.scope(), operation.key().bindingId()).orElse(null);
        return binding != null && binding.status() == CredentialBinding.Status.ACTIVE
                && binding.bindingGeneration() == operation.key().bindingGeneration() && binding.policyGeneration() == operation.key().policyGeneration();
    }
    private CredentialRecord root(CredentialScope scope, Long id) { return records.findForUpdate(scope, id).orElseThrow(() -> failure("CREDENTIAL_NOT_FOUND")); }
    private OAuthConnection connection(CredentialScope scope, Long id) { return oauth.connection(scope, id, true).orElseThrow(() -> failure("OAUTH_CONNECTION_NOT_FOUND")); }
    private void save(OAuthRefreshGrant grant, long expected) { if (!oauth.updateGrant(grant, expected)) throw failure("OAUTH_CAS_CONFLICT"); }
    private void save(OAuthTokenOperation op, long expected) { if (!oauth.updateOperation(op, expected)) throw failure("OAUTH_CAS_CONFLICT"); }
    private void finishPublication(OAuthTokenOperation operation) {
        var terminal = operation.terminal(OAuthTokenOperation.State.PUBLISHED, null, clock.instant());
        save(terminal, operation.versionNo());
        if (terminal.authorizationAttemptId() != null) authorizations.operationFinished(terminal);
    }
    private io.saasforge.security.crypto.EncryptedCredential encrypt(CredentialScope scope, Long owner, long version, String type, CredentialPurpose purpose, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        try { return cipher.encrypt(scope, owner, version, type, purpose, bytes); }
        finally { Arrays.fill(bytes, (byte) 0); }
    }
    private String decrypt(CredentialScope scope, Long owner, long version, String type, CredentialPurpose purpose,
            io.saasforge.security.crypto.EncryptedCredential envelope) {
        byte[] bytes = cipher.decrypt(scope, owner, version, type, purpose, envelope);
        try { return new String(bytes, StandardCharsets.UTF_8); }
        finally { Arrays.fill(bytes, (byte) 0); }
    }
    private static Instant minimum(Instant left, Instant right) { return left.isBefore(right) ? left : right; }
    private static String safeError(String value) { return value != null && value.matches("[A-Z0-9_]{1,128}") ? value : "OAUTH_RESPONSE_INVALID"; }
    private static CredentialException failure(String code) { return new CredentialException(ErrorType.CONFLICT, code); }
}

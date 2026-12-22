package io.saasforge.credential.core.service;

import io.saasforge.credential.core.model.CredentialKind;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialSecret;
import io.saasforge.credential.core.model.CredentialPurpose;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.oauth.model.OAuthAuthorizationAttempt;
import io.saasforge.credential.core.oauth.model.OAuthBrowserPolicy;
import io.saasforge.credential.core.oauth.model.OAuthCallbackParameters;
import io.saasforge.credential.core.oauth.model.OAuthClientConfiguration;
import io.saasforge.credential.core.oauth.model.OAuthClientRegistration;
import io.saasforge.credential.core.oauth.model.OAuthConnection;
import io.saasforge.credential.core.oauth.model.OAuthProofs;
import io.saasforge.credential.core.oauth.model.OAuthRefreshGrant;
import io.saasforge.credential.core.oauth.model.OAuthScopes;
import io.saasforge.credential.core.oauth.model.OAuthTokenCacheKey;
import io.saasforge.credential.core.oauth.model.OAuthTokenOperation;
import io.saasforge.credential.core.oauth.model.OAuthTokenSet;
import io.saasforge.credential.port.CredentialCipherPort;
import io.saasforge.credential.port.CredentialMaterialCodec;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.credential.port.oauth.OAuthAttemptRepository;
import io.saasforge.credential.port.oauth.OAuthAuthorizationOperationPort;
import io.saasforge.credential.port.oauth.OAuthInitiatorAuthorizationPort;
import io.saasforge.credential.port.oauth.OAuthOperationJobPort;
import io.saasforge.credential.port.oauth.OAuthRepository;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.SecurityContext;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Objects;
import java.util.function.Supplier;

/** Browser correlation and current session checks authorize one native code exchange, never a platform login. */
public final class OAuthAuthorizationService implements OAuthAuthorizationOperationPort {
    public record Started(Long attemptId, URI authorizationUri, String browserProof, Instant expiresAt, java.util.List<Long> replacedAttemptIds) {
        @Override public String toString() { return "OAuthAuthorizationStarted[REDACTED]"; }
    }
    public record CallbackReceived(Long attemptId, URI completionUri, String callbackProof, Instant deadline) {
        @Override public String toString() { return "OAuthCallbackReceived[REDACTED]"; }
    }
    public record Revoked(Long connectionId, long versionNo, Long remoteOperationId, String remoteStatus) { }
    public record Completed(URI resultUri, String errorCode, boolean clearProofCookies) { }
    private record CallbackOutcome(CallbackReceived result, CredentialException rejection) { }
    private record NativeAdmission(CredentialRecord root, OAuthClientRegistration registration,
            OAuthAuthorizationAttempt attempt, CredentialSecret clientSecret) { }
    private final CredentialRepository records;
    private final OAuthRepository oauth;
    private final OAuthAttemptRepository attempts;
    private final CredentialCipherPort cipher;
    private final CredentialMaterialCodec codec;
    private final OAuthInitiatorAuthorizationPort initiators;
    private final OAuthBrowserPolicy browser;
    private final OAuthOperationJobPort jobs;
    private final CredentialUnitOfWork transactions;
    private final Supplier<Long> ids;
    private final Clock clock;
    private final OAuthTlsSupport tls;

    public OAuthAuthorizationService(CredentialRepository records, OAuthRepository oauth, OAuthAttemptRepository attempts,
            CredentialCipherPort cipher, CredentialMaterialCodec codec, OAuthInitiatorAuthorizationPort initiators,
            OAuthBrowserPolicy browser, OAuthOperationJobPort jobs, CredentialUnitOfWork transactions, Supplier<Long> ids, Clock clock, OAuthTlsSupport tls) {
        this.records = Objects.requireNonNull(records); this.oauth = Objects.requireNonNull(oauth); this.attempts = Objects.requireNonNull(attempts);
        this.cipher = Objects.requireNonNull(cipher); this.codec = Objects.requireNonNull(codec); this.initiators = Objects.requireNonNull(initiators);
        this.browser = Objects.requireNonNull(browser); this.jobs = Objects.requireNonNull(jobs); this.transactions = Objects.requireNonNull(transactions);
        this.ids = Objects.requireNonNull(ids); this.clock = Objects.requireNonNull(clock); this.tls = Objects.requireNonNull(tls);
    }

    public Started start(SecurityContext context, Long connectionId, long expectedVersion, java.util.Set<String> scopes,
            java.util.Set<String> audiences, String primaryAudience, String origin) {
        CredentialSecurity.maintainer(context, scope(context), "credential:oauth:authorize");
        var connection = oauth.connection(scope(context), connectionId, false).orElseThrow(() -> failure("OAUTH_CONNECTION_NOT_FOUND"));
        var registration = oauth.registration(scope(context), connection.credentialId(), false).orElseThrow(() -> failure("OAUTH_REGISTRATION_REQUIRED"));
        return start(context, connectionId, expectedVersion, new OAuthAuthorizationAttempt.Request(scopes, audiences, primaryAudience,
                registration.configuration().authorizationPolicy().responseMode()), origin);
    }

    public Started start(SecurityContext supplied, Long connectionId, long expectedVersion, OAuthAuthorizationAttempt.Request request, String origin) {
        var scope = scope(supplied);
        CredentialSecurity.maintainer(supplied, scope, "credential:oauth:authorize");
        var current = initiators.authorizeStart(supplied, origin);
        requireSameInitiator(supplied, current);
        browser.requireOrigin(origin);
        var snapshot = oauth.connection(scope, connectionId, false).orElseThrow(() -> failure("OAUTH_CONNECTION_NOT_FOUND"));
        return transactions.required(() -> {
            // Only creation takes this quota mutex, before credential locks. Terminal transitions only release quota.
            attempts.lockInitiatingSession(scope, current.sessionId());
            var root = root(scope, snapshot.credentialId());
            var connection = connection(scope, connectionId);
            var registration = registration(root);
            CredentialSecurity.maintainer(initiators.authorizeStart(current, origin), scope, "credential:oauth:authorize");
            active(root);
            browser.requireRegistration(registration);
            if (connection.versionNo() != expectedVersion) throw failure("OAUTH_CONNECTION_CAS_CONFLICT");
            if (connection.status() == OAuthConnection.Status.REVOKED) throw failure("OAUTH_CONNECTION_REVOKED");
            if (!connection.registrationId().equals(registration.id()) || registration.policyGeneration() != root.policyGeneration()) {
                throw failure("OAUTH_REGISTRATION_MISMATCH");
            }
            validateRequest(registration.configuration(), request);
            if (oauth.hasActiveOperation(scope, root.id(), connection.id())) {
                throw failure("OAUTH_OPERATION_BUSY");
            }
            Instant now = clock.instant();
            if (attempts.outstandingForSession(scope, current.sessionId(), now).size() >= 5) throw failure("OAUTH_SESSION_ATTEMPT_LIMIT");
            Long id = ids.get();
            String state = OAuthProofs.random(); String proof = OAuthProofs.random(); String verifier = OAuthProofs.random();
            URI authorizationUri = authorizationUri(registration, request, state, verifier);
            String source = "credential-oauth-start:" + id;
            var actor = CredentialSecurity.maintainer(current, scope, "credential:oauth:authorize");
            var grant = oauth.grant(scope, connection.id(), true).orElse(null);
            if (grant == null) {
                grant = new OAuthRefreshGrant(ids.get(), scope, connection.id(), 0, 1, null, request.scopes(),
                        OAuthRefreshGrant.State.NO_REFRESH_TOKEN, null, null, null, 0, source, now, now);
                oauth.insertGrant(grant);
            } else {
                if (grant.state() == OAuthRefreshGrant.State.REVOKED) throw failure("OAUTH_CONNECTION_REVOKED");
                var stopped = grant.invalidate(OAuthRefreshGrant.State.REAUTH_REQUIRED, source, now);
                if (!oauth.updateGrant(stopped, grant.versionNo())) throw failure("OAUTH_CAS_CONFLICT");
            }
            invalidateCaches(scope, root.id(), connection.id(), source);
            var pending = new OAuthConnection(connection.id(), scope, root.id(), registration.id(), connection.code(),
                    connection.consentScopes(), connection.consentAudiences(), connection.primaryAudience(), OAuthConnection.Status.PENDING_AUTHORIZATION,
                    Math.addExact(connection.generation(), 1), grant.id(), null, Math.addExact(connection.versionNo(), 1),
                    connection.createdBy(), connection.createdAt(), actor, now);
            if (!oauth.updateConnection(pending, connection.versionNo())) throw failure("OAUTH_CAS_CONFLICT");
            var replaced = new ArrayList<Long>();
            for (var old : attempts.activeForCredential(scope, root.id(), connection.id())) {
                if (connection.id().equals(old.connectionId()) && !old.terminal()) {
                    save(old.terminal(OAuthAuthorizationAttempt.Status.FAILED, "OAUTH_AUTHORIZATION_REPLACED", source, now), old.versionNo());
                    if (old.sessionId().equals(current.sessionId())) replaced.add(old.id());
                }
            }
            var attempt = new OAuthAuthorizationAttempt(id, scope, root.id(), root.currentVersion(), registration.id(), connection.id(),
                    pending.versionNo(), root.policyGeneration(), current.actor().actorId(), current.sessionId(), request,
                    new OAuthAuthorizationAttempt.Proofs(OAuthProofs.digest(state), OAuthProofs.digest(proof), null,
                            encrypt(scope, id, "PKCE_VERIFIER", CredentialPurpose.OAUTH_PKCE_VERIFIER, verifier), null),
                    OAuthAuthorizationAttempt.Status.PENDING, now.plusSeconds(600), null, null, null, null, null, 0, source, now, now);
            attempts.insert(attempt);
            return new Started(id, authorizationUri, proof, attempt.expiresAt(), java.util.List.copyOf(replaced));
        });
    }

    public CallbackReceived receiveCallback(Long registrationId, OAuthCallbackParameters callback) {
        var snapshot = attempts.findPublicCallbackCandidate(registrationId, OAuthProofs.digest(callback.state()))
                .orElseThrow(() -> failure("OAUTH_CALLBACK_INVALID"));
        var outcome = transactions.required(() -> {
            tls.lock(snapshot.scope(), snapshot.credentialId(), null);
            var root = root(snapshot.scope(), snapshot.credentialId());
            var connection = connection(snapshot.scope(), snapshot.connectionId());
            var registration = registration(root);
            var attempt = attempts.find(snapshot.scope(), snapshot.id(), true).orElseThrow();
            if (attempt.status() != OAuthAuthorizationAttempt.Status.PENDING) return rejected("OAUTH_CALLBACK_INVALID");
            Instant now = clock.instant();
            if (!now.isBefore(attempt.expiresAt())) {
                save(attempt.terminal(OAuthAuthorizationAttempt.Status.EXPIRED, "OAUTH_AUTHORIZATION_EXPIRED", "credential-oauth-callback:" + attempt.id(), now), attempt.versionNo());
                return rejected("OAUTH_CALLBACK_INVALID");
            }
            String error = stale(root, connection, registration, attempt);
            var config = registration.configuration();
            if (error == null && (callback.responseMode() != attempt.request().mode()
                    || config.authorizationPolicy().supportsIssuerParameter() && callback.issuer() == null
                    || callback.issuer() != null && !callback.issuer().equals(config.issuer().toString()))) error = "OAUTH_ISSUER_OR_MODE_MISMATCH";
            if (error != null) {
                save(attempt.terminal(OAuthAuthorizationAttempt.Status.FAILED, error, "credential-oauth-callback:" + attempt.id(), now), attempt.versionNo());
                return rejected("OAUTH_CALLBACK_INVALID");
            }
            browser.requireRegistration(registration);
            String proof = OAuthProofs.random();
            Instant deadline = minimum(attempt.expiresAt(), now.plusSeconds(60));
            var proofs = new OAuthAuthorizationAttempt.Proofs(attempt.proofs().stateHash(), attempt.proofs().browserProofHash(), OAuthProofs.digest(proof),
                    attempt.proofs().verifier(), callback.code() == null ? null : encrypt(attempt.scope(), attempt.id(), "AUTHORIZATION_CODE",
                            CredentialPurpose.OAUTH_AUTHORIZATION_CODE, callback.code()));
            var received = attempt.received(proofs, callback.errorCode(), deadline, "credential-oauth-callback:" + attempt.id(), now);
            save(received, attempt.versionNo());
            return new CallbackOutcome(new CallbackReceived(attempt.id(), browser.completionUri(attempt.id()), proof, deadline), null);
        });
        if (outcome.rejection() != null) throw outcome.rejection();
        return outcome.result();
    }

    public Completed complete(Long attemptId, String browserProof, String callbackProof) {
        var snapshot = attempts.findPublicCompletionCandidate(attemptId).orElse(null);
        if (snapshot == null) return completed("OAUTH_CALLBACK_INVALID", false);
        return transactions.required(() -> {
            tls.lock(snapshot.scope(), snapshot.credentialId(), null);
            var root = root(snapshot.scope(), snapshot.credentialId());
            var connection = connection(snapshot.scope(), snapshot.connectionId());
            var registration = registration(root);
            var attempt = attempts.find(snapshot.scope(), attemptId, true).orElseThrow();
            if (attempt.terminal() || attempt.status() == OAuthAuthorizationAttempt.Status.ACCEPTED) return completed(attempt.errorCode());
            if (attempt.status() != OAuthAuthorizationAttempt.Status.CALLBACK_RECEIVED) return completed("OAUTH_CALLBACK_INVALID", false);
            // An ID or the original initiator's proof alone cannot cancel a callback received by a different browser.
            if (!OAuthProofs.matches(attempt.proofs().callbackProofHash(), callbackProof)) return completed("OAUTH_BROWSER_MISMATCH", false);
            String error = !OAuthProofs.matches(attempt.proofs().browserProofHash(), browserProof) ? "OAUTH_BROWSER_MISMATCH" : null;
            Instant now = clock.instant();
            if (error == null && (!now.isBefore(attempt.expiresAt()) || !now.isBefore(attempt.exchangeDeadline()))) error = "OAUTH_AUTHORIZATION_EXPIRED";
            SecurityContext initiator = null;
            if (error == null) {
                try {
                    initiator = initiators.restore(attempt);
                    requireAttemptInitiator(initiator, attempt);
                } catch (RuntimeException unauthorized) { error = "OAUTH_SESSION_INVALID"; }
            }
            if (error == null) error = stale(root, connection, registration, attempt);
            if (error == null) error = attempt.errorCode();
            if (error != null) {
                save(attempt.terminal(error.equals("OAUTH_AUTHORIZATION_EXPIRED") ? OAuthAuthorizationAttempt.Status.EXPIRED : OAuthAuthorizationAttempt.Status.FAILED,
                        error, "credential-oauth-completion:" + attempt.id(), clock.instant()), attempt.versionNo());
                return completed(error);
            }
            browser.requireRegistration(registration);
            String tlsIdentity = tls.identity(snapshot.scope(), root.id(), true);
            var grant = oauth.grant(attempt.scope(), connection.id(), true).orElseThrow(() -> failure("OAUTH_REFRESH_OWNER_MISSING"));
            if (grant.state() == OAuthRefreshGrant.State.IN_FLIGHT || grant.state() == OAuthRefreshGrant.State.REVOKED) return completed("OAUTH_OPERATION_BUSY", false);
            Long operationId = ids.get();
            now = clock.instant();
            Instant deadline = minimum(attempt.exchangeDeadline(), attempt.expiresAt());
            if (!now.isBefore(deadline)) {
                save(attempt.terminal(OAuthAuthorizationAttempt.Status.EXPIRED, "OAUTH_AUTHORIZATION_EXPIRED", "credential-oauth-completion:" + attempt.id(), now), attempt.versionNo());
                return completed("OAUTH_AUTHORIZATION_EXPIRED");
            }
            var key = new OAuthTokenCacheKey(attempt.scope(), root.id(), root.currentVersion(), root.policyGeneration(), OAuthTokenCacheKey.Owner.CONNECTION_SEED,
                    connection.id(), connection.generation(), null, null, attempt.request().scopes(), attempt.request().primaryAudience(), tlsIdentity);
            var operation = new OAuthTokenOperation(operationId, key, registration.id(), OAuthTokenOperation.Kind.CODE_EXCHANGE, grant.id(), grant.refreshVersion(),
                    grant.generation() + 1, attempt.id(), null, 0, null, null, initiator.actor().actorId(), "credential-oauth-completion:" + attempt.id(),
                    deadline, OAuthTokenOperation.State.PREPARED, null, null, null, null, null, 0, now, now, null, registration.configuration().tokenPolicy().timeoutSeconds(), null);
            if (!oauth.updateGrant(grant.claim(operationId, deadline, operation.nativeExecutionReference(), now), grant.versionNo())) throw failure("OAUTH_CAS_CONFLICT");
            oauth.insertOperation(operation);
            save(attempt.accept(operationId, "credential-oauth-completion:" + attempt.id(), now), attempt.versionNo());
            jobs.schedule(operation);
            return completed(null);
        });
    }

    public OAuthAuthorizationAttempt status(SecurityContext supplied, Long attemptId) {
        var current = initiators.authorizeStatus(supplied);
        requireSameInitiator(supplied, current);
        var scope = scope(current);
        CredentialSecurity.maintainer(current, scope, "credential:oauth:authorize");
        var attempt = attempts.find(scope, attemptId, false).orElseThrow(() -> failure("OAUTH_ATTEMPT_NOT_FOUND"));
        if (!attempt.requestedBy().equals(current.actor().actorId())) throw failure("OAUTH_ATTEMPT_NOT_FOUND");
        return attempt;
    }

    public Revoked revoke(SecurityContext supplied, Long connectionId, long expectedVersion, boolean requestRemote) {
        var current = initiators.authorizeStatus(supplied);
        requireSameInitiator(supplied, current);
        var scope = scope(current);
        var snapshot = oauth.connection(scope, connectionId, false).orElseThrow(() -> failure("OAUTH_CONNECTION_NOT_FOUND"));
        return transactions.required(() -> {
            tls.lock(scope, snapshot.credentialId(), null);
            var root = root(scope, snapshot.credentialId());
            var connection = connection(scope, connectionId);
            if (connection.versionNo() != expectedVersion) throw failure("OAUTH_CONNECTION_CAS_CONFLICT");
            if (connection.status() == OAuthConnection.Status.REVOKED) return new Revoked(connection.id(), connection.versionNo(), null, "ALREADY_REVOKED");
            var registration = registration(root);
            var grant = oauth.grant(scope, connectionId, true).orElse(null);
            String remoteStatus = !requestRemote ? "NOT_REQUESTED" : registration.configuration().endpoints().revocation() == null ? "UNSUPPORTED"
                    : grant == null || grant.secret() == null ? "NO_REFRESH_TOKEN" : "PREPARED";
            String token = null;
            if (remoteStatus.equals("PREPARED")) {
                try { token = decryptGrant(grant); } catch (RuntimeException unavailable) { remoteStatus = "UNAVAILABLE"; }
            }
            String source = "credential-oauth-revoke:" + connectionId + ":" + expectedVersion;
            // Fencing the whole connection precedes any independent remote request.
            for (var operation : oauth.activeOperations(scope, root.id(), connectionId)) {
                if (connectionId.equals(operation.key().connectionId()) && operation.active()
                        && !oauth.updateOperation(operation.terminal(operation.state() == OAuthTokenOperation.State.DISPATCHED ? OAuthTokenOperation.State.UNKNOWN
                                : operation.state() == OAuthTokenOperation.State.RETURNED ? OAuthTokenOperation.State.FAILED : OAuthTokenOperation.State.CANCELLED,
                                "OAUTH_CONNECTION_REVOKED", clock.instant()), operation.versionNo())) {
                    throw failure("OAUTH_CAS_CONFLICT");
                }
            }
            for (var attempt : attempts.activeForCredential(scope, root.id(), connection.id())) {
                if (connectionId.equals(attempt.connectionId()) && !attempt.terminal()) save(attempt.terminal(OAuthAuthorizationAttempt.Status.FAILED,
                        "OAUTH_CONNECTION_REVOKED", source, clock.instant()), attempt.versionNo());
            }
            invalidateCaches(scope, root.id(), connectionId, source);
            var revoked = connection.withStatus(OAuthConnection.Status.REVOKED, MetadataMaintenanceActor.from(current), clock.instant());
            if (!oauth.updateConnection(revoked, connection.versionNo())) throw failure("OAUTH_CAS_CONFLICT");
            var stopped = grant == null ? null : grant.invalidate(OAuthRefreshGrant.State.REVOKED, source, clock.instant());
            if (grant != null && !oauth.updateGrant(stopped, grant.versionNo())) throw failure("OAUTH_CAS_CONFLICT");
            Long operationId = null;
            if (requestRemote && token != null && registration.configuration().endpoints().revocation() != null) {
                operationId = ids.get();
                var key = new OAuthTokenCacheKey(scope, root.id(), root.currentVersion(), root.policyGeneration(), OAuthTokenCacheKey.Owner.CONNECTION_SEED,
                        revoked.id(), revoked.generation(), null, null, java.util.Set.of(), null, connection.authorizedTlsIdentity());
                Instant now = clock.instant();
                var encrypted = encryptVersion(scope, operationId, stopped.generation(), "REVOCATION_TOKEN", CredentialPurpose.OAUTH_REVOCATION_TOKEN, token);
                var operation = new OAuthTokenOperation(operationId, key, registration.id(), OAuthTokenOperation.Kind.REVOKE, grant.id(), grant.refreshVersion(),
                        stopped.generation(), null, null, 0, null, null, current.actor().actorId(), source,
                        now.plusSeconds(60), OAuthTokenOperation.State.PREPARED,
                        null, null, null, null, null, 0, now, now, new OAuthTokenOperation.Revocation(current.sessionId(), encrypted), registration.configuration().tokenPolicy().timeoutSeconds(), null);
                oauth.insertOperation(operation); jobs.schedule(operation);
            }
            return new Revoked(revoked.id(), revoked.versionNo(), operationId, remoteStatus);
        });
    }

    private String decryptGrant(OAuthRefreshGrant grant) {
        byte[] bytes = cipher.decrypt(grant.scope(), grant.id(), grant.refreshVersion(), "REFRESH_TOKEN", CredentialPurpose.OAUTH_REFRESH_TOKEN, grant.secret());
        try { return new String(bytes, StandardCharsets.UTF_8); } finally { Arrays.fill(bytes, (byte) 0); }
    }
    private NativeAdmission revocationAdmission(OAuthTokenOperation snapshot, boolean dispatch) {
        var root = root(snapshot.scope(), snapshot.key().credentialId());
        var connection = connection(snapshot.scope(), snapshot.key().connectionId());
        var registration = registration(root);
        var current = oauth.operation(snapshot.scope(), snapshot.id(), true).orElseThrow();
        if (!current.sameAuthority(snapshot) || snapshot.kind() != OAuthTokenOperation.Kind.REVOKE || snapshot.revocation() == null
                || current.state() != (dispatch ? OAuthTokenOperation.State.PREPARED : OAuthTokenOperation.State.RETURNED)
                || connection.status() != OAuthConnection.Status.REVOKED || !registration.id().equals(snapshot.registrationId())) throw failure("OAUTH_FENCE_STALE");
        if (dispatch) {
            var grant = oauth.grant(snapshot.scope(), connection.id(), true).orElseThrow();
            if (root.currentVersion() != snapshot.key().credentialVersion() || root.policyGeneration() != snapshot.key().policyGeneration()
                    || connection.generation() != snapshot.key().connectionGeneration() || grant.generation() != snapshot.generation()
                    || grant.state() != OAuthRefreshGrant.State.REVOKED || !clock.instant().isBefore(snapshot.requestDeadline())) throw failure("OAUTH_FENCE_STALE");
            var actor = initiators.restoreRevocation(snapshot.scope(), snapshot.requestedBy(), snapshot.revocation().sessionId());
            CredentialSecurity.maintainer(actor, snapshot.scope(), "credential:oauth:authorize");
            if (!actor.actor().actorId().equals(snapshot.requestedBy()) || !actor.sessionId().equals(snapshot.revocation().sessionId())) throw failure("OAUTH_INITIATOR_MISMATCH");
        }
        var material = records.secret(root.scope(), root.id(), snapshot.key().credentialVersion()).orElseThrow(() -> failure("OAUTH_CLIENT_MATERIAL_UNAVAILABLE"));
        return new NativeAdmission(root, registration, null, material);
    }

    @Override public OAuthNativeClientLease openClient(OAuthTokenOperation operation) {
        if (operation.kind() == OAuthTokenOperation.Kind.REVOKE) {
            var admitted = transactions.required(() -> revocationAdmission(operation, true));
            byte[] bytes = cipher.decrypt(operation.scope(), admitted.root().id(), operation.key().credentialVersion(), admitted.root().kind().name(),
                    CredentialPurpose.LONG_TERM, admitted.clientSecret().envelope());
            CredentialMaterial.OAuth2Client client;
            try { client = (CredentialMaterial.OAuth2Client) codec.decode(CredentialKind.OAUTH2_CLIENT, bytes); }
            finally { Arrays.fill(bytes, (byte) 0); }
            return new OAuthNativeClientLease(client, null, null, operation.requestDeadline(), clock, () -> revocationAdmission(operation, true), () -> { });
        }
        var admitted = transactions.required(() -> nativeAdmission(operation, true));
        byte[] bytes = cipher.decrypt(operation.scope(), admitted.root().id(), admitted.root().currentVersion(), admitted.root().kind().name(),
                CredentialPurpose.LONG_TERM, admitted.clientSecret().envelope());
        CredentialMaterial.OAuth2Client client;
        try {
            var material = codec.decode(CredentialKind.OAUTH2_CLIENT, bytes);
            if (!(material instanceof CredentialMaterial.OAuth2Client typed)
                    || typed.authentication() != admitted.registration().configuration().clientAuthentication()) throw failure("OAUTH_CLIENT_MATERIAL_MISMATCH");
            client = typed;
        } finally { Arrays.fill(bytes, (byte) 0); }
        String code = decryptAttempt(admitted.attempt(), "AUTHORIZATION_CODE", CredentialPurpose.OAUTH_AUTHORIZATION_CODE, admitted.attempt().proofs().code());
        String verifier = decryptAttempt(admitted.attempt(), "PKCE_VERIFIER", CredentialPurpose.OAUTH_PKCE_VERIFIER, admitted.attempt().proofs().verifier());
        return new OAuthNativeClientLease(client, code, verifier, operation.requestDeadline(), clock, () -> {
            var current = nativeAdmission(operation, true);
            if (current.root().versionNo() != admitted.root().versionNo()) throw failure("OAUTH_AUTHORIZATION_STALE");
        }, () -> { });
    }

    @Override public void validatePublication(OAuthTokenOperation operation) {
        if (operation.kind() == OAuthTokenOperation.Kind.REVOKE) revocationAdmission(operation, false);
        else nativeAdmission(operation, false);
    }

    @Override public void publishAuthorization(OAuthTokenOperation operation, java.util.Set<String> grantedScopes) {
        nativeAdmission(operation, false);
        var connection = connection(operation.scope(), operation.key().connectionId());
        var attempt = attempts.find(operation.scope(), operation.authorizationAttemptId(), true).orElseThrow();
        var ready = new OAuthConnection(connection.id(), connection.scope(), connection.credentialId(), connection.registrationId(), connection.code(),
                grantedScopes, attempt.request().audiences(), attempt.request().primaryAudience(), OAuthConnection.Status.READY, connection.generation(),
                connection.refreshGrantId(), operation.key().tlsIdentity(), Math.addExact(connection.versionNo(), 1), connection.createdBy(), connection.createdAt(),
                MetadataMaintenanceActor.system(operation.nativeExecutionReference()), clock.instant());
        if (!oauth.updateConnection(ready, connection.versionNo())) throw failure("OAUTH_CAS_CONFLICT");
    }

    @Override public void operationFinished(OAuthTokenOperation operation) {
        if (operation.authorizationAttemptId() == null) return;
        var attempt = attempts.find(operation.scope(), operation.authorizationAttemptId(), true).orElseThrow();
        if (attempt.terminal()) return;
        if (!operation.id().equals(attempt.operationId()) || attempt.status() != OAuthAuthorizationAttempt.Status.ACCEPTED) throw failure("OAUTH_AUTHORIZATION_STALE");
        boolean succeeded = operation.state() == OAuthTokenOperation.State.PUBLISHED;
        String error = succeeded ? null : operation.errorCode();
        if (!succeeded && (error == null || !error.matches("OAUTH_[A-Z0-9_]{1,120}"))) error = "OAUTH_TOKEN_UNAVAILABLE";
        save(attempt.terminal(succeeded ? OAuthAuthorizationAttempt.Status.SUCCEEDED : OAuthAuthorizationAttempt.Status.FAILED,
                error, operation.nativeExecutionReference(), clock.instant()), attempt.versionNo());
    }

    @Override public void credentialChanged(CredentialRecord previous, CredentialRecord current, String source) {
        if (current.status() == CredentialStatus.ACTIVE && current.currentVersion() == previous.currentVersion()) return;
        for (var attempt : attempts.activeForCredential(current.scope(), current.id(), null)) {
            if (!attempt.terminal()) save(attempt.terminal(OAuthAuthorizationAttempt.Status.FAILED, "OAUTH_AUTHORIZATION_STALE", source, clock.instant()), attempt.versionNo());
        }
    }

    private NativeAdmission nativeAdmission(OAuthTokenOperation snapshot, boolean dispatch) {
        if (snapshot.kind() != OAuthTokenOperation.Kind.CODE_EXCHANGE || snapshot.authorizationAttemptId() == null) throw failure("OAUTH_AUTHORIZATION_STALE");
        var root = root(snapshot.scope(), snapshot.key().credentialId());
        var connection = connection(snapshot.scope(), snapshot.key().connectionId());
        var registration = registration(root);
        var attempt = attempts.find(snapshot.scope(), snapshot.authorizationAttemptId(), true).orElseThrow(() -> failure("OAUTH_AUTHORIZATION_STALE"));
        var actual = oauth.operation(snapshot.scope(), snapshot.id(), true).orElseThrow(() -> failure("OAUTH_AUTHORIZATION_STALE"));
        if (!actual.sameAuthority(snapshot) || actual.state() != (dispatch ? OAuthTokenOperation.State.PREPARED : OAuthTokenOperation.State.RETURNED)
                || attempt.status() != OAuthAuthorizationAttempt.Status.ACCEPTED || !actual.id().equals(attempt.operationId())
                || !actual.registrationId().equals(attempt.registrationId()) || !actual.key().credentialId().equals(attempt.credentialId())
                || stale(root, connection, registration, attempt) != null || connection.generation() != actual.key().connectionGeneration()) throw failure("OAUTH_AUTHORIZATION_STALE");
        if (dispatch && (!clock.instant().isBefore(actual.requestDeadline()) || !clock.instant().isBefore(attempt.exchangeDeadline())
                || !clock.instant().isBefore(attempt.expiresAt()))) throw failure("OAUTH_AUTHORIZATION_EXPIRED");
        try { requireAttemptInitiator(initiators.restore(attempt), attempt); }
        catch (RuntimeException revoked) { throw failure("OAUTH_SESSION_INVALID"); }
        browser.requireRegistration(registration);
        var material = records.secret(root.scope(), root.id(), root.currentVersion()).orElseThrow(() -> failure("OAUTH_CLIENT_MATERIAL_UNAVAILABLE"));
        return new NativeAdmission(root, registration, attempt, material);
    }

    private String decryptAttempt(OAuthAuthorizationAttempt attempt, String type, CredentialPurpose purpose,
            io.saasforge.security.crypto.EncryptedCredential material) {
        if (material == null) throw failure("OAUTH_AUTHORIZATION_EXPIRED");
        byte[] bytes = cipher.decrypt(attempt.scope(), attempt.id(), 1, type, purpose, material);
        try { return new String(bytes, StandardCharsets.UTF_8); }
        finally { Arrays.fill(bytes, (byte) 0); }
    }

    private String stale(CredentialRecord root, OAuthConnection connection, OAuthClientRegistration registration, OAuthAuthorizationAttempt attempt) {
        if (root.kind() != CredentialKind.OAUTH2_CLIENT || root.status() != CredentialStatus.ACTIVE
                || root.expiresAt() != null && !clock.instant().isBefore(root.expiresAt()) || root.currentVersion() != attempt.credentialVersion()
                || root.policyGeneration() != attempt.policyGeneration() || registration.policyGeneration() != attempt.policyGeneration()
                || !registration.id().equals(attempt.registrationId()) || !connection.registrationId().equals(registration.id())
                || connection.status() != OAuthConnection.Status.PENDING_AUTHORIZATION || connection.versionNo() != attempt.connectionVersion()) return "OAUTH_AUTHORIZATION_STALE";
        return null;
    }
    private static void validateRequest(OAuthClientConfiguration config, OAuthAuthorizationAttempt.Request request) {
        if (config.grantType() != OAuthClientConfiguration.GrantType.AUTHORIZATION_CODE || request.mode() != config.authorizationPolicy().responseMode()
                || !config.allowedScopes().containsAll(request.scopes()) || !config.allowedAudiences().containsAll(request.audiences())
                || config.authorizationPolicy().audienceParameter() != OAuthClientConfiguration.AudienceParameter.RESOURCE && request.audiences().size() > 1
                || !request.audiences().isEmpty() && request.primaryAudience() == null) throw failure("OAUTH_AUTHORIZATION_REQUEST_INVALID");
    }
    private static URI authorizationUri(OAuthClientRegistration registration, OAuthAuthorizationAttempt.Request request, String state, String verifier) {
        var config = registration.configuration();
        var values = new ArrayList<String>();
        parameter(values, "response_type", "code"); parameter(values, "client_id", config.clientId());
        parameter(values, "redirect_uri", config.endpoints().redirect().toString()); parameter(values, "state", state);
        parameter(values, "code_challenge", OAuthProofs.challenge(verifier)); parameter(values, "code_challenge_method", "S256");
        if (!request.scopes().isEmpty()) parameter(values, "scope", OAuthScopes.format(request.scopes()));
        if (request.mode() == OAuthClientConfiguration.ResponseMode.FORM_POST) parameter(values, "response_mode", "form_post");
        if (config.authorizationPolicy().audienceParameter() != OAuthClientConfiguration.AudienceParameter.NONE) {
            String name = config.authorizationPolicy().audienceParameter() == OAuthClientConfiguration.AudienceParameter.RESOURCE ? "resource" : "audience";
            request.audiences().stream().sorted().forEach(audience -> parameter(values, name, audience));
        }
        config.authorizationPolicy().parameters().forEach((key,value) -> parameter(values, key, value));
        String url = config.endpoints().authorization() + "?" + String.join("&", values);
        if (url.getBytes(StandardCharsets.UTF_8).length > 8192) throw failure("OAUTH_AUTHORIZATION_REQUEST_TOO_LARGE");
        return URI.create(url);
    }
    private void invalidateCaches(CredentialScope scope, Long credentialId, Long connectionId, String source) {
        for (var token : oauth.availableTokens(scope, credentialId, connectionId, null)) {
            if (connectionId.equals(token.key().connectionId()) && token.state() == OAuthTokenSet.State.AVAILABLE
                    && !oauth.updateToken(token.invalidate(source, clock.instant()), token.tokenVersion())) throw failure("OAUTH_CAS_CONFLICT");
        }
    }
    private io.saasforge.security.crypto.EncryptedCredential encrypt(CredentialScope scope, Long owner, String type, CredentialPurpose purpose, String value) {
        return encryptVersion(scope, owner, 1, type, purpose, value);
    }
    private io.saasforge.security.crypto.EncryptedCredential encryptVersion(CredentialScope scope, Long owner, long version, String type, CredentialPurpose purpose, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        try { return cipher.encrypt(scope, owner, version, type, purpose, bytes); }
        finally { Arrays.fill(bytes, (byte) 0); }
    }
    private void save(OAuthAuthorizationAttempt attempt, long expected) { if (!attempts.update(attempt, expected)) throw failure("OAUTH_CAS_CONFLICT"); }
    private CredentialRecord root(CredentialScope scope, Long id) { return records.findForUpdate(scope, id).orElseThrow(() -> failure("CREDENTIAL_NOT_FOUND")); }
    private OAuthConnection connection(CredentialScope scope, Long id) { return oauth.connection(scope, id, true).orElseThrow(() -> failure("OAUTH_CONNECTION_NOT_FOUND")); }
    private OAuthClientRegistration registration(CredentialRecord root) { return oauth.registration(root.scope(), root.id(), true).orElseThrow(() -> failure("OAUTH_REGISTRATION_REQUIRED")); }
    private void active(CredentialRecord root) { if (root.kind() != CredentialKind.OAUTH2_CLIENT || root.status() != CredentialStatus.ACTIVE
            || root.expiresAt() != null && !clock.instant().isBefore(root.expiresAt())) throw failure("CREDENTIAL_INACTIVE"); }
    private Completed completed(String error) { return completed(error, true); }
    private Completed completed(String error, boolean clear) { return new Completed(browser.resultUri(), error, clear); }
    private static CallbackOutcome rejected(String code) { return new CallbackOutcome(null, failure(code)); }
    private static CredentialScope scope(SecurityContext context) { return new CredentialScope(context.appId(), context.tenantId()); }
    private static void requireSameInitiator(SecurityContext original, SecurityContext current) {
        CredentialSecurity.maintainer(current, scope(original), "credential:oauth:authorize");
        if (!current.actor().actorId().equals(original.actor().actorId()) || !current.sessionId().equals(original.sessionId())) throw failure("OAUTH_INITIATOR_MISMATCH");
    }
    private static void requireAttemptInitiator(SecurityContext current, OAuthAuthorizationAttempt attempt) {
        CredentialSecurity.maintainer(current, attempt.scope(), "credential:oauth:authorize");
        if (!current.actor().actorId().equals(attempt.requestedBy()) || !current.sessionId().equals(attempt.sessionId())) throw failure("OAUTH_INITIATOR_MISMATCH");
    }
    private static void parameter(ArrayList<String> values, String key, String value) { values.add(URLEncoder.encode(key, StandardCharsets.UTF_8) + "=" + URLEncoder.encode(value, StandardCharsets.UTF_8)); }
    private static Instant minimum(Instant left, Instant right) { return left.isBefore(right) ? left : right; }
    private static CredentialException failure(String code) { return new CredentialException(ErrorType.CONFLICT, code); }
}

package io.saasforge.credential.core.service;

import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialValues;
import io.saasforge.credential.core.oauth.model.OAuthAuthorizationAttempt;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.credential.port.oauth.OAuthAttemptRepository;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.MetadataScope;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

/** Secret deadlines are fixed protocol facts. Metadata, action and UNKNOWN histories are retained. */
public final class CredentialSecretRetentionService {
    private final CredentialRepository records;
    private final OAuthAttemptRepository attempts;
    private final OAuthTokenService tokens;
    private final CredentialEnvelopeMaintenanceService envelopes;
    private final CredentialUnitOfWork transactions;
    private final Clock clock;

    public CredentialSecretRetentionService(CredentialRepository records, OAuthAttemptRepository attempts,
            OAuthTokenService tokens, CredentialEnvelopeMaintenanceService envelopes,
            CredentialUnitOfWork transactions, Clock clock) {
        this.records = Objects.requireNonNull(records);
        this.attempts = Objects.requireNonNull(attempts);
        this.tokens = Objects.requireNonNull(tokens);
        this.envelopes = Objects.requireNonNull(envelopes);
        this.transactions = Objects.requireNonNull(transactions);
        this.clock = Objects.requireNonNull(clock);
    }

    public int purge(CredentialScope scope, Long credentialId, String source) {
        return purge(scope, credentialId, clock.instant(), source);
    }

    /** Joins the coordinator's batch so destruction and the durable cursor commit together. */
    public int purge(CredentialScope scope, Long credentialId, Instant cutoff, String source) {
        CredentialValues.text(source, 200);
        return transactions.required(() -> {
            if (records.find(scope, credentialId).isEmpty()) return 0;
            int nativeChanges = 0;
            if (scope.ownerScope() == MetadataScope.TENANT) {
                nativeChanges = tokens.cleanupSecrets(scope, credentialId, cutoff, source)
                        + expireAttempts(scope, credentialId, cutoff, source);
            }
            return nativeChanges + envelopes.destroyLongTerm(scope, credentialId, cutoff, source);
        });
    }

    private int expireAttempts(CredentialScope scope, Long credentialId, Instant cutoff, String source) {
        int changed = 0;
        var now = clock.instant();
        for (var snapshot : attempts.activeForCredential(scope, credentialId, null)) {
            var attempt = attempts.find(scope, snapshot.id(), true).orElseThrow();
            if (attempt.terminal()) continue;
            var deadline = attempt.exchangeDeadline() == null ? attempt.expiresAt() : attempt.exchangeDeadline();
            if (cutoff.isBefore(deadline)) continue;
            var next = attempt.status() == OAuthAuthorizationAttempt.Status.ACCEPTED
                    ? attempt.clearExchangeMaterial(source, now)
                    : attempt.terminal(OAuthAuthorizationAttempt.Status.EXPIRED, "OAUTH_AUTHORIZATION_EXPIRED", source, now);
            if (next == attempt) continue;
            if (!attempts.update(next, attempt.versionNo())) throw new CredentialException(ErrorType.CONFLICT, "OAUTH_CAS_CONFLICT");
            changed++;
        }
        return changed;
    }
}

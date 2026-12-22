package io.saasforge.credential.core;

import io.saasforge.credential.core.service.CredentialSecretRetentionService;
import io.saasforge.credential.core.service.CredentialEnvelopeMaintenanceService;
import io.saasforge.credential.core.oauth.model.OAuthAuthorizationAttempt;
import io.saasforge.credential.core.oauth.model.OAuthTokenOperation;
import io.saasforge.credential.testsupport.OAuthAuthorizationFixture;
import io.saasforge.credential.testsupport.MemoryCredentialRepository;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class CredentialSecretRetentionTest {
    private CredentialSecretRetentionService retention(OAuthAuthorizationFixture f) {
        return new CredentialSecretRetentionService(f.base.records,f.attempts,f.tokens,
                mock(CredentialEnvelopeMaintenanceService.class),MemoryCredentialRepository.directTransactions(),f.base.clock);
    }
    @Test void expiresAbandonedAuthorizationWithoutKeepingPkceOrCallbackCode() {
        var f=new OAuthAuthorizationFixture();var started=f.start(); f.callback(started);
        f.base.clock.advance(61);
        assertThat(retention(f).purge(f.base.scope,f.base.credentialId,"retention:test:1")).isPositive();
        var attempt=f.attempt(started.attemptId());assertThat(attempt.status()).isEqualTo(OAuthAuthorizationAttempt.Status.EXPIRED);
        assertThat(attempt.proofs().verifier()).isNull();assertThat(attempt.proofs().code()).isNull();
        assertThat(f.base.endpoint.calls()).isZero();assertThat(f.base.records.versions(f.base.scope,f.base.credentialId)).hasSize(1);
    }
    @Test void expiredDispatchedCodeKeepsUnknownFactAndCannotReplayWhileItsSecretsAreDestroyed() {
        var f=new OAuthAuthorizationFixture();var started=f.start();var callback=f.callback(started);
        f.service.complete(started.attemptId(),started.browserProof(),callback.callbackProof());
        var operation=f.base.oauth.operations(f.base.scope,f.base.credentialId).getFirst();
        f.base.oauth.updateOperation(operation.startExecution(operation.id(),1,f.base.clock.instant()).dispatched(f.base.clock.instant()),operation.versionNo());
        f.base.clock.advance(31);
        retention(f).purge(f.base.scope,f.base.credentialId,"retention:test:2");
        assertThat(f.base.oauth.operation(f.base.scope,operation.id(),false).orElseThrow().state()).isEqualTo(OAuthTokenOperation.State.UNKNOWN);
        assertThat(f.base.oauth.grant(f.base.scope,f.base.connectionId,false).orElseThrow().secret()).isNull();
        assertThat(f.attempt(started.attemptId()).proofs().code()).isNull();
        f.tokens.dispatchAndRecord(f.base.scope, operation.id(), operation.id(), 1);
        assertThat(f.base.endpoint.calls()).isZero();
    }
}

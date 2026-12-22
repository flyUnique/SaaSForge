package io.saasforge.credential.core.oauth;

import io.saasforge.common.http.UriQueryParameters;
import io.saasforge.credential.core.oauth.model.OAuthAuthorizationAttempt;
import io.saasforge.credential.core.oauth.model.OAuthProofs;
import io.saasforge.credential.testsupport.OAuthAuthorizationFixture;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OAuthNativeAuthorizationTest {
    @Test void codeExchangePublishesTheConnectionRefreshGrantAndAnExplicitConnectionOwnedSeed() {
        var f=new OAuthAuthorizationFixture(); var start=f.start(); var candidate=f.callback(start);
        f.service.complete(start.attemptId(),start.browserProof(),candidate.callbackProof());
        var attempt=f.attempt(start.attemptId());
        f.base.endpoint.success("initial-code-access","initial-code-refresh",100,Set.of("read"));
        f.tokens.dispatchAndRecord(f.base.scope, attempt.operationId(), attempt.operationId(), 1);
        f.tokens.publish(f.base.scope,attempt.operationId());
        assertThat(f.base.endpoint.lastCode()).isEqualTo("synthetic-code");
        assertThat(OAuthProofs.challenge(f.base.endpoint.lastVerifier())).isEqualTo(UriQueryParameters.singleValues(start.authorizationUri()).get("code_challenge"));
        assertThat(f.base.connectionState()).isEqualTo("READY");
        assertThat(f.base.currentRefreshToken()).isEqualTo("initial-code-refresh");
        assertThat(f.attempt(start.attemptId()).status()).isEqualTo(OAuthAuthorizationAttempt.Status.SUCCEEDED);
        assertThat(f.attempt(start.attemptId()).proofs().code()).isNull();
        assertThat(f.attempt(start.attemptId()).proofs().verifier()).isNull();
        try(var token=f.tokens.acquire(f.base.use(),f.base.binding.id())) { assertThat(token.token()).isEqualTo("initial-code-access"); token.permit().consume(); }
        assertThat(f.base.endpoint.calls()).isEqualTo(1);
    }

    @Test void aTimelyReturnedCodeResponsePublishesAfterTheExchangeDeadlineWithoutAnotherProviderCall() {
        var f=new OAuthAuthorizationFixture(); var start=f.start(); var candidate=f.callback(start);
        f.service.complete(start.attemptId(),start.browserProof(),candidate.callbackProof());
        Long id=f.attempt(start.attemptId()).operationId();
        f.base.endpoint.success("returned-code-access","returned-code-refresh",100,Set.of("read"));
        f.tokens.dispatchAndRecord(f.base.scope, id, id, 1);
        f.base.clock.advance(61);
        f.tokens.recover(f.base.scope,id);
        assertThat(f.base.operationStates()).containsExactly("PUBLISHED");
        assertThat(f.base.currentRefreshToken()).isEqualTo("returned-code-refresh");
        assertThat(f.attempt(start.attemptId()).status()).isEqualTo(OAuthAuthorizationAttempt.Status.SUCCEEDED);
        assertThat(f.base.endpoint.calls()).isEqualTo(1);
    }

    @Test void aProviderMayOmitTheRefreshTokenAndTheInitialAccessTokenStillServesAuthorizedBindings() {
        var f=new OAuthAuthorizationFixture(); var start=f.start(); var candidate=f.callback(start);
        f.service.complete(start.attemptId(),start.browserProof(),candidate.callbackProof());
        Long id=f.attempt(start.attemptId()).operationId();
        f.base.endpoint.success("no-refresh-code-access",null,100,Set.of("read"));
        f.tokens.dispatchAndRecord(f.base.scope, id, id, 1); f.tokens.publish(f.base.scope,id);
        assertThat(f.base.currentRefreshToken()).isNull();
        try(var token=f.tokens.acquire(f.base.use(),f.base.binding.id())) { assertThat(token.token()).isEqualTo("no-refresh-code-access"); }
        f.base.clock.advance(101);
        assertThatThrownBy(()->f.tokens.acquire(f.base.use(),f.base.binding.id())).hasMessageContaining("OAUTH_REAUTH_REQUIRED");
        assertThat(f.base.endpoint.calls()).isEqualTo(1);
        assertThat(f.base.connectionState()).isEqualTo("REAUTH_REQUIRED");
    }

    @Test void maintenanceChangesAnExpiredConnectionWithoutARefreshTokenToReauthorizationRequired() {
        var f = new OAuthAuthorizationFixture(); var start = f.start(); var candidate = f.callback(start);
        f.service.complete(start.attemptId(), start.browserProof(), candidate.callbackProof());
        Long id = f.attempt(start.attemptId()).operationId();
        f.base.endpoint.success("short-access", null, 10, Set.of("read"));
        f.tokens.dispatchAndRecord(f.base.scope, id, id, 1); f.tokens.publish(f.base.scope, id);
        f.base.clock.advance(9);
        f.tokens.cleanupSecrets(f.base.scope, f.base.credentialId, "retention:before-expiry");
        assertThat(f.base.connectionState()).isEqualTo("READY");
        f.base.clock.advance(2);
        f.tokens.cleanupSecrets(f.base.scope, f.base.credentialId, "retention:after-expiry");
        assertThat(f.base.connectionState()).isEqualTo("REAUTH_REQUIRED");
        assertThat(f.base.endpoint.calls()).isEqualTo(1);
    }

    @Test void unknownCodeExchangeDestroysCodeAndVerifierAndNeverReplaysTheCode() {
        var f=new OAuthAuthorizationFixture(); var start=f.start(); var candidate=f.callback(start);
        f.service.complete(start.attemptId(),start.browserProof(),candidate.callbackProof());
        Long id=f.attempt(start.attemptId()).operationId(); f.base.endpoint.unknown();
        assertThatThrownBy(()->f.tokens.dispatchAndRecord(f.base.scope, id, id, 1)).hasMessageContaining("OAUTH_REAUTH_REQUIRED");
        assertThat(f.base.operationStates()).containsExactly("UNKNOWN");
        assertThat(f.attempt(start.attemptId()).status()).isEqualTo(OAuthAuthorizationAttempt.Status.FAILED);
        assertThat(f.attempt(start.attemptId()).proofs().code()).isNull();
        assertThat(f.attempt(start.attemptId()).proofs().verifier()).isNull();
        f.tokens.recover(f.base.scope,id); f.tokens.dispatchAndRecord(f.base.scope, id, id, 1);
        assertThat(f.base.endpoint.calls()).isEqualTo(1);
    }

    @Test
    void changingTheFamilyFenceAfterPreparationPreventsAnyCodeDispatch() {
        var f=new OAuthAuthorizationFixture(); var start=f.start(); var candidate=f.callback(start);
        f.service.complete(start.attemptId(),start.browserProof(),candidate.callbackProof());
        Long id=f.attempt(start.attemptId()).operationId();
        var grant=f.base.oauth.grant(f.base.scope,f.base.connectionId,false).orElseThrow();
        f.base.oauth.updateGrant(grant.invalidate(io.saasforge.credential.core.oauth.model.OAuthRefreshGrant.State.REAUTH_REQUIRED,
                "test-family-fence:1",f.base.clock.instant()),grant.versionNo());
        f.base.endpoint.success("must-not-publish","must-not-rotate",100,Set.of("read"));
        assertThatThrownBy(()->f.tokens.dispatchAndRecord(f.base.scope, id, id, 1)).hasMessageContaining("OAUTH_");
        assertThat(f.base.endpoint.calls()).isZero();
    }

    @Test
    void aSessionRevokedAfterCompletionButBeforeDispatchIsRecordedAsSessionFailureWithoutSending() {
        var f=new OAuthAuthorizationFixture(); var start=f.start(); var candidate=f.callback(start);
        f.service.complete(start.attemptId(),start.browserProof(),candidate.callbackProof());
        Long id=f.attempt(start.attemptId()).operationId(); f.initiatorAllowed=false;
        assertThatThrownBy(()->f.tokens.dispatchAndRecord(f.base.scope, id, id, 1)).hasMessageContaining("OAUTH_");
        assertThat(f.base.endpoint.calls()).isZero();
        assertThat(f.attempt(start.attemptId()).errorCode()).isEqualTo("OAUTH_SESSION_INVALID");
    }

    @Test
    void disableAndActivateCannotReviveAnAlreadyAcceptedBrowserAuthorization() {
        var f=new OAuthAuthorizationFixture(); var start=f.start(); var candidate=f.callback(start);
        f.service.complete(start.attemptId(),start.browserProof(),candidate.callbackProof());
        Long id=f.attempt(start.attemptId()).operationId();
        f.management.changeStatus(f.user(),f.base.scope,f.base.credentialId,0,io.saasforge.credential.core.model.CredentialStatus.DISABLED);
        f.management.changeStatus(f.user(),f.base.scope,f.base.credentialId,1,io.saasforge.credential.core.model.CredentialStatus.ACTIVE);
        assertThat(f.attempt(start.attemptId()).status()).isEqualTo(OAuthAuthorizationAttempt.Status.FAILED);
        assertThatThrownBy(()->f.tokens.dispatchAndRecord(f.base.scope, id, id, 1)).hasMessageContaining("OAUTH_");
        assertThat(f.base.endpoint.calls()).isZero();
    }
}

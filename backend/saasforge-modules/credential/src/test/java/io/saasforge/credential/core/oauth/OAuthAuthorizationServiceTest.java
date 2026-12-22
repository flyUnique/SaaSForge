package io.saasforge.credential.core.oauth;

import io.saasforge.common.http.UriQueryParameters;
import io.saasforge.credential.core.oauth.model.OAuthAuthorizationAttempt;
import io.saasforge.credential.core.oauth.model.OAuthProofs;
import io.saasforge.credential.testsupport.OAuthAuthorizationFixture;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OAuthAuthorizationServiceTest {
    @Test void startPersistsOnlyDigestsAndEncryptedPkceAndUsesTheExactRegisteredRedirect() {
        var f=new OAuthAuthorizationFixture();
        var started=f.start();
        var query=UriQueryParameters.singleValues(started.authorizationUri());
        assertThat(query).containsEntry("response_type","code").containsEntry("code_challenge_method","S256")
                .containsEntry("redirect_uri",f.callbackUri().toString());
        var attempt=f.attempt(started.attemptId());
        assertThat(attempt.proofs().stateHash()).isEqualTo(OAuthProofs.digest(query.get("state")));
        assertThat(attempt.proofs().browserProofHash()).isEqualTo(OAuthProofs.digest(started.browserProof()));
        assertThat(query.get("code_challenge")).isEqualTo(OAuthProofs.challenge(f.verifier(attempt)));
        assertThat(started.expiresAt()).isEqualTo(f.base.clock.instant().plusSeconds(600));
        assertThat(attempt.toString()).doesNotContain(query.get("state"),started.browserProof(),f.verifier(attempt));
        assertThat(f.base.endpoint.calls()).isZero();
    }

    @Test void callbackIsOnlyACandidateUntilBothBrowserProofsAndTheOriginalSessionAreValidated() {
        var f=new OAuthAuthorizationFixture();
        var start=f.start(); var callback=f.callback(start);
        assertThat(f.attempt(start.attemptId()).status()).isEqualTo(OAuthAuthorizationAttempt.Status.CALLBACK_RECEIVED);
        assertThat(f.base.operationStates()).isEmpty();
        var completed=f.service.complete(start.attemptId(),start.browserProof(),callback.callbackProof());
        assertThat(completed.errorCode()).isNull();
        assertThat(completed.clearProofCookies()).isTrue();
        assertThat(f.attempt(start.attemptId()).status()).isEqualTo(OAuthAuthorizationAttempt.Status.ACCEPTED);
        assertThat(f.base.operationStates()).containsExactly("PREPARED");
        assertThat(f.base.queued).hasSize(1);
        f.service.complete(start.attemptId(),start.browserProof(),callback.callbackProof());
        assertThat(f.base.operationStates()).hasSize(1);
        assertThat(f.base.endpoint.calls()).isZero();
    }

    @Test void theOriginalInitiatorCannotRaceTheCompletionOfACallbackReceivedByAnotherBrowser() {
        var f=new OAuthAuthorizationFixture(); var start=f.start(); var callback=f.callback(start);
        assertThat(f.service.complete(start.attemptId(),start.browserProof(),null).errorCode()).isEqualTo("OAUTH_BROWSER_MISMATCH");
        assertThat(f.attempt(start.attemptId()).status()).isEqualTo(OAuthAuthorizationAttempt.Status.CALLBACK_RECEIVED);
        assertThat(f.service.complete(start.attemptId(),null,callback.callbackProof()).errorCode()).isEqualTo("OAUTH_BROWSER_MISMATCH");
        assertThat(f.attempt(start.attemptId()).status()).isEqualTo(OAuthAuthorizationAttempt.Status.FAILED);
        assertThat(f.attempt(start.attemptId()).proofs().code()).isNull();
        assertThat(f.attempt(start.attemptId()).proofs().verifier()).isNull();
        assertThat(f.base.operationStates()).isEmpty();
    }

    @Test void aGuessedAttemptIdCannotCancelAnotherPersonsCallbackCandidate() {
        var f=new OAuthAuthorizationFixture(); var start=f.start(); f.callback(start);
        assertThat(f.service.complete(start.attemptId(),null,null).clearProofCookies()).isFalse();
        assertThat(f.attempt(start.attemptId()).status()).isEqualTo(OAuthAuthorizationAttempt.Status.CALLBACK_RECEIVED);
        assertThat(f.attempt(start.attemptId()).proofs().code()).isNotNull();
    }

    @Test void restartingAuthorizationReturnsOnlySameSessionCookiesToClear() {
        var f=new OAuthAuthorizationFixture(); var original=f.start();
        var replacement=f.start();
        assertThat(replacement.replacedAttemptIds()).containsExactly(original.attemptId());
        assertThat(f.attempt(original.attemptId()).terminal()).isTrue();
    }

    @Test void revokedSessionChangedConnectionAndExpiredCodeCannotCreateAnExchange() {
        for(int reason=0;reason<3;reason++) {
            var f=new OAuthAuthorizationFixture(); var start=f.start(); var callback=f.callback(start);
            if(reason==0) f.initiatorAllowed=false;
            else if(reason==1) f.replaceConnection();
            else f.base.clock.advance(61);
            assertThat(f.service.complete(start.attemptId(),start.browserProof(),callback.callbackProof()).errorCode()).isNotNull();
            assertThat(f.base.operationStates()).isEmpty();
            assertThat(f.attempt(start.attemptId()).proofs().code()).isNull();
            assertThat(f.attempt(start.attemptId()).proofs().verifier()).isNull();
        }
    }

    @Test void startRequiresItsOwnPermissionRegisteredOriginAndCurrentCasAndLimitsOutstandingAttemptsPerSession() {
        var f=new OAuthAuthorizationFixture();
        assertThatThrownBy(()->f.startReadOnly()).hasMessageContaining("CREDENTIAL_PERMISSION_DENIED");
        assertThatThrownBy(()->f.startFrom("https://attacker.example")).hasMessageContaining("OAUTH_BROWSER_ORIGIN_DENIED");
        for(int index=0;index<5;index++) f.startConnection(f.addConnection("connection-"+index));
        assertThatThrownBy(()->f.startConnection(f.addConnection("too-many"))).hasMessageContaining("OAUTH_SESSION_ATTEMPT_LIMIT");
    }

    @Test void issuerModeAndAttemptDeadlineAreCheckedBeforeAcceptingAnyCallbackCandidate() {
        for(int reason=0;reason<3;reason++) {
            var f=new OAuthAuthorizationFixture(); var start=f.start();
            String state=UriQueryParameters.singleValues(start.authorizationUri()).get("state");
            if(reason==2) f.base.clock.advance(601);
            var callback=new io.saasforge.credential.core.oauth.model.OAuthCallbackParameters(state,"synthetic-code",null,
                    reason==0?"https://attacker.example":null,reason==1
                    ?io.saasforge.credential.core.oauth.model.OAuthClientConfiguration.ResponseMode.FORM_POST
                    :io.saasforge.credential.core.oauth.model.OAuthClientConfiguration.ResponseMode.QUERY);
            var registration=f.base.oauth.registration(f.base.scope,f.base.credentialId,false).orElseThrow();
            assertThatThrownBy(()->f.service.receiveCallback(registration.id(),callback)).hasMessageContaining("OAUTH_CALLBACK_INVALID");
            assertThat(f.attempt(start.attemptId()).terminal()).isTrue();
            assertThat(f.attempt(start.attemptId()).proofs().verifier()).isNull();
            assertThat(f.base.operationStates()).isEmpty();
        }
    }

    @Test void aWrongOrRepeatedStateCannotAcceptOrOverwriteAnExistingCandidate() {
        var f=new OAuthAuthorizationFixture(); var start=f.start();
        var registration=f.base.oauth.registration(f.base.scope,f.base.credentialId,false).orElseThrow();
        var invalid=new io.saasforge.credential.core.oauth.model.OAuthCallbackParameters(OAuthProofs.random(),"synthetic-code",null,null,
                io.saasforge.credential.core.oauth.model.OAuthClientConfiguration.ResponseMode.QUERY);
        assertThatThrownBy(()->f.service.receiveCallback(registration.id(),invalid)).hasMessageContaining("OAUTH_CALLBACK_INVALID");
        assertThat(f.attempt(start.attemptId()).status()).isEqualTo(OAuthAuthorizationAttempt.Status.PENDING);
        var candidate=f.callback(start);
        assertThatThrownBy(()->f.callback(start)).hasMessageContaining("OAUTH_CALLBACK_INVALID");
        assertThat(OAuthProofs.matches(f.attempt(start.attemptId()).proofs().callbackProofHash(),candidate.callbackProof())).isTrue();
    }

    @Test
    void inconsistentRegistrationPolicyCannotIssueAnAuthorizationUrl() {
        var f=new OAuthAuthorizationFixture();
        var registration=f.base.oauth.registration(f.base.scope,f.base.credentialId,false).orElseThrow();
        f.base.oauth.updateRegistration(registration.revise(registration.configuration(),2,registration.updatedBy(),f.base.clock.instant()),registration.versionNo());
        assertThatThrownBy(f::start).hasMessageContaining("OAUTH_REGISTRATION_MISMATCH");
        assertThat(f.attempts.outstandingForSession(f.base.scope,901L,f.base.clock.instant())).isEmpty();
    }
}

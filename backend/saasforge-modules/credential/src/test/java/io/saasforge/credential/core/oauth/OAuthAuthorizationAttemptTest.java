package io.saasforge.credential.core.oauth;

import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.oauth.model.OAuthAuthorizationAttempt;
import io.saasforge.credential.core.oauth.model.OAuthClientConfiguration;
import io.saasforge.security.crypto.EncryptedCredential;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OAuthAuthorizationAttemptTest {
    private final Instant now=Instant.parse("2026-11-06T00:00:00Z");
    private final EncryptedCredential material=new EncryptedCredential("synthetic-ciphertext","synthetic-nonce","test-key");

    @Test void callbackAcceptanceAndCompletionRetainFactsButDestroyTerminalProtocolSecrets() {
        var pending=pending();
        var received=pending.received(new OAuthAuthorizationAttempt.Proofs(pending.proofs().stateHash(),pending.proofs().browserProofHash(),
                "c".repeat(64),material,material),null,now.plusSeconds(60),"credential-oauth-callback:101",now);
        assertThat(received.status()).isEqualTo(OAuthAuthorizationAttempt.Status.CALLBACK_RECEIVED);
        var accepted=received.accept(701L,"credential-oauth-completion:101",now);
        assertThat(accepted.consumedAt()).isEqualTo(now);
        assertThat(accepted.operationId()).isEqualTo(701L);
        var succeeded=accepted.terminal(OAuthAuthorizationAttempt.Status.SUCCEEDED,null,"credential-oauth-operation:701",now);
        assertThat(succeeded.proofs().verifier()).isNull();
        assertThat(succeeded.proofs().code()).isNull();
        assertThat(succeeded.requestedBy()).isEqualTo(501L);
        assertThat(succeeded.sessionId()).isEqualTo(601L);
        assertThat(succeeded.toString()).doesNotContain("synthetic-ciphertext","synthetic-nonce");
        assertThatThrownBy(()->received.accept(0L,"credential-oauth-completion:101",now)).hasMessageContaining("CREDENTIAL_ID_INVALID");
        assertThatThrownBy(()->succeeded.accept(702L,"credential-oauth-completion:101",now)).hasMessageContaining("OAUTH_ATTEMPT_STATE_CONFLICT");
    }

    @Test void knownReturnedPublicationMayOutliveTheCodeWhileItsCodeAndVerifierCopiesAreRemoved() {
        var pending=pending();
        var accepted=pending.received(new OAuthAuthorizationAttempt.Proofs("a".repeat(64),"b".repeat(64),"c".repeat(64),material,material),
                null,now.plusSeconds(60),"credential-oauth-callback:101",now).accept(701L,"credential-oauth-completion:101",now);
        var cleared=accepted.clearExchangeMaterial("credential-oauth-secret-cleanup:101",now.plusSeconds(61));
        assertThat(cleared.status()).isEqualTo(OAuthAuthorizationAttempt.Status.ACCEPTED);
        assertThat(cleared.proofs().code()).isNull();
        assertThat(cleared.proofs().verifier()).isNull();
        assertThat(cleared.operationId()).isEqualTo(701L);
    }

    private OAuthAuthorizationAttempt pending() {
        return new OAuthAuthorizationAttempt(101L,new CredentialScope(1L,2L),201L,1,301L,401L,0,1,501L,601L,
                new OAuthAuthorizationAttempt.Request(Set.of("read"),Set.of(),null,OAuthClientConfiguration.ResponseMode.QUERY),
                new OAuthAuthorizationAttempt.Proofs("a".repeat(64),"b".repeat(64),null,material,null),
                OAuthAuthorizationAttempt.Status.PENDING,now.plusSeconds(600),null,null,null,null,null,0,
                "credential-oauth-start:101",now,now);
    }
}

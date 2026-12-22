package io.saasforge.credential.core.oauth;

import io.saasforge.credential.testsupport.OAuthTestFixture;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OAuthTokenServiceTest {
    @Test
    void queuedOperationKeepsItsExecutionBudgetUntilTheWorkerStarts() {
        var f = OAuthTestFixture.clientCredentials(Set.of("read"), null);
        Long operation = f.prepare();
        f.clock.advance(20);
        f.endpoint.success("queued-access", null, 100, Set.of("read"));
        org.assertj.core.api.Assertions.assertThatCode(() -> f.dispatchAndRecord(operation)).doesNotThrowAnyException();
        assertThat(f.operationStates()).containsExactly("RETURNED");
        assertThat(f.endpoint.calls()).isEqualTo(1);
    }

    @Test
    void aDefiniteScopeOrTargetFailurePreservesTheKnownRefreshFamilyAndOtherConsumers() {
        for (String error : Set.of("invalid_scope", "invalid_target")) {
            var f = OAuthTestFixture.authorizationCode(Set.of("read"), Set.of("read", "write"));
            f.endpoint.success("access-a", "refresh-known", 100, Set.of("read"));
            try (var token = f.acquire()) { assertThat(token.token()).isEqualTo("access-a"); }
            var other = f.bindingService.bind(f.user(), new io.saasforge.credential.core.service.BindCredentialCommand(
                    f.scope, f.credentialId, new io.saasforge.credential.core.model.CredentialConsumerRef("TEST_RESOURCE", 43L),
                    "AUTHENTICATION", java.net.URI.create("https://resource.example/api"),
                    io.saasforge.credential.core.model.CredentialAuthenticationScheme.OAUTH2_AUTHORIZATION_CODE,
                    f.connectionId, Set.of("write"), null));
            var use = new io.saasforge.credential.core.model.CredentialUseContext(f.user(), other.consumer(),
                    other.purpose(), java.net.URI.create("https://resource.example/api"), f.clock.instant().plusSeconds(30), "request:bad-binding", 0);
            f.endpoint.error(error);
            assertThatThrownBy(() -> f.acquire(use, other.id())).hasMessageContaining("OAUTH_" + error.toUpperCase(java.util.Locale.ROOT));
            assertThat(f.currentRefreshToken()).isEqualTo("refresh-known");
            assertThat(f.connectionState()).isEqualTo("READY");
            try (var token = f.acquire()) { assertThat(token.token()).isEqualTo("access-a"); }
            assertThatThrownBy(() -> f.acquire(use, other.id())).hasMessageContaining("OAUTH_CONFIGURATION_CORRECTION_REQUIRED");
            assertThat(f.endpoint.calls()).isEqualTo(2);
        }
    }

    @Test
    void refreshAdmissionDoesNotMaterializeUnboundedTerminalHistory() {
        var f = OAuthTestFixture.authorizationCode(Set.of("read"), Set.of("read"));
        ((io.saasforge.credential.testsupport.MemoryOAuthRepository) f.oauth).rejectHistoricalReads = true;
        f.endpoint.success("bounded-access", "bounded-refresh", 100, Set.of("read"));
        try (var token = f.acquire()) { assertThat(token.token()).isEqualTo("bounded-access"); }
        assertThat(f.endpoint.calls()).isEqualTo(1);
    }

    @Test
    void clientCredentialsAreCachedByTheCompleteBindingIdentityAndRefetchedNearExpiry() {
        var f=OAuthTestFixture.clientCredentials(Set.of("read"),null);
        f.endpoint.success("access-first",null,100,Set.of("read"));
        try(var token=f.acquire()) { assertThat(token.token()).isEqualTo("access-first"); token.permit().consume(); }
        try(var token=f.acquire()) { assertThat(token.token()).isEqualTo("access-first"); }
        assertThat(f.endpoint.calls()).isEqualTo(1);
        f.clock.advance(91);
        f.endpoint.success("access-next",null,100,Set.of("read"));
        try(var token=f.acquire()) { assertThat(token.token()).isEqualTo("access-next"); }
        assertThat(f.endpoint.calls()).isEqualTo(2);
        assertThat(f.operationStates()).containsOnly("PUBLISHED");
        assertThat(f.returnedResponseCopies()).isZero();
    }

    @Test
    void missingExpiryRequiresAnExplicitPolicyAndNarrowedScopesCannotBeUsed() {
        var missing=OAuthTestFixture.clientCredentials(Set.of("read"),null);
        missing.endpoint.success("access-no-expiry",null,null,Set.of("read"));
        assertThatThrownBy(missing::acquire).hasMessageContaining("OAUTH_TOKEN_EXPIRY_REQUIRED");
        assertThat(missing.availableTokens()).isZero();
        var fixed=OAuthTestFixture.clientCredentials(Set.of("read"),60L);
        fixed.endpoint.success("access-fixed",null,null,Set.of("read"));
        try(var token=fixed.acquire()) { assertThat(token.expiresAt()).isEqualTo(fixed.clock.instant().plusSeconds(60)); }
        var narrowed=OAuthTestFixture.clientCredentials(Set.of("read","write"),null);
        narrowed.endpoint.success("access-narrow",null,100,Set.of("read"));
        assertThatThrownBy(narrowed::acquire).hasMessageContaining("OAUTH_TOKEN_SCOPE_INSUFFICIENT");
        assertThat(narrowed.availableTokens()).isZero();
    }

    @Test
    void refreshTokenRotationIsPublishedAtomicallyWithoutChangingFamilyConsent() {
        var f=OAuthTestFixture.authorizationCode(Set.of("read"),Set.of("read","write"));
        f.endpoint.success("access-next","refresh-next",100,Set.of("read"));
        try(var token=f.acquire()) { assertThat(token.token()).isEqualTo("access-next"); }
        assertThat(f.currentRefreshToken()).isEqualTo("refresh-next");
        assertThat(f.refreshVersion()).isEqualTo(2);
        assertThat(f.consentScopes()).containsExactlyInAnyOrder("read","write");
        assertThat(f.endpoint.sentRefreshTokens()).containsExactly("refresh-initial");
        assertThat(f.returnedResponseCopies()).isZero();
    }

    @Test
    void anUnknownRefreshCannotBeReplayedByAcquireOrRecovery() {
        var f=OAuthTestFixture.authorizationCode(Set.of("read"),Set.of("read"));
        f.endpoint.unknown();
        assertThatThrownBy(f::acquire).hasMessageContaining("OAUTH_REAUTH_REQUIRED");
        assertThat(f.connectionState()).isEqualTo("REAUTH_REQUIRED");
        assertThat(f.currentRefreshToken()).isNull();
        assertThat(f.operationStates()).containsExactly("UNKNOWN");
        f.recoverAll();
        assertThatThrownBy(f::acquire).hasMessageContaining("OAUTH_REAUTH_REQUIRED");
        assertThat(f.endpoint.calls()).isEqualTo(1);
    }

    @Test
    void aDurablyReturnedResponseRecoversPublicationWithoutCallingTheProviderAgain() {
        var f=OAuthTestFixture.authorizationCode(Set.of("read"),Set.of("read"));
        f.endpoint.success("access-returned","refresh-returned",100,Set.of("read"));
        Long operation=f.prepare();
        f.dispatchAndRecord(operation);
        assertThat(f.operationStates()).containsExactly("RETURNED");
        assertThat(f.currentRefreshToken()).isEqualTo("refresh-initial");
        f.clock.advance(20);
        f.recoverAll();
        assertThat(f.currentRefreshToken()).isEqualTo("refresh-returned");
        assertThat(f.operationStates()).containsExactly("PUBLISHED");
        try(var token=f.acquire()) { assertThat(token.token()).isEqualTo("access-returned"); }
        assertThat(f.endpoint.calls()).isEqualTo(1);
    }

    @Test
    void clientSecretRotationIsBusyDuringAnOperationAndKeepsTheKnownRefreshGrantAfterPublication() {
        var f=OAuthTestFixture.authorizationCode(Set.of("read"),Set.of("read"));
        f.endpoint.success("access-one","refresh-two",100,Set.of("read"));
        Long operation=f.prepare();
        assertThatThrownBy(()->f.rotateClientSecret("client-replacement")).hasMessageContaining("OAUTH_OPERATION_BUSY");
        f.dispatchAndRecord(operation);
        f.recoverAll();
        f.rotateClientSecret("client-replacement");
        assertThat(f.currentRefreshToken()).isEqualTo("refresh-two");
        assertThat(f.availableTokens()).isZero();
        f.endpoint.success("access-new-client","refresh-three",100,Set.of("read"));
        try(var token=f.acquire()) { assertThat(token.token()).isEqualTo("access-new-client"); }
        assertThat(f.endpoint.lastClientSecret()).isEqualTo("client-replacement");
    }

    @Test
    void invalidGrantAndLateRefreshInvalidateTheWholeFamilyAndNeverReplay() {
        for (boolean late : new boolean[]{false,true}) {
            var f=OAuthTestFixture.authorizationCode(Set.of("read"),Set.of("read"));
            if (late) {
                f.endpoint.success("late-access","late-refresh",100,Set.of("read"));
                f.endpoint.beforeReturn=()->f.clock.advance(11);
            } else f.endpoint.error("invalid_grant");
            assertThatThrownBy(f::acquire).hasMessageContaining("OAUTH_REAUTH_REQUIRED");
            assertThat(f.connectionState()).isEqualTo("REAUTH_REQUIRED");
            assertThat(f.currentRefreshToken()).isNull();
            assertThat(f.availableTokens()).isZero();
            f.recoverAll();
            assertThat(f.endpoint.calls()).isEqualTo(1);
        }
    }

    @Test
    void admissionRejectedBeforeNativeDispatchPreservesRefreshWithoutClaimingReauthorizationIsRequired() {
        var f=OAuthTestFixture.authorizationCode(Set.of("read"),Set.of("read"));
        f.endpoint.beforePrepare=()->f.management.changeStatus(f.user(),f.scope,f.credentialId,0,io.saasforge.credential.core.model.CredentialStatus.DISABLED);
        f.endpoint.success("never-sent",null,100,Set.of("read"));
        assertThatThrownBy(f::acquire).hasMessageContaining("OAUTH_TOKEN_UNAVAILABLE");
        assertThat(f.currentRefreshToken()).isEqualTo("refresh-initial");
        assertThat(f.connectionState()).isEqualTo("READY");
        assertThat(f.endpoint.calls()).isZero();
        assertThat(f.oauth.operations(f.scope,f.credentialId).getFirst().errorCode()).isEqualTo("OAUTH_NOT_SENT");
    }

    @Test
    void definiteNotSentKeepsTheOldRefreshButUnknownClientCredentialsHaveABoundedNewGenerationPolicy() {
        var refresh=OAuthTestFixture.authorizationCode(Set.of("read"),Set.of("read"));
        refresh.endpoint.notSent();
        assertThatThrownBy(refresh::acquire).hasMessageContaining("OAUTH_TOKEN_UNAVAILABLE");
        assertThat(refresh.currentRefreshToken()).isEqualTo("refresh-initial");
        assertThat(refresh.connectionState()).isEqualTo("READY");
        var cc=OAuthTestFixture.clientCredentials(Set.of("read"),null);
        for (int i=0;i<3;i++) {
            cc.endpoint.unknown();
            assertThatThrownBy(cc::acquire).hasMessageContaining("OAUTH_TOKEN_UNAVAILABLE");
        }
        assertThatThrownBy(cc::acquire).hasMessageContaining("OAUTH_ACQUISITION_COOLDOWN");
        assertThat(cc.endpoint.calls()).isEqualTo(3);
        assertThat(cc.operationStates()).containsExactly("UNKNOWN","UNKNOWN","UNKNOWN");
        var bad=OAuthTestFixture.clientCredentials(Set.of("read"),null);
        bad.endpoint.error("invalid_client");
        assertThatThrownBy(bad::acquire).hasMessageContaining("OAUTH_INVALID_CLIENT");
        assertThatThrownBy(bad::acquire).hasMessageContaining("OAUTH_CONFIGURATION_CORRECTION_REQUIRED");
        assertThat(bad.endpoint.calls()).isEqualTo(1);
    }

    @Test
    void aLate401OnlyInvalidatesItsOwnTokenVersionAndDispatchRechecksTheLiveToken() {
        var f=OAuthTestFixture.clientCredentials(Set.of("read"),null);
        f.endpoint.success("access-old",null,100,Set.of("read"));
        try(var old=f.acquire()) {
            f.clock.advance(91);
            f.endpoint.success("access-current",null,100,Set.of("read"));
            try(var current=f.acquire()) {
                old.invalidate();
                assertThat(f.availableTokens()).isEqualTo(1);
                current.invalidate();
                assertThat(f.availableTokens()).isZero();
                assertThatThrownBy(()->current.permit().consume()).hasMessageContaining("OAUTH_TOKEN_STALE");
            }
        }
        assertThat(f.endpoint.calls()).isEqualTo(2);
    }

    @Test
    void aShortLivedTokenCanBeUsedBeforeItsFractionalRefreshWindowAndItsOperationIsScheduledOnce() {
        var f=OAuthTestFixture.clientCredentials(Set.of("read"),null);
        f.endpoint.success("short-lived",null,1,Set.of("read"));
        try(var lease=f.acquire()) { assertThat(lease.token()).isEqualTo("short-lived"); }
        assertThat(f.endpoint.calls()).isEqualTo(1);
        assertThat(f.queued).hasSize(1);
    }

    @Test
    void unbindingDestroysOnlyThatConsumersCacheAndKeepsTheSharedRefreshGrant() {
        var f=OAuthTestFixture.authorizationCode(Set.of("read"),Set.of("read"));
        f.endpoint.success("access-bound","refresh-bound",100,Set.of("read"));
        try(var lease=f.acquire()) { assertThat(lease.token()).isEqualTo("access-bound"); }
        f.bindingService.unbind(f.user(),f.scope,f.binding.id(),f.binding.versionNo());
        assertThat(f.availableTokens()).isZero();
        assertThat(f.currentRefreshToken()).isEqualTo("refresh-bound");
        assertThat(f.connectionState()).isEqualTo("READY");
    }

    @Test
    void aKnownRotatingResponseKeepsItsRefreshTokenButCannotReviveAnUnboundConsumersCache() {
        var f=OAuthTestFixture.authorizationCode(Set.of("read"),Set.of("read"));
        f.endpoint.success("access-unbound","refresh-confirmed",100,Set.of("read"));
        Long operation=f.prepare(); f.dispatchAndRecord(operation);
        f.bindingService.unbind(f.user(),f.scope,f.binding.id(),f.binding.versionNo());
        f.recoverAll();
        assertThat(f.currentRefreshToken()).isEqualTo("refresh-confirmed");
        assertThat(f.availableTokens()).isZero();
        assertThat(f.operationStates()).containsExactly("PUBLISHED");
        assertThat(f.endpoint.calls()).isEqualTo(1);
    }

    @Test
    void disablingKeepsAKnownRotatedRefreshFactWithoutMakingAccessTokensAvailable() {
        var f=OAuthTestFixture.authorizationCode(Set.of("read"),Set.of("read"));
        f.endpoint.success("access-disabled","refresh-confirmed",100,Set.of("read"));
        Long operation=f.prepare(); f.dispatchAndRecord(operation);
        f.management.changeStatus(f.user(),f.scope,f.credentialId,0,io.saasforge.credential.core.model.CredentialStatus.DISABLED);
        f.recoverAll();
        assertThat(f.currentRefreshToken()).isEqualTo("refresh-confirmed");
        assertThat(f.availableTokens()).isZero();
        assertThat(f.records.find(f.scope,f.credentialId).orElseThrow().status()).isEqualTo(io.saasforge.credential.core.model.CredentialStatus.DISABLED);
    }

    @Test
    void revokingCannotBeUndoneByADurablyReturnedOldGeneration() {
        var f=OAuthTestFixture.authorizationCode(Set.of("read"),Set.of("read"));
        f.endpoint.success("access-revoked","refresh-revoked",100,Set.of("read"));
        Long operation=f.prepare(); f.dispatchAndRecord(operation);
        f.management.changeStatus(f.user(),f.scope,f.credentialId,0,io.saasforge.credential.core.model.CredentialStatus.REVOKED);
        assertThatThrownBy(f::recoverAll).hasMessageContaining("OAUTH_REAUTH_REQUIRED");
        assertThat(f.currentRefreshToken()).isNull();
        assertThat(f.availableTokens()).isZero();
        assertThat(f.connectionState()).isEqualTo("REVOKED");
        assertThat(f.endpoint.calls()).isEqualTo(1);
    }

    @Test
    void aWaiterThatDiscoversUnknownCannotAutomaticallyCreateAnotherClientCredentialsGeneration() {
        var f=OAuthTestFixture.clientCredentials(Set.of("read"),null);
        Long id=f.prepare();
        var operation=f.oauth.operation(f.scope,id,false).orElseThrow();
        f.oauth.updateOperation(operation.startExecution(operation.id(),1,f.clock.instant()).dispatched(f.clock.instant()),operation.versionNo());
        f.clock.advance(11);
        f.endpoint.success("next-demand-access",null,100,Set.of("read"));
        assertThatThrownBy(f::acquire).hasMessageContaining("OAUTH_TOKEN_UNAVAILABLE");
        assertThat(f.endpoint.calls()).isZero();
        assertThat(f.operationStates()).containsExactly("UNKNOWN");
        try(var next=f.acquire()) { assertThat(next.token()).isEqualTo("next-demand-access"); }
        assertThat(f.endpoint.calls()).isEqualTo(1);
    }
    @Test void exportedCompositeConstraintCannotAuthorizeAnotherCredentialWithMatchingVersionNumbers() {
        var f=OAuthTestFixture.clientCredentials(java.util.Set.of("read"),null);
        f.endpoint.success("synthetic-access",null,60,java.util.Set.of("read"));
        try(var lease=f.acquire()) {
            var foreign=f.management.create(f.user(),new io.saasforge.credential.core.service.CreateCredentialCommand(f.scope,"other-client","Other client",
                    new io.saasforge.credential.core.model.CredentialMaterial.OAuth2Client(io.saasforge.credential.core.model.CredentialMaterial.ClientAuthentication.CLIENT_SECRET_BASIC,"other-secret",null),null));
            assertThatThrownBy(()->lease.useConstraint().check(foreign,f.binding)).hasMessageContaining("OAUTH_TOKEN_STALE");
            assertThat(lease.requiredTlsIdentity()).isNull();
        }
    }

}

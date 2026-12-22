package io.saasforge.credential.core.oauth;

import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.oauth.model.OAuthClientConfiguration;
import io.saasforge.credential.core.service.OAuthManagementService;
import io.saasforge.credential.testsupport.MemoryCredentialRepository;
import io.saasforge.credential.testsupport.OAuthTestFixture;
import org.junit.jupiter.api.Test;
import java.net.URI;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OAuthManagementServiceTest {
    @Test void changingPolicyInvalidatesBindingsAndTheWholeRefreshFamilyWithoutReplayingAnyOperation() {
        var f=OAuthTestFixture.authorizationCode(Set.of("read"),Set.of("read"));
        var service=new OAuthManagementService(f.records,f.oauth,f.tokens,MemoryCredentialRepository.directTransactions(),f.ids::incrementAndGet,f.clock);
        var old=f.oauth.registration(f.scope,f.credentialId,false).orElseThrow();
        var c=old.configuration();
        var replacement=new OAuthClientConfiguration(c.issuer(),"changed-client",c.grantType(),c.clientAuthentication(),c.endpoints(),c.allowedScopes(),c.allowedAudiences(),c.tokenPolicy(),c.authorizationPolicy());
        service.saveRegistration(f.user(),f.scope,f.credentialId,0,old.versionNo(),replacement);
        assertThat(f.records.find(f.scope,f.credentialId).orElseThrow().policyGeneration()).isEqualTo(2);
        assertThat(f.currentRefreshToken()).isNull();
        assertThat(f.connectionState()).isEqualTo("REAUTH_REQUIRED");
        assertThatThrownBy(f::acquire).isInstanceOf(RuntimeException.class);
        assertThat(f.endpoint.calls()).isZero();
        assertThatThrownBy(()->service.saveRegistration(f.user(),f.scope,f.credentialId,0,old.versionNo(),replacement)).hasMessageContaining("CREDENTIAL_CAS_CONFLICT");
    }
    @Test void policyIsBusyDuringNativeOperationsAndCannotBeWrittenAcrossApps() {
        var f=OAuthTestFixture.clientCredentials(Set.of("read"),null);
        var service=new OAuthManagementService(f.records,f.oauth,f.tokens,MemoryCredentialRepository.directTransactions(),f.ids::incrementAndGet,f.clock);
        f.prepare();
        var old=f.oauth.registration(f.scope,f.credentialId,false).orElseThrow();
        assertThatThrownBy(()->service.saveRegistration(f.user(),f.scope,f.credentialId,0,0,old.configuration())).hasMessageContaining("OAUTH_OPERATION_BUSY");
        assertThatThrownBy(()->service.saveRegistration(f.user(),new CredentialScope(11L,20L),f.credentialId,0,0,old.configuration())).hasMessageContaining("CREDENTIAL_SCOPE_MISMATCH");
    }
    @Test void tlsConfigurationCannotBorrowAnotherConsumersBinding() {
        var f=OAuthTestFixture.clientCredentials(Set.of("read"),null);
        var service=new OAuthManagementService(f.records,f.oauth,f.tokens,MemoryCredentialRepository.directTransactions(),f.ids::incrementAndGet,f.clock,f.bindings);
        var old=f.oauth.registration(f.scope,f.credentialId,false).orElseThrow();var c=old.configuration();
        var policy=new OAuthClientConfiguration.TokenPolicy(null,10,65536,f.binding.id(),false,true);
        var invalid=new OAuthClientConfiguration(c.issuer(),c.clientId(),c.grantType(),c.clientAuthentication(),c.endpoints(),c.allowedScopes(),c.allowedAudiences(),policy,c.authorizationPolicy());
        assertThatThrownBy(()->service.saveRegistration(f.user(),f.scope,f.credentialId,0,0,invalid)).hasMessageContaining("OAUTH_TLS_BINDING_MISMATCH");
    }
    @Test void newConnectionHasExplicitConsentAndIsNotReadyBeforeAuthorization() {
        var f=OAuthTestFixture.authorizationCode(Set.of("read"),Set.of("read"));
        var service=new OAuthManagementService(f.records,f.oauth,f.tokens,MemoryCredentialRepository.directTransactions(),f.ids::incrementAndGet,f.clock);
        var connection=service.createConnection(f.user(),f.scope,f.credentialId,"second",Set.of("read"),Set.of(),null);
        assertThat(connection.status().name()).isEqualTo("PENDING_AUTHORIZATION");
        assertThat(connection.refreshGrantId()).isNull();
        assertThatThrownBy(()->service.createConnection(f.user(),f.scope,f.credentialId,"third",Set.of("write"),Set.of(),null)).hasMessageContaining("OAUTH_SCOPE_DENIED");
        assertThat(f.oauth.connections(f.scope,f.credentialId)).hasSize(2);
    }
}

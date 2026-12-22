package io.saasforge.credential.core.oauth;

import io.saasforge.credential.adapter.crypto.CredentialTlsIdentityFactory;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialTlsIdentityReference;
import io.saasforge.credential.core.oauth.model.OAuthClientConfiguration;
import io.saasforge.credential.core.oauth.model.OAuthClientRegistration;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.OAuthTlsSupport;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.testsupport.OAuthTestFixture;
import io.saasforge.credential.testsupport.MemoryCredentialRepository;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.testsupport.ControlledHttpsIdentity;
import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OAuthNativeTlsTest {
    @Test void nativeTlsPinsCurrentCertificateAndRejectsDisableBeforeDispatchWithoutSending() throws Exception {
        var f=OAuthTestFixture.clientCredentials(Set.of("read"),null);
        try(var identity=ControlledHttpsIdentity.create(List.of("client.test"))) {
            f.clock.advance(java.time.Duration.between(f.clock.instant(),java.time.Instant.now()).getSeconds()+1);
            var material=new CredentialMaterial.ClientCertificate(CredentialMaterial.CertificateFormat.PKCS12,
                    Base64.getEncoder().encodeToString(Files.readAllBytes(identity.keyStorePath())),null,ControlledHttpsIdentity.PASSWORD);
            var certificate=bindCertificate(f,material);
            var support=new OAuthTlsSupport(f.records,f.bindings,f.oauth,f.cipher,new io.saasforge.credential.adapter.crypto.CredentialMaterialCodec(new tools.jackson.databind.json.JsonMapper()),
                    new CredentialTlsIdentityFactory(f.clock),MemoryCredentialRepository.directTransactions(),f.ids::incrementAndGet,f.clock);
            support.lock(f.scope,f.credentialId,f.binding.id());
            var expected=CredentialTlsIdentityReference.from(certificate,f.records.version(f.scope,certificate.id(),1).orElseThrow().materialFacts().certificateFingerprint()).value();
            assertThat(support.identity(f.scope,f.credentialId,true)).isEqualTo(expected);

            Long operationId=f.tokens.prepareOperation(f.use(),f.binding.id());
            var operation=f.oauth.operation(f.scope,operationId,false).orElseThrow();
            assertThatThrownBy(() -> f.management.rotate(f.user(),new io.saasforge.credential.core.service.RotateCredentialCommand(f.scope,certificate.id(),0,material,null)))
                    .hasMessageContaining("OAUTH_OPERATION_BUSY");
            var executing=operation.startExecution(operation.id(),1,f.clock.instant());
            f.oauth.updateOperation(executing,operation.versionNo());
            try(var lease=support.open(executing)) {
                assertThat(lease.sslContext()).isNotNull();
                f.management.changeStatus(f.user(),f.scope,certificate.id(),0,CredentialStatus.DISABLED);
                assertThatThrownBy(lease::admit).hasMessageContaining("CREDENTIAL_INACTIVE");
            }
            assertThat(f.endpoint.calls()).isZero();
            assertThat(support.identity(f.scope,f.credentialId,false)).isEqualTo(expected);
            f.management.changeStatus(f.user(),f.scope,certificate.id(),1,CredentialStatus.ACTIVE);
            f.endpoint.success("synthetic-certificate-bound-access",null,300,Set.of("read"));
            f.tokens.jobTerminated(f.scope,operation.id(),operation.id(),1);
            Long next=f.prepare();
            f.dispatchAndRecord(next);f.tokens.publish(f.scope,next);
            assertThat(f.endpoint.calls()).isEqualTo(1);assertThat(f.endpoint.tlsContext()).isNotNull();
            try(var token=f.acquire()) {assertThat(token.requiredTlsIdentity()).isEqualTo(expected);}
            assertThat(f.oauth.tokens(f.scope,f.credentialId).getFirst().key().tlsIdentity()).isEqualTo(expected);
        }
    }
    @Test void authorizationCodeAndRemoteRevocationUseTheSameExplicitCertificateIdentity() throws Exception { exerciseRevocation(false); }
    @Test void aDifferentRevocationOriginRequiresItsOwnExplicitCertificateBinding() throws Exception { exerciseRevocation(true); }
    private static void exerciseRevocation(boolean separateOrigin) throws Exception {
        var f=new io.saasforge.credential.testsupport.OAuthAuthorizationFixture();
        f.enableRevocationEndpoint();
        if(separateOrigin) {
            var registration=f.base.oauth.registration(f.base.scope,f.base.credentialId,false).orElseThrow();var c=registration.configuration();
            f.base.oauth.updateRegistration(registration.revise(new OAuthClientConfiguration(c.issuer(),c.clientId(),c.grantType(),c.clientAuthentication(),
                    new OAuthClientConfiguration.Endpoints(c.endpoints().authorization(),c.endpoints().token(),java.net.URI.create("https://revoke.example/revoke"),c.endpoints().redirect()),
                    c.allowedScopes(),c.allowedAudiences(),c.tokenPolicy(),c.authorizationPolicy()),registration.policyGeneration(),registration.updatedBy(),f.base.clock.instant()),registration.versionNo());
        }
        try(var identity=ControlledHttpsIdentity.create(List.of("client.test"))) {
            f.base.clock.advance(java.time.Duration.between(f.base.clock.instant(),java.time.Instant.now()).getSeconds()+1);
            var material=new CredentialMaterial.ClientCertificate(CredentialMaterial.CertificateFormat.PKCS12,
                    Base64.getEncoder().encodeToString(Files.readAllBytes(identity.keyStorePath())),null,ControlledHttpsIdentity.PASSWORD);
            var certificate=bindCertificate(f.base,material);
            if(separateOrigin) {
                var registration=f.base.oauth.registration(f.base.scope,f.base.credentialId,false).orElseThrow();
                f.base.bindings.insert(new CredentialBinding(f.base.ids.incrementAndGet(),f.base.scope,certificate.id(),new CredentialConsumerRef("OAUTH_CLIENT_REGISTRATION",registration.id()),
                        "OAUTH_REVOCATION_TLS","https://revoke.example:443",CredentialAuthenticationScheme.TLS_CLIENT_CERTIFICATE,1,1,null,Set.of(),null,
                        CredentialBinding.Status.ACTIVE,0,MetadataMaintenanceActor.from(f.user()),f.base.clock.instant(),null,null));
            }
            var expected=CredentialTlsIdentityReference.from(certificate,f.base.records.version(f.base.scope,certificate.id(),1).orElseThrow().materialFacts().certificateFingerprint()).value();
            var started=f.start();var callback=f.callback(started);
            f.service.complete(started.attemptId(),started.browserProof(),callback.callbackProof());
            var code=f.base.oauth.operations(f.base.scope,f.base.credentialId).getFirst();
            assertThat(code.key().tlsIdentity()).isEqualTo(expected);
            f.base.endpoint.success("controlled-code-access","controlled-code-refresh",300,Set.of("read"));
            f.tokens.dispatchAndRecord(f.base.scope, code.id(), code.id(), 1);f.tokens.publish(f.base.scope,code.id());
            var connection=f.base.oauth.connection(f.base.scope,f.base.connectionId,false).orElseThrow();
            assertThat(connection.authorizedTlsIdentity()).isEqualTo(expected);
            var revoked=f.service.revoke(f.user(),connection.id(),connection.versionNo(),true);
            f.base.endpoint.raw(200,"");
            f.tokens.dispatchAndRecord(f.base.scope, revoked.remoteOperationId(), revoked.remoteOperationId(), 1);f.tokens.publish(f.base.scope,revoked.remoteOperationId());
            var remote=f.base.oauth.operation(f.base.scope,revoked.remoteOperationId(),false).orElseThrow();
            assertThat(remote.key().tlsIdentity()).isEqualTo(expected);
            assertThat(remote.state()).isEqualTo(io.saasforge.credential.core.oauth.model.OAuthTokenOperation.State.PUBLISHED);
            assertThat(f.base.endpoint.lastRevocationToken()).isEqualTo("controlled-code-refresh");
            assertThat(f.base.endpoint.calls()).isEqualTo(2);assertThat(f.base.endpoint.tlsContext()).isNotNull();
        }
    }
    private static io.saasforge.credential.core.model.CredentialRecord bindCertificate(OAuthTestFixture f,CredentialMaterial.ClientCertificate material) {
        var certificate=f.management.create(f.user(),new CreateCredentialCommand(f.scope,"tls","Native TLS",material,null));
        var registration=f.oauth.registration(f.scope,f.credentialId,false).orElseThrow();
        var binding=new CredentialBinding(f.ids.incrementAndGet(),f.scope,certificate.id(),new CredentialConsumerRef("OAUTH_CLIENT_REGISTRATION",registration.id()),
                "OAUTH_TOKEN_TLS","https://issuer.example:443",CredentialAuthenticationScheme.TLS_CLIENT_CERTIFICATE,1,1,null,Set.of(),null,
                CredentialBinding.Status.ACTIVE,0,MetadataMaintenanceActor.from(f.user()),f.clock.instant(),null,null);
        f.bindings.insert(binding);
        var c=registration.configuration();
        var configured=new OAuthClientConfiguration(c.issuer(),c.clientId(),c.grantType(),c.clientAuthentication(),c.endpoints(),c.allowedScopes(),c.allowedAudiences(),
                new OAuthClientConfiguration.TokenPolicy(null,10,65536,binding.id(),false,true),c.authorizationPolicy());
        f.oauth.updateRegistration(new OAuthClientRegistration(registration.id(),registration.scope(),registration.credentialId(),configured,registration.policyGeneration(),registration.versionNo()+1,
                registration.createdBy(),registration.createdAt(),registration.updatedBy(),registration.updatedAt()),registration.versionNo());
        return certificate;
    }

}

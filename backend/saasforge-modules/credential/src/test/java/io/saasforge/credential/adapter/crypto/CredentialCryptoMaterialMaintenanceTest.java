package io.saasforge.credential.adapter.crypto;

import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.core.service.RotateCredentialCommand;
import io.saasforge.credential.testsupport.CredentialTestContexts;
import io.saasforge.credential.testsupport.MemoryCredentialRepository;
import io.saasforge.testsupport.ControlledHttpsIdentity;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import java.nio.file.Files;
import java.security.KeyStore;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CredentialCryptoMaterialMaintenanceTest {
    @Test void validatesAndRoundTripsNativeSigningWithoutRelaxingHttpOrOAuth() {
        var nativeAlgorithm = CredentialMaterial.SigningAlgorithm.valueOf("NATIVE_HMAC_SHA256");
        var validator = new TypedCredentialMaterialValidator(new CredentialTlsIdentityFactory(Clock.systemUTC()));
        var codec = new CredentialMaterialCodec(new JsonMapper());
        var nativeKey = new CredentialMaterial.SigningKey(nativeAlgorithm, Base64.getEncoder().encodeToString(new byte[16]));
        assertThat(validator.validate(nativeKey).signingAlgorithm()).isEqualTo(nativeAlgorithm);
        byte[] bytes = codec.encode(nativeKey);
        try {
            assertThat(codec.decode(nativeKey.kind(), bytes)).isEqualTo(nativeKey);
        } finally {
            java.util.Arrays.fill(bytes, (byte) 0);
        }
        for (String malformed : List.of("A", "%%==", "A===")) {
            assertThatThrownBy(() -> validator.validate(new CredentialMaterial.SigningKey(nativeAlgorithm, malformed)))
                    .hasMessage("CREDENTIAL_MATERIAL_INVALID");
        }
        assertThatThrownBy(() -> new CredentialMaterial.SigningKey(nativeAlgorithm, "a".repeat(128 * 1024 + 1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> validator.validate(new CredentialMaterial.SigningKey(
                CredentialMaterial.SigningAlgorithm.HMAC_SHA256, nativeKey.key()))).hasMessage("CREDENTIAL_MATERIAL_INVALID");
        assertThatThrownBy(() -> new CredentialMaterial.OAuth2Client(
                CredentialMaterial.ClientAuthentication.PRIVATE_KEY_JWT, null, nativeKey))
                .hasMessage("CREDENTIAL_CLIENT_MATERIAL_INVALID");
    }

    @Test void encryptsOnlyValidatedCertificateMaterialAndPinsItsActualExpiryAcrossCreateAndRotate() throws Exception {
        try(var identity=ControlledHttpsIdentity.create(List.of("client.test"))) {
            var clock=Clock.systemUTC(); var records=new MemoryCredentialRepository(); var ids=new AtomicLong(1000);
            var scope=new CredentialScope(10L,20L); var user=CredentialTestContexts.user(scope);
            var validator=new TypedCredentialMaterialValidator(new CredentialTlsIdentityFactory(clock));
            var service=new CredentialManagementService(records,new KeyringCredentialCipher(Map.of("v1",new byte[32]),"v1"),new CredentialMaterialCodec(new JsonMapper()),
                    MemoryCredentialRepository.directTransactions(),ids::incrementAndGet,clock,validator);
            String container=Base64.getEncoder().encodeToString(Files.readAllBytes(identity.keyStorePath()));
            var material=new CredentialMaterial.ClientCertificate(CredentialMaterial.CertificateFormat.PKCS12,container,null,ControlledHttpsIdentity.PASSWORD);
            var keys=KeyStore.getInstance("PKCS12");try(var input=Files.newInputStream(identity.keyStorePath())){keys.load(input,ControlledHttpsIdentity.PASSWORD.toCharArray());}
            var expiry=((java.security.cert.X509Certificate)keys.getCertificate("test")).getNotAfter().toInstant();
            var root=service.create(user,new CreateCredentialCommand(scope,"certificate","Client certificate",material,clock.instant().plus(10,ChronoUnit.DAYS)));
            assertThat(root.expiresAt()).isEqualTo(expiry);
            var version=records.versions(scope,root.id()).getFirst();
            assertThat(version.expiresAt()).isEqualTo(expiry);
            assertThat(version.materialFacts().expiresAt()).isEqualTo(expiry);
            assertThat(version.materialFacts().certificateFingerprint()).isEqualTo(io.saasforge.common.crypto.Sha256Digests.bytes(keys.getCertificate("test").getEncoded()));
            assertThat(records.version(scope,root.id(),1)).contains(version);
            assertThat(records.version(new CredentialScope(11L,20L),root.id(),1)).isEmpty();
            var invalid=new CredentialMaterial.ClientCertificate(CredentialMaterial.CertificateFormat.PKCS12,container,null,"wrong-password");
            assertThatThrownBy(()->service.rotate(user,new RotateCredentialCommand(scope,root.id(),0,invalid,null))).hasMessageContaining("CREDENTIAL_MATERIAL_INVALID");
            assertThat(records.find(scope,root.id()).orElseThrow().currentVersion()).isEqualTo(1);
            assertThat(records.find(scope,root.id()).orElseThrow().versionNo()).isZero();
            assertThatThrownBy(()->service.create(user,new CreateCredentialCommand(scope,"bad-key","Invalid signing key",new CredentialMaterial.SigningKey(CredentialMaterial.SigningAlgorithm.HMAC_SHA256,"c2hvcnQ="),null)))
                    .hasMessageContaining("CREDENTIAL_MATERIAL_INVALID");
            assertThat(records.findByCode(scope,"bad-key")).isEmpty();
        }
    }
}

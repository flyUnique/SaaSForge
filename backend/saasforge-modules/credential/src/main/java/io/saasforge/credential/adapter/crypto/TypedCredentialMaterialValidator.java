package io.saasforge.credential.adapter.crypto;

import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.CredentialMaterialValidationPort;
import io.saasforge.error.ErrorType;
import io.saasforge.credential.core.model.CredentialMaterialFacts;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;

/** Concrete material validation stays behind a mechanism port; no application or HTTP dependency. */
public final class TypedCredentialMaterialValidator implements CredentialMaterialValidationPort {
    private final CredentialTlsIdentityFactory certificates;
    public TypedCredentialMaterialValidator(CredentialTlsIdentityFactory certificates) { this.certificates = java.util.Objects.requireNonNull(certificates); }
    @Override public CredentialMaterialFacts validate(CredentialMaterial material) {
        try {
            Integer symmetricSigningKeyBytes = null;
            switch (material) {
                case CredentialMaterial.ClientCertificate certificate -> {
                    var identity = certificates.create(certificate);
                    return new CredentialMaterialFacts(material.kind(), identity.expiresAt(), null, null, identity.fingerprint());
                }
                case CredentialMaterial.SigningKey signing -> symmetricSigningKeyBytes = validateKey(signing);
                case CredentialMaterial.OAuth2Client client -> { if (client.privateKey() != null) CredentialPrivateKeys.parse(client.privateKey()); }
                case CredentialMaterial.UsernamePassword ignored -> { }
                case CredentialMaterial.BearerToken ignored -> { }
                case CredentialMaterial.ApiKey ignored -> { }
                case CredentialMaterial.AwsAccessKey ignored -> { }
                case CredentialMaterial.CloudAccessKey cloud -> {
                    return new CredentialMaterialFacts(material.kind(), cloud.expiresAt(), null, null, null, null, cloud.vendor());
                }
                case CredentialMaterial.RocketMqAcl ignored -> { }
                case CredentialMaterial.Aes256GcmKey ignored -> { }
            }
            var signing = material instanceof CredentialMaterial.SigningKey key ? key.algorithm()
                    : material instanceof CredentialMaterial.OAuth2Client client && client.privateKey() != null ? client.privateKey().algorithm() : null;
            var client = material instanceof CredentialMaterial.OAuth2Client oauth ? oauth.authentication() : null;
            return new CredentialMaterialFacts(material.kind(), material.expiresAt(), signing, client, null, symmetricSigningKeyBytes);
        } catch (RuntimeException rejected) { throw new CredentialException(ErrorType.BAD_REQUEST, "CREDENTIAL_MATERIAL_INVALID"); }
    }
    private static Integer validateKey(CredentialMaterial.SigningKey material) {
        if (material.algorithm().privateKey()) {
            CredentialPrivateKeys.parse(material);
            return null;
        }
        int minimum = material.algorithm() == CredentialMaterial.SigningAlgorithm.HMAC_SHA256 ? 32 : 1;
        byte[] encoded = material.key().getBytes(StandardCharsets.ISO_8859_1);
        byte[] key = new byte[(encoded.length + 3) / 4 * 3];
        try {
            int length = Base64.getDecoder().decode(encoded, key);
            if (length < minimum || length > io.saasforge.credential.core.model.CredentialValues.MAX_MATERIAL_BYTES) {
                throw new IllegalArgumentException();
            }
            return length;
        } finally {
            Arrays.fill(encoded, (byte) 0);
            Arrays.fill(key, (byte) 0);
        }
    }
}

package io.saasforge.credential.adapter.crypto;

import io.saasforge.credential.core.model.CredentialKind;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialValues;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.error.ErrorType;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

import java.util.Objects;

/** The JSON boundary is inside encryption; callers receive typed materials rather than an unvalidated Map. */
public final class CredentialMaterialCodec implements io.saasforge.credential.port.CredentialMaterialCodec {
    private final ObjectMapper mapper;

    public CredentialMaterialCodec(ObjectMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
    }

    @Override
    public byte[] encode(CredentialMaterial material) {
        Objects.requireNonNull(material, "material");
        try {
            byte[] bytes = mapper.writeValueAsBytes(material);
            if (bytes.length > CredentialValues.MAX_MATERIAL_BYTES) {
                java.util.Arrays.fill(bytes, (byte) 0);
                throw new IllegalArgumentException("size");
            }
            return bytes;
        } catch (Exception ex) {
            throw new CredentialException(ErrorType.BAD_REQUEST, "CREDENTIAL_MATERIAL_INVALID");
        }
    }

    @Override
    public CredentialMaterial decode(CredentialKind kind, byte[] bytes) {
        Objects.requireNonNull(kind, "kind");
        if (bytes == null || bytes.length == 0 || bytes.length > CredentialValues.MAX_MATERIAL_BYTES) {
            throw new CredentialException(ErrorType.BAD_REQUEST, "CREDENTIAL_MATERIAL_INVALID");
        }
        Class<? extends CredentialMaterial> type = switch (kind) {
            case USERNAME_PASSWORD -> CredentialMaterial.UsernamePassword.class;
            case BEARER_TOKEN -> CredentialMaterial.BearerToken.class;
            case API_KEY -> CredentialMaterial.ApiKey.class;
            case OAUTH2_CLIENT -> CredentialMaterial.OAuth2Client.class;
            case CLIENT_CERTIFICATE -> CredentialMaterial.ClientCertificate.class;
            case SIGNING_KEY -> CredentialMaterial.SigningKey.class;
            case AES_256_GCM_KEY -> CredentialMaterial.Aes256GcmKey.class;
            case AWS_ACCESS_KEY -> CredentialMaterial.AwsAccessKey.class;
            case CLOUD_ACCESS_KEY -> CredentialMaterial.CloudAccessKey.class;
            case ROCKETMQ_ACL -> CredentialMaterial.RocketMqAcl.class;
        };
        try {
            return switch (kind) {
                case AES_256_GCM_KEY, AWS_ACCESS_KEY, CLOUD_ACCESS_KEY, ROCKETMQ_ACL -> mapper.readerFor(type)
                        .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).readValue(bytes);
                default -> mapper.readValue(bytes, type);
            };
        } catch (Exception ex) {
            throw new CredentialException(ErrorType.BAD_REQUEST, "CREDENTIAL_MATERIAL_INVALID");
        }
    }
}

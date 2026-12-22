package io.saasforge.credential.core.service;

import io.saasforge.credential.core.model.CredentialAction;
import io.saasforge.credential.core.model.CredentialActionType;
import io.saasforge.credential.core.model.CredentialKind;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialMaterialFacts;
import io.saasforge.credential.core.model.CredentialPurpose;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.model.CredentialSecret;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.model.CredentialVersion;
import io.saasforge.credential.port.CredentialCipherPort;
import io.saasforge.credential.port.CredentialMaterialCodec;
import io.saasforge.credential.port.CredentialMaterialValidationPort;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;

import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;
import java.util.function.Supplier;

/** Assembles and seals record facts for a caller that already owns creation authority. */
public final class CredentialRecordPreparation {
    private final CredentialCipherPort cipher;
    private final CredentialMaterialCodec codec;
    private final CredentialMaterialValidationPort validation;
    private final Supplier<Long> ids;

    public CredentialRecordPreparation(CredentialCipherPort cipher, CredentialMaterialCodec codec,
            CredentialMaterialValidationPort validation, Supplier<Long> ids) {
        this.cipher = Objects.requireNonNull(cipher);
        this.codec = Objects.requireNonNull(codec);
        this.validation = Objects.requireNonNull(validation);
        this.ids = Objects.requireNonNull(ids);
    }

    public CredentialMaterialFacts validateCreation(CreateCredentialCommand command) {
        if (command.scope().ownerScope() != MetadataScope.TENANT && command.material().kind() == CredentialKind.OAUTH2_CLIENT) {
            throw new CredentialException(ErrorType.BAD_REQUEST, "CREDENTIAL_OAUTH_TENANT_REQUIRED");
        }
        return validation.validate(command.material());
    }

    public Prepared prepare(CreateCredentialCommand command, MetadataMaintenanceActor actor, long currentVersion,
            CredentialActionType actionType, CredentialMaterialFacts materialFacts, Instant now) {
        var record = new CredentialRecord(ids.get(), command.scope(), command.code(), command.name(),
                command.material().kind(), CredentialStatus.ACTIVE, currentVersion, 1, 0,
                expiry(command.expiresAt(), materialFacts.expiresAt(), now), actor, now, actor, now, materialFacts.cloudVendor());
        var version = new CredentialVersion(ids.get(), record.scope(), record.id(), currentVersion, record.kind(),
                record.expiresAt(), actor, now, materialFacts);
        var secret = seal(record, version, command.material());
        var action = new CredentialAction(ids.get(), record.scope(), record.id(), actionType, null, currentVersion, actor, now);
        return new Prepared(record, version, secret, action);
    }

    CredentialSecret seal(CredentialRecord record, CredentialVersion version, CredentialMaterial material) {
        byte[] bytes = codec.encode(material);
        try {
            var envelope = cipher.encrypt(record.scope(), record.id(), record.currentVersion(), record.kind().name(),
                    CredentialPurpose.LONG_TERM, bytes);
            return new CredentialSecret(ids.get(), record.scope(), record.id(), version.id(), record.currentVersion(),
                    envelope, 0, null);
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    static Instant expiry(Instant requested, Instant materialExpiry, Instant now) {
        Instant value = requested == null ? materialExpiry : materialExpiry == null || requested.isBefore(materialExpiry)
                ? requested : materialExpiry;
        if (value != null && !value.isAfter(now)) {
            throw new CredentialException(ErrorType.BAD_REQUEST, "CREDENTIAL_EXPIRY_INVALID");
        }
        return value;
    }

    public record Prepared(CredentialRecord record, CredentialVersion version, CredentialSecret secret,
            CredentialAction action) { }
}

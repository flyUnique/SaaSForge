package io.saasforge.credential.adapter.persistence.mybatis.credential;

import io.saasforge.credential.core.model.CredentialAction;
import io.saasforge.credential.core.model.CredentialActionType;
import io.saasforge.credential.core.model.CredentialKind;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialMaterialFacts;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialSecret;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.model.CredentialVersion;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.crypto.EncryptedCredential;

final class CredentialEntities {
    private CredentialEntities() {
    }

    static CredentialRecordEntity entity(CredentialRecord value) {
        var row = new CredentialRecordEntity();
        row.setId(value.id()); row.setOwnerScope(value.scope().ownerScope().name());
        row.setAppId(value.scope().appId()); row.setTenantId(value.scope().tenantId());
        row.setCode(value.code()); row.setName(value.name()); row.setKind(value.kind().name());
        row.setStatus(value.status().name()); row.setCurrentVersion(value.currentVersion());
        row.setPolicyGeneration(value.policyGeneration()); row.setVersionNo(value.versionNo()); row.setExpiresAt(value.expiresAt());
        row.setCreatedByType(value.createdBy().type().name()); row.setCreatedById(value.createdBy().id());
        row.setCreatedExecutionReference(value.createdBy().executionReference()); row.setCreatedAt(value.createdAt());
        row.setUpdatedByType(value.updatedBy().type().name()); row.setUpdatedById(value.updatedBy().id());
        row.setUpdatedExecutionReference(value.updatedBy().executionReference()); row.setUpdatedAt(value.updatedAt());
        return row;
    }

    static CredentialRecord domain(CredentialRecordEntity row) {
        return new CredentialRecord(row.getId(), new CredentialScope(MetadataScope.valueOf(row.getOwnerScope()), row.getAppId(), row.getTenantId()),
                row.getCode(), row.getName(), CredentialKind.valueOf(row.getKind()), CredentialStatus.valueOf(row.getStatus()),
                row.getCurrentVersion(), row.getPolicyGeneration(), row.getVersionNo(), row.getExpiresAt(),
                actor(row.getCreatedByType(), row.getCreatedById(), row.getCreatedExecutionReference()), row.getCreatedAt(),
                actor(row.getUpdatedByType(), row.getUpdatedById(), row.getUpdatedExecutionReference()), row.getUpdatedAt(), cloudVendor(row.getCloudVendor()));
    }

    static CredentialVersionEntity entity(CredentialVersion value) {
        var row = new CredentialVersionEntity();
        row.setId(value.id()); row.setOwnerScope(value.scope().ownerScope().name());
        row.setAppId(value.scope().appId()); row.setTenantId(value.scope().tenantId());
        row.setCredentialId(value.credentialId()); row.setMaterialVersion(value.materialVersion());
        row.setKind(value.kind().name()); row.setExpiresAt(value.expiresAt());
        row.setMaterialExpiresAt(value.materialFacts().expiresAt()); row.setCertificateFingerprint(value.materialFacts().certificateFingerprint());
        row.setSigningAlgorithm(value.materialFacts().signingAlgorithm() == null ? null : value.materialFacts().signingAlgorithm().name());
        row.setClientAuthentication(value.materialFacts().clientAuthentication() == null ? null : value.materialFacts().clientAuthentication().name());
        row.setCloudVendor(value.materialFacts().cloudVendor() == null ? null : value.materialFacts().cloudVendor().name());
        row.setActorType(value.actor().type().name()); row.setActorId(value.actor().id());
        row.setExecutionReference(value.actor().executionReference()); row.setCreatedAt(value.createdAt());
        return row;
    }

    static CredentialVersion domain(CredentialVersionEntity row) {
        return new CredentialVersion(row.getId(), new CredentialScope(MetadataScope.valueOf(row.getOwnerScope()), row.getAppId(), row.getTenantId()),
                row.getCredentialId(), row.getMaterialVersion(), CredentialKind.valueOf(row.getKind()), row.getExpiresAt(),
                actor(row.getActorType(), row.getActorId(), row.getExecutionReference()), row.getCreatedAt(),
                new CredentialMaterialFacts(CredentialKind.valueOf(row.getKind()), row.getMaterialExpiresAt(),
                    row.getSigningAlgorithm() == null ? null : CredentialMaterial.SigningAlgorithm.valueOf(row.getSigningAlgorithm()),
                    row.getClientAuthentication() == null ? null : CredentialMaterial.ClientAuthentication.valueOf(row.getClientAuthentication()), row.getCertificateFingerprint(),
                    row.getSymmetricSigningKeyBytes(), cloudVendor(row.getCloudVendor())));
    }

    private static CredentialMaterial.CloudVendor cloudVendor(String value) {
        return value == null ? null : CredentialMaterial.CloudVendor.valueOf(value);
    }

    static CredentialSecretEntity entity(CredentialSecret value, CredentialAction action) {
        var row = new CredentialSecretEntity();
        row.setId(value.id()); row.setOwnerScope(value.scope().ownerScope().name());
        row.setAppId(value.scope().appId()); row.setTenantId(value.scope().tenantId());
        row.setCredentialId(value.credentialId()); row.setVersionId(value.versionId());
        row.setMaterialVersion(value.materialVersion()); row.setCiphertext(value.envelope().ciphertext());
        row.setNonce(value.envelope().nonce()); row.setKeyVersion(value.envelope().keyVersion());
        row.setWrapVersion(value.wrapVersion()); row.setMaterialState("AVAILABLE"); row.setDestroyAfter(value.destroyAfter());
        row.setWriteExecutionReference("credential-action:" + action.id());
        row.setCreatedAt(action.occurredAt()); row.setUpdatedAt(action.occurredAt());
        return row;
    }

    static CredentialSecret domain(CredentialSecretEntity row) {
        return new CredentialSecret(row.getId(), new CredentialScope(MetadataScope.valueOf(row.getOwnerScope()), row.getAppId(), row.getTenantId()),
                row.getCredentialId(), row.getVersionId(), row.getMaterialVersion(),
                new EncryptedCredential(row.getCiphertext(), row.getNonce(), row.getKeyVersion()), row.getWrapVersion(),
                row.getDestroyAfter());
    }

    static CredentialActionEntity entity(CredentialAction value) {
        var row = new CredentialActionEntity();
        row.setId(value.id()); row.setOwnerScope(value.scope().ownerScope().name());
        row.setAppId(value.scope().appId()); row.setTenantId(value.scope().tenantId());
        row.setCredentialId(value.credentialId()); row.setActionType(value.type().name());
        row.setFromMaterialVersion(value.fromMaterialVersion()); row.setToMaterialVersion(value.toMaterialVersion());
        row.setActorType(value.actor().type().name()); row.setActorId(value.actor().id());
        row.setExecutionReference(value.actor().executionReference()); row.setOccurredAt(value.occurredAt());
        return row;
    }

    static CredentialAction domain(CredentialActionEntity row) {
        return new CredentialAction(row.getId(), new CredentialScope(MetadataScope.valueOf(row.getOwnerScope()), row.getAppId(), row.getTenantId()),
                row.getCredentialId(), CredentialActionType.valueOf(row.getActionType()), row.getFromMaterialVersion(),
                row.getToMaterialVersion(), actor(row.getActorType(), row.getActorId(), row.getExecutionReference()), row.getOccurredAt());
    }

    private static MetadataMaintenanceActor actor(String type, Long id, String executionReference) {
        return new MetadataMaintenanceActor(PrincipalType.valueOf(type), id, executionReference);
    }
}

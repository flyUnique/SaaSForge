package io.saasforge.externalautomation.adapter.persistence.mybatis;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.externalautomation.core.ExternalAccountOwner;
import io.saasforge.externalautomation.core.ExternalAuthMode;
import io.saasforge.externalautomation.core.ExternalAuthChallenge;
import io.saasforge.externalautomation.core.ExternalAuthChallengeStatus;
import io.saasforge.externalautomation.core.ExternalSiteAccount;
import io.saasforge.externalautomation.core.ExternalSiteAccountStatus;

import java.util.Objects;

public final class ExternalAutomationEntityConverter {
    public ExternalAutomationEntityConverter(ObjectMapper objectMapper) { Objects.requireNonNull(objectMapper, "objectMapper must not be null"); }
    public ExternalSiteAccountEntity toEntity(ExternalSiteAccount account) {
        ExternalSiteAccountEntity entity = new ExternalSiteAccountEntity();
        entity.setAppId(account.appId()); entity.setId(account.accountId()); entity.setTenantId(account.tenantId()); entity.setOwnerType(account.owner().ownerType()); entity.setOwnerId(account.owner().ownerId());
        entity.setSiteCode(account.siteCode()); entity.setAccountAlias(account.accountAlias()); entity.setAccountDisplayMask(account.accountDisplayMask()); entity.setLoginIdFingerprint(account.loginIdFingerprint());
        entity.setAuthMode(account.authMode().name()); entity.setSiteProfilePayload(account.siteProfilePayload()); entity.setCredentialId(account.credentialAssociation().credentialId()); entity.setCredentialBindingId(account.credentialAssociation().bindingId()); entity.setCredentialBindingGeneration(account.credentialAssociation().bindingGeneration());
        var verified=account.credentialAssociation().verifiedIdentity(); entity.setVerifiedCredentialId(verified==null?null:verified.credentialId());entity.setVerifiedMaterialVersion(verified==null?null:verified.materialVersion());entity.setVerifiedBindingGeneration(verified==null?null:verified.accountBindingGeneration()); entity.setStatus(account.status().name()); entity.setVersionNo(account.versionNo()); entity.setCreatedAt(account.createdAt()); entity.setUpdatedAt(account.updatedAt());
        entity.setCreatedByType(account.createdByType()); entity.setCreatedById(account.createdById());
        entity.setUpdatedByType(account.updatedByType()); entity.setUpdatedById(account.updatedById());
        entity.setUpdatedExecutionReference(account.updatedExecutionReference());
        return entity;
    }
    public ExternalSiteAccount toDomain(ExternalSiteAccountEntity entity) {
        return new ExternalSiteAccount(entity.getAppId(), entity.getTenantId(), entity.getId(), new ExternalAccountOwner(entity.getOwnerType(), entity.getOwnerId()), entity.getSiteCode(), entity.getAccountAlias(), entity.getAccountDisplayMask(), entity.getLoginIdFingerprint(), ExternalAuthMode.valueOf(entity.getAuthMode()), entity.getSiteProfilePayload(), new io.saasforge.externalautomation.core.ExternalCredentialAssociation(entity.getCredentialId(),entity.getCredentialBindingId(),entity.getCredentialBindingGeneration(),
                entity.getVerifiedCredentialId()==null?null:new io.saasforge.externalautomation.core.CredentialIdentity(entity.getVerifiedCredentialId(),entity.getVerifiedMaterialVersion(),entity.getVerifiedBindingGeneration())), ExternalSiteAccountStatus.valueOf(entity.getStatus()), entity.getVersionNo(), entity.getCreatedAt(), entity.getUpdatedAt(), entity.getCreatedByType(), entity.getCreatedById(), entity.getUpdatedByType(), entity.getUpdatedById(), entity.getUpdatedExecutionReference());
    }

    public ExternalAuthChallengeEntity toEntity(ExternalAuthChallenge challenge) {
        ExternalAuthChallengeEntity entity = new ExternalAuthChallengeEntity();
        entity.setSourceAppId(challenge.sourceAppId()); entity.setChallengeId(challenge.challengeId()); entity.setTenantId(challenge.tenantId()); entity.setOwnerType(challenge.owner().ownerType()); entity.setOwnerId(challenge.owner().ownerId());
        entity.setExternalSiteAccountId(challenge.externalSiteAccountId()); entity.setJobId(challenge.jobId()); entity.setCredentialId(challenge.credentialIdentity()==null?null:challenge.credentialIdentity().credentialId());entity.setMaterialVersion(challenge.credentialIdentity()==null?null:challenge.credentialIdentity().materialVersion());entity.setAccountBindingGeneration(challenge.credentialIdentity()==null?null:challenge.credentialIdentity().accountBindingGeneration()); entity.setBizType(challenge.bizType()); entity.setBizId(challenge.bizId());
        entity.setChallengeType(challenge.type().name()); entity.setStatus(challenge.status().name()); entity.setExpiresAt(challenge.expiresAt());
        entity.setCheckpointCiphertext(challenge.checkpointCiphertext()); entity.setCheckpointKeyVersion(challenge.checkpointKeyVersion()); entity.setResponseCiphertext(challenge.responseCiphertext()); entity.setResponseKeyVersion(challenge.responseKeyVersion());
        entity.setAttemptCount(challenge.attemptCount()); entity.setAnsweredBy(challenge.answeredBy()); entity.setAnsweredByType(challenge.answeredByType()); entity.setVersionNo(challenge.versionNo());
        entity.setCreatedAt(challenge.createdAt()); entity.setUpdatedAt(challenge.updatedAt());
        return entity;
    }

    public ExternalAuthChallenge toDomain(ExternalAuthChallengeEntity entity) {
        return new ExternalAuthChallenge(entity.getSourceAppId(), entity.getTenantId(), entity.getChallengeId(), new ExternalAccountOwner(entity.getOwnerType(), entity.getOwnerId()), entity.getExternalSiteAccountId(),
                entity.getJobId(), entity.getCredentialId()==null?null:new io.saasforge.externalautomation.core.CredentialIdentity(entity.getCredentialId(),entity.getMaterialVersion(),entity.getAccountBindingGeneration()), entity.getBizType(), entity.getBizId(), io.saasforge.externalautomation.core.ExternalAuthChallengeType.valueOf(entity.getChallengeType()),
                ExternalAuthChallengeStatus.valueOf(entity.getStatus()), entity.getExpiresAt(), entity.getCheckpointCiphertext(), entity.getCheckpointKeyVersion(), entity.getResponseCiphertext(), entity.getResponseKeyVersion(),
                entity.getAttemptCount(), entity.getAnsweredBy(), entity.getAnsweredByType(), entity.getVersionNo(), entity.getCreatedAt(), entity.getUpdatedAt());
    }
}

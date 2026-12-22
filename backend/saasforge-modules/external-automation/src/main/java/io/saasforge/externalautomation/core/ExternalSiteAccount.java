package io.saasforge.externalautomation.core;

import io.saasforge.security.SecurityActor;
import java.time.Instant;
import java.util.Objects;

/** Site/ownership metadata and association facts; long-term credential material is owned by the credential capability. */
public record ExternalSiteAccount(Long appId,Long tenantId,Long accountId,ExternalAccountOwner owner,String siteCode,
        String accountAlias,String accountDisplayMask,String loginIdFingerprint,ExternalAuthMode authMode,String siteProfilePayload,
        ExternalCredentialAssociation credentialAssociation,ExternalSiteAccountStatus status,long versionNo,Instant createdAt,Instant updatedAt,
        String createdByType,Long createdById,String updatedByType,Long updatedById,String updatedExecutionReference) {
    public ExternalSiteAccount {
        io.saasforge.security.ExecutionScope.APP.validate(tenantId,appId);
        if(accountId==null || accountId<=0 || versionNo<0)throw new IllegalArgumentException("EXTERNAL_ACCOUNT_IDENTITY_INVALID");
        Objects.requireNonNull(owner);text(siteCode);text(accountAlias);text(accountDisplayMask);text(loginIdFingerprint);Objects.requireNonNull(authMode);text(siteProfilePayload);
        Objects.requireNonNull(credentialAssociation);Objects.requireNonNull(status);Objects.requireNonNull(createdAt);Objects.requireNonNull(updatedAt);
        if(!"SYS_USER".equals(createdByType) || createdById==null || createdById<=0)throw new IllegalArgumentException("external account creation requires a registered system user");
        if(!java.util.Set.of("SYS_USER","SYSTEM").contains(updatedByType) || updatedById!=null && updatedById<=0
                || updatedById==null && (!"SYSTEM".equals(updatedByType) || updatedExecutionReference==null || updatedExecutionReference.isBlank()))throw new IllegalArgumentException("external account update requires its actor and execution source");
    }
    public static ExternalSiteAccount create(Long appId,Long tenantId,Long id,ExternalAccountOwner owner,String site,String alias,
            String mask,String fingerprint,ExternalAuthMode authMode,String profile,SecurityActor actor,String source,Instant now) {
        return new ExternalSiteAccount(appId,tenantId,id,owner,site,alias,mask,fingerprint,authMode,profile,ExternalCredentialAssociation.unbound(),
                ExternalSiteAccountStatus.ACTIVE,0,now,now,actor.actorType().name(),actor.actorId(),actor.actorType().name(),actor.actorId(),source);
    }
    public ExternalSiteAccount associate(ExternalCredentialAssociation association,SecurityActor actor,String source,Instant now) {
        if(association.bindingGeneration()!=Math.addExact(credentialAssociation.bindingGeneration(),1) || association.verifiedIdentity()!=null)throw new IllegalArgumentException("EXTERNAL_ACCOUNT_BINDING_GENERATION_INVALID");
        return changed(accountAlias,siteProfilePayload,association,ExternalSiteAccountStatus.ACTIVE,actor,source,now);
    }
    public ExternalSiteAccount markVerified(CredentialIdentity asserted,CredentialIdentity current,SecurityActor actor,String source,Instant now) {
        return changed(accountAlias,siteProfilePayload,credentialAssociation.verify(asserted,current),ExternalSiteAccountStatus.ACTIVE,actor,source,now);
    }
    public ExternalSiteAccount markReauthRequired(SecurityActor actor,String source,Instant now) {
        return changed(accountAlias,siteProfilePayload,new ExternalCredentialAssociation(credentialAssociation.credentialId(),credentialAssociation.bindingId(),credentialAssociation.bindingGeneration(),null),ExternalSiteAccountStatus.REAUTH_REQUIRED,actor,source,now);
    }
    public ExternalSiteAccount revoke(SecurityActor actor,String source,Instant now) {return changed(accountAlias,siteProfilePayload,credentialAssociation,ExternalSiteAccountStatus.REVOKED,actor,source,now);}
    public ExternalSiteAccount activate(SecurityActor actor,String source,Instant now) {return changed(accountAlias,siteProfilePayload,credentialAssociation,ExternalSiteAccountStatus.ACTIVE,actor,source,now);}
    public ExternalSiteAccount updateMetadata(String alias,String profile,SecurityActor actor,String source,Instant now) {return changed(alias,profile,credentialAssociation,status,actor,source,now);}
    public ExternalSiteAccount requireActive() {if(status!=ExternalSiteAccountStatus.ACTIVE)throw new IllegalStateException("external site account is not active");return this;}
    private ExternalSiteAccount changed(String alias,String profile,ExternalCredentialAssociation association,ExternalSiteAccountStatus next,SecurityActor actor,String source,Instant now) {
        return new ExternalSiteAccount(appId,tenantId,accountId,owner,siteCode,alias,accountDisplayMask,loginIdFingerprint,authMode,profile,association,next,
                Math.addExact(versionNo,1),createdAt,now,createdByType,createdById,actor.actorType().name(),actor.actorId(),source);
    }
    private static void text(String value) {if(value==null || value.isBlank())throw new IllegalArgumentException("external site account value must not be blank");}
    @Override public String toString() {return "ExternalSiteAccount[id="+accountId+",scope="+appId+":"+tenantId+",status="+status+",siteProfile=REDACTED]";}
}

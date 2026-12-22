package io.saasforge.externalautomation.application;

import io.saasforge.externalautomation.core.CredentialIdentity;
import io.saasforge.externalautomation.core.ExternalAccountOwner;
import io.saasforge.externalautomation.core.ExternalAuthMode;
import io.saasforge.externalautomation.core.ExternalSiteAccount;
import io.saasforge.externalautomation.core.ExternalSiteAccountStatus;
import java.time.Instant;
import java.util.Map;

public record ExternalSiteAccountView(Long accountId,ExternalAccountOwner owner,String siteCode,String accountAlias,String accountDisplayMask,
        ExternalAuthMode authMode,Map<String,Object> siteProfile,ExternalSiteAccountStatus status,Long credentialId,Long credentialBindingId,
        long accountBindingGeneration,CredentialIdentity currentCredentialIdentity,CredentialIdentity verifiedCredentialIdentity,boolean currentIdentityVerified,
        long versionNo,Instant createdAt,Instant updatedAt) {
    public ExternalSiteAccountView {siteProfile=JsonPayloadMaps.copyObject(siteProfile,"siteProfile");}
    public static ExternalSiteAccountView from(ExternalSiteAccount account,Map<String,Object> siteProfile,CredentialIdentity current) {
        var association=account.credentialAssociation();
        return new ExternalSiteAccountView(account.accountId(),account.owner(),account.siteCode(),account.accountAlias(),account.accountDisplayMask(),account.authMode(),siteProfile,
                account.status(),association.credentialId(),association.bindingId(),association.bindingGeneration(),current,association.verifiedIdentity(),association.isVerifiedFor(current),account.versionNo(),account.createdAt(),account.updatedAt());
    }
}

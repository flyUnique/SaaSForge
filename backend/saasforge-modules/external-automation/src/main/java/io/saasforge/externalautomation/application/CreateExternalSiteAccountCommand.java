package io.saasforge.externalautomation.application;

import io.saasforge.externalautomation.core.ExternalAccountOwner;
import io.saasforge.externalautomation.core.ExternalAuthMode;
import io.saasforge.security.SecurityContext;
import java.util.Map;
import java.util.Objects;

public record CreateExternalSiteAccountCommand(SecurityContext context,ExternalAccountOwner owner,String siteCode,
        String accountAlias,String loginId,ExternalAuthMode authMode,Long credentialId,Long oauthConnectionId,Map<String,Object> siteProfile) {
    public CreateExternalSiteAccountCommand {
        Objects.requireNonNull(context);Objects.requireNonNull(owner);Objects.requireNonNull(authMode);
        if(siteCode==null || siteCode.isBlank() || accountAlias==null || accountAlias.isBlank() || loginId==null || loginId.isBlank()
                || credentialId==null || credentialId<=0 || oauthConnectionId!=null && oauthConnectionId<=0)throw new IllegalArgumentException("EXTERNAL_ACCOUNT_CONFIGURATION_INVALID");
        siteProfile=JsonPayloadMaps.copyObject(siteProfile,"siteProfile");
    }
}

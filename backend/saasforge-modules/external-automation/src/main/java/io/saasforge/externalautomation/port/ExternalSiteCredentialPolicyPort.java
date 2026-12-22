package io.saasforge.externalautomation.port;

import io.saasforge.externalautomation.core.ExternalAuthMode;
import java.net.URI;

/** Explicit App registration supplied by the owning application; siteCode alone is never a network authorization. */
public interface ExternalSiteCredentialPolicyPort {
    record Policy(String siteCode,URI target,ExternalAuthMode mode,java.util.Set<String> scopes,String audience) {
        public Policy(String siteCode,URI target,ExternalAuthMode mode) {this(siteCode,target,mode,java.util.Set.of(),null);}
        public Policy {scopes=java.util.Set.copyOf(scopes);if(siteCode==null || siteCode.isBlank() || mode==null)throw new IllegalArgumentException("EXTERNAL_SITE_POLICY_INVALID");io.saasforge.common.http.HttpsOrigins.canonical(target);}
    }
    Policy require(Long appId,String siteCode,ExternalAuthMode mode);
}

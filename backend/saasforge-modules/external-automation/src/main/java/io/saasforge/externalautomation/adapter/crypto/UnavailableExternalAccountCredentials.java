package io.saasforge.externalautomation.adapter.crypto;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.externalautomation.core.CredentialIdentity;
import io.saasforge.externalautomation.core.ExternalCredentialAssociation;
import io.saasforge.externalautomation.core.ExternalSiteAccount;
import io.saasforge.externalautomation.port.ExternalAccountCredentialPort;
import io.saasforge.security.SecurityContext;

/** Mechanism remains assembled; an application must register the credential/resource authorization bridge. */
public final class UnavailableExternalAccountCredentials implements ExternalAccountCredentialPort {
    private static IllegalStateException unavailable() {return new IllegalStateException("EXTERNAL_CREDENTIAL_PROVIDER_UNAVAILABLE");}
    @Override public ExternalSiteAccount lockAccount(Long appId,Long tenantId,Long id,Long next){throw unavailable();}
    @Override public ExternalSiteAccount lockAccountAfterJob(AsyncJob job,Long accountId){throw unavailable();}
    @Override public void requireCurrentExecution(AsyncJob job){throw unavailable();}
    @Override public CredentialIdentity current(ExternalSiteAccount account){throw unavailable();}
    @Override public void requireUsable(ExternalSiteAccount account){throw unavailable();}
    @Override public ExternalSiteAccount createAccount(SecurityContext context,ExternalSiteAccount draft,Long id,Long connection){throw unavailable();}
    @Override public ExternalCredentialAssociation bind(SecurityContext context,ExternalSiteAccount account,Long id,Long connection){throw unavailable();}
    @Override public void unbind(SecurityContext context,ExternalSiteAccount account){throw unavailable();}
    @Override public MaterialLease openForJob(AsyncJob job,ExternalSiteAccount account,CredentialIdentity expected){throw unavailable();}
}

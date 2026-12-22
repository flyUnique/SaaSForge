package io.saasforge.externalautomation.port;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.externalautomation.core.CredentialIdentity;
import io.saasforge.externalautomation.core.ExternalCredentialAssociation;
import io.saasforge.externalautomation.core.ExternalSiteAccount;
import io.saasforge.security.SecurityContext;
import java.time.Instant;

/** App integration owns cross-capability authorization/lock order; this module never queries credential tables or decrypts long-term material. */
public interface ExternalAccountCredentialPort {
    /** Inside the application transaction: credential roots ascending, bindings ascending, then actual account row. */
    ExternalSiteAccount lockAccount(Long appId,Long tenantId,Long accountId,Long nextCredentialId);
    /** Result/challenge mutation order: persisted job first, then credential roots/bindings, account and challenge. */
    ExternalSiteAccount lockAccountAfterJob(AsyncJob job,Long accountId);
    void requireCurrentExecution(AsyncJob job);
    CredentialIdentity current(ExternalSiteAccount account);
    void requireUsable(ExternalSiteAccount account);
    /** Atomically creates the new account with its actual nonnull binding reference. */
    ExternalSiteAccount createAccount(SecurityContext context,ExternalSiteAccount draft,Long credentialId,Long oauthConnectionId);
    ExternalCredentialAssociation bind(SecurityContext context,ExternalSiteAccount account,Long credentialId,Long oauthConnectionId);
    void unbind(SecurityContext context,ExternalSiteAccount account);
    MaterialLease openForJob(AsyncJob job,ExternalSiteAccount account,CredentialIdentity expected);
    interface MaterialLease extends AutoCloseable {
        CredentialIdentity identity();
        String credentialJson();
        Instant deadline();
        void admit();
        @Override void close();
    }
}

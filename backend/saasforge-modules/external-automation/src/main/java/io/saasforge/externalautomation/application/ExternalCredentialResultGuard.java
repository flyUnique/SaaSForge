package io.saasforge.externalautomation.application;

import io.saasforge.error.ApplicationException;
import io.saasforge.externalautomation.core.ExternalSiteAccount;
import io.saasforge.externalautomation.core.ExternalSiteAccountStatus;
import io.saasforge.externalautomation.port.ExternalAccountCredentialPort;

/** A returned fact never reauthorizes a consumer whose current credential was disabled or unbound. */
public final class ExternalCredentialResultGuard {
    private ExternalCredentialResultGuard() { }
    public static String unavailableReason(ExternalAccountCredentialPort credentials, ExternalSiteAccount account) {
        if (account.status() == ExternalSiteAccountStatus.REVOKED) return "EXTERNAL_ACCOUNT_REVOKED";
        if (account.status() != ExternalSiteAccountStatus.ACTIVE) return "EXTERNAL_ACCOUNT_NOT_ACTIVE";
        try { credentials.requireUsable(account); return null; }
        catch (ApplicationException denied) { return "EXTERNAL_CREDENTIAL_UNAVAILABLE"; }
    }
}

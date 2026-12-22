package io.saasforge.externalautomation.port;

/** In-memory credential material plus public lease bindings. Never log the secret fields. */
public record ExternalAutomationCredentialLease(
        Long sourceAppId,
        Long tenantId,
        String jobId,
        String accountId,
        io.saasforge.externalautomation.core.CredentialIdentity credentialIdentity,
        String credentialJson,
        String checkpoint,
        String mfaCode,
        long expiresAtEpochSecond,
        String nonce
) {
    public ExternalAutomationCredentialLease {
        io.saasforge.security.ExecutionScope.APP.validate(tenantId, sourceAppId);
        io.saasforge.common.json.LongValueContract.positiveString(jobId, "jobId");
        io.saasforge.common.json.LongValueContract.positiveString(accountId, "accountId");
        if (credentialIdentity == null || expiresAtEpochSecond <= 0 || nonce == null || nonce.length() < 16 || nonce.length() > 128) {
            throw new IllegalArgumentException("credential lease requires positive version/expiry and a bounded nonce");
        }
        if (credentialJson == null || credentialJson.length() < 2 || credentialJson.length() > 131072
                || (checkpoint != null && checkpoint.length() > 65536) || (mfaCode != null && mfaCode.length() > 64)) {
            throw new IllegalArgumentException("credential lease secret material is invalid");
        }
    }

    @Override
    public String toString() {
        return "ExternalAutomationCredentialLease[sourceAppId=" + sourceAppId + ", tenantId=" + tenantId
                + ", jobId=" + jobId + ", accountId=" + accountId
                + ", credentialIdentity=" + credentialIdentity + ", expiresAtEpochSecond=" + expiresAtEpochSecond + "]";
    }
}

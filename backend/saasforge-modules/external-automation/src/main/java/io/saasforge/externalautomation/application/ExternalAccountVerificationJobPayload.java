package io.saasforge.externalautomation.application;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.common.json.LongValueContract;

import java.util.Map;
import java.util.Set;

/** The current verification payload binds one registered account and the exact credential version. */
public record ExternalAccountVerificationJobPayload(Long accountId, io.saasforge.externalautomation.core.CredentialIdentity identity) {

    private static final Set<String> FIELDS = Set.of("acceptanceVersion", "externalSiteAccountId", "credentialId", "materialVersion", "accountBindingGeneration");
    public static final String BIZ_TYPE = "external-site-account";

    public ExternalAccountVerificationJobPayload {
        if (accountId == null || accountId <= 0) {
            throw new IllegalArgumentException("accountId must be positive");
        }
        java.util.Objects.requireNonNull(identity,"identity");
    }

    public static ExternalAccountVerificationJobPayload from(AsyncJob job) {
        ExternalAutomationJobPayloadSupport.requireCurrentAcceptance(job);
        ExternalAutomationJobPayloadSupport.requireApplicationJob(job, ExternalSiteAccountService.VERIFY_JOB_TYPE);
        ExternalAutomationJobPayloadSupport.requireKeys(job.payload(), FIELDS);
        ExternalAccountVerificationJobPayload payload = new ExternalAccountVerificationJobPayload(
                LongValueContract.positiveString(job.payload().get("externalSiteAccountId"), "externalSiteAccountId"),
                ExternalAutomationJobPayloadSupport.identity(job.payload()));
        if (!BIZ_TYPE.equals(job.bizType()) || !payload.accountId().toString().equals(job.bizId())) {
            throw new IllegalArgumentException("external verification business reference must match its account");
        }
        return payload;
    }

    public Map<String, Object> toMap() {
        return Map.of("acceptanceVersion", 3, "externalSiteAccountId", accountId.toString(), "credentialId", identity.credentialId().toString(),
                "materialVersion", Long.toString(identity.materialVersion()), "accountBindingGeneration", Long.toString(identity.accountBindingGeneration()));
    }
}

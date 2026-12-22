package io.saasforge.externalautomation.application;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.common.json.JsonValues;
import io.saasforge.common.json.LongValueContract;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Collection ownership remains its business reference; credentials are an explicit optional binding. */
public record ExternalCollectionJobPayload(
        String siteCode,
        String operationCode,
        String operationVersion,
        String operationType,
        boolean credentialRequired,
        Long accountId,
        io.saasforge.externalautomation.core.CredentialIdentity identity,
        Map<String, Object> parameters,
        Map<String, Object> executionOptions
) {

    private static final Set<String> PUBLIC_FIELDS = Set.of("acceptanceVersion", "siteCode", "operationCode", "operationVersion",
            "operationType", "credentialRequired", "parameters", "executionOptions");
    private static final Set<String> CREDENTIAL_FIELDS = Set.of("acceptanceVersion", "siteCode", "operationCode", "operationVersion",
            "operationType", "credentialRequired", "externalSiteAccountId", "credentialId", "materialVersion", "accountBindingGeneration", "parameters", "executionOptions");

    public ExternalCollectionJobPayload {
        siteCode = ExternalAutomationJobPayloadSupport.text(siteCode, "siteCode");
        operationCode = ExternalAutomationJobPayloadSupport.text(operationCode, "operationCode");
        operationVersion = ExternalAutomationJobPayloadSupport.text(operationVersion, "operationVersion");
        operationType = ExternalAutomationJobPayloadSupport.text(operationType, "operationType");
        if (credentialRequired) {
            if (accountId == null || accountId <= 0 || identity == null) {
                throw new IllegalArgumentException("credential backed collection requires a positive account and complete credential identity");
            }
        } else if (accountId != null || identity != null) {
            throw new IllegalArgumentException("credential free collection must not contain a credential binding");
        }
        parameters = JsonValues.immutableJsonMap(parameters, "parameters");
        executionOptions = JsonValues.immutableJsonMap(executionOptions, "executionOptions");
    }

    public static ExternalCollectionJobPayload from(AsyncJob job) {
        ExternalAutomationJobPayloadSupport.requireCurrentAcceptance(job);
        ExternalAutomationJobPayloadSupport.requireApplicationJob(job, ExternalCollectionTaskService.JOB_TYPE);
        Map<String, Object> payload = job.payload();
        if (!(payload.get("credentialRequired") instanceof Boolean credentialRequired)) {
            throw new IllegalArgumentException("credentialRequired must be an explicit boolean");
        }
        ExternalAutomationJobPayloadSupport.requireKeys(payload, credentialRequired ? CREDENTIAL_FIELDS : PUBLIC_FIELDS);
        return new ExternalCollectionJobPayload(
                ExternalAutomationJobPayloadSupport.text(payload.get("siteCode"), "siteCode"),
                ExternalAutomationJobPayloadSupport.text(payload.get("operationCode"), "operationCode"),
                ExternalAutomationJobPayloadSupport.text(payload.get("operationVersion"), "operationVersion"),
                ExternalAutomationJobPayloadSupport.text(payload.get("operationType"), "operationType"),
                credentialRequired,
                credentialRequired ? LongValueContract.positiveString(payload.get("externalSiteAccountId"), "externalSiteAccountId") : null,
                credentialRequired ? ExternalAutomationJobPayloadSupport.identity(payload) : null,
                ExternalAutomationJobPayloadSupport.map(payload.get("parameters"), "parameters"),
                ExternalAutomationJobPayloadSupport.map(payload.get("executionOptions"), "executionOptions"));
    }

    public Map<String, Object> toMap() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("acceptanceVersion", 3);
        payload.put("siteCode", siteCode);
        payload.put("operationCode", operationCode);
        payload.put("operationVersion", operationVersion);
        payload.put("operationType", operationType);
        payload.put("credentialRequired", credentialRequired);
        if (credentialRequired) {
            payload.put("externalSiteAccountId", accountId.toString());
            payload.put("credentialId", identity.credentialId().toString());
            payload.put("materialVersion", Long.toString(identity.materialVersion()));
            payload.put("accountBindingGeneration", Long.toString(identity.accountBindingGeneration()));
        }
        payload.put("parameters", parameters);
        payload.put("executionOptions", executionOptions);
        return Map.copyOf(payload);
    }
}

package io.saasforge.externalautomation.port;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.LinkedHashMap;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ExternalAutomationExecutionRequest(
        @JsonProperty("job_id") String jobId,
        @JsonProperty("site_code") String siteCode,
        @JsonProperty("operation_code") String operationCode,
        @JsonProperty("operation_version") String operationVersion,
        @JsonProperty("operation_type") String operationType,
        @JsonProperty("credential_binding") CredentialBinding credentialBinding,
        @JsonProperty("nonce") String nonce,
        @JsonProperty("parameters") Map<String, Object> parameters,
        @JsonProperty("execution_options") Map<String, Object> executionOptions
) {
    public ExternalAutomationExecutionRequest {
        jobId = requireText(jobId, "jobId");
        siteCode = requireText(siteCode, "siteCode");
        operationCode = operationCode == null || operationCode.isBlank() ? "account.verify" : operationCode;
        operationVersion = operationVersion == null || operationVersion.isBlank() ? "v1" : operationVersion;
        operationType = operationType == null || operationType.isBlank() ? "VERIFY_ACCOUNT" : operationType;
        nonce = requireText(nonce, "nonce");
        parameters = immutableCopy(parameters);
        executionOptions = immutableCopy(executionOptions);
    }

    public static ExternalAutomationExecutionRequest verifyAccount(
            String jobId,
            String siteCode,
            String accountId,
            io.saasforge.externalautomation.core.CredentialIdentity identity,
            String credentialLease,
            String nonce
    ) {
        return new ExternalAutomationExecutionRequest(
                jobId,
                siteCode,
                "account.verify",
                "v1",
                "VERIFY_ACCOUNT",
                CredentialBinding.from(accountId, identity, credentialLease),
                nonce,
                Map.of(),
                Map.of()
        );
    }

    public static ExternalAutomationExecutionRequest collection(
            String jobId,
            String siteCode,
            String operationCode,
            String operationVersion,
            CredentialBinding credentialBinding,
            String nonce,
            Map<String, Object> parameters,
            Map<String, Object> executionOptions
    ) {
        return new ExternalAutomationExecutionRequest(
                jobId,
                siteCode,
                operationCode,
                operationVersion,
                "READ_COLLECTION",
                credentialBinding,
                nonce,
                parameters,
                executionOptions
        );
    }

    public record CredentialBinding(@JsonProperty("account_id") String accountId,@JsonProperty("credential_id") String credentialId,
            @JsonProperty("material_version") String materialVersion,@JsonProperty("account_binding_generation") String accountBindingGeneration,
            @JsonProperty("credential_lease") String credentialLease) {
        public CredentialBinding {
            new io.saasforge.externalautomation.core.CredentialIdentityClaim(accountId,credentialId,materialVersion,accountBindingGeneration);
            credentialLease=requireText(credentialLease,"credentialLease");
        }
        public static CredentialBinding from(String accountId,io.saasforge.externalautomation.core.CredentialIdentity identity,String lease) {
            return new CredentialBinding(accountId,identity.credentialId().toString(),Long.toString(identity.materialVersion()),Long.toString(identity.accountBindingGeneration()),lease);
        }
        public io.saasforge.externalautomation.core.CredentialIdentity identity() {
            return new io.saasforge.externalautomation.core.CredentialIdentity(Long.parseLong(credentialId),Long.parseLong(materialVersion),Long.parseLong(accountBindingGeneration));
        }
        @Override public String toString(){return "ExternalCredentialBinding[REDACTED]";}
    }

    private static Map<String, Object> immutableCopy(Map<String, Object> value) {
        if (value == null || value.isEmpty()) {
            return Map.of();
        }
        return java.util.Collections.unmodifiableMap(new LinkedHashMap<>(value));
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }
}

package io.saasforge.externalautomation.core;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.saasforge.common.json.LongValueContract;

/** Current function wire echo. Every internal ID/counter is a canonical decimal Long string. */
public record CredentialIdentityClaim(@JsonProperty("account_id") String accountId,@JsonProperty("credential_id") String credentialId,
        @JsonProperty("material_version") String materialVersion,@JsonProperty("account_binding_generation") String accountBindingGeneration) {
    public CredentialIdentityClaim {
        LongValueContract.positiveString(accountId,"account_id");LongValueContract.positiveString(credentialId,"credential_id");
        LongValueContract.positiveString(materialVersion,"material_version");LongValueContract.positiveString(accountBindingGeneration,"account_binding_generation");
    }
    @com.fasterxml.jackson.annotation.JsonCreator(mode=com.fasterxml.jackson.annotation.JsonCreator.Mode.DELEGATING)
    public static CredentialIdentityClaim fromWire(java.util.Map<String,Object> value) {
        if (value==null || !value.keySet().equals(java.util.Set.of("account_id","credential_id","material_version","account_binding_generation"))) {
            throw new IllegalArgumentException("EXTERNAL_CREDENTIAL_IDENTITY_FIELDS_INVALID");
        }
        return new CredentialIdentityClaim(text(value,"account_id"),text(value,"credential_id"),text(value,"material_version"),text(value,"account_binding_generation"));
    }
    private static String text(java.util.Map<String,Object> value,String field) {
        if (!(value.get(field) instanceof String text)) throw new IllegalArgumentException("EXTERNAL_CREDENTIAL_IDENTITY_STRING_REQUIRED");
        return text;
    }
    public static CredentialIdentityClaim from(Long accountId,CredentialIdentity identity) {return new CredentialIdentityClaim(accountId.toString(),identity.credentialId().toString(),Long.toString(identity.materialVersion()),Long.toString(identity.accountBindingGeneration()));}
    public CredentialIdentity identity() {return new CredentialIdentity(Long.parseLong(credentialId),Long.parseLong(materialVersion),Long.parseLong(accountBindingGeneration));}
}

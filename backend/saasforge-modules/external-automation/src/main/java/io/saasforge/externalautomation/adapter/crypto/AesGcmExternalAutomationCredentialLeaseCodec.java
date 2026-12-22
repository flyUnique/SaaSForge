package io.saasforge.externalautomation.adapter.crypto;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.externalautomation.port.ExternalAutomationCredentialLease;
import io.saasforge.externalautomation.port.ExternalAutomationCredentialLeaseCodec;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

/** Only credential material is encrypted; all lease metadata is plaintext and authenticated as AAD. */
public final class AesGcmExternalAutomationCredentialLeaseCodec implements ExternalAutomationCredentialLeaseCodec {
    private static final int VERSION = 3;
    private final ObjectMapper json = new tools.jackson.databind.json.JsonMapper();
    private final AesGcmExternalCredentialCipher cipher;

    public AesGcmExternalAutomationCredentialLeaseCodec(String base64Key) {
        cipher = new AesGcmExternalCredentialCipher(base64Key);
    }

    @Override
    public String encode(ExternalAutomationCredentialLease lease) {
        Objects.requireNonNull(lease, "lease must not be null");
        // Alphabetical field order is the canonical AAD contract shared with the Python function.
        var metadata = json.createObjectNode();
        metadata.put("accountBindingGeneration", Long.toString(lease.credentialIdentity().accountBindingGeneration()));
        metadata.put("accountId", lease.accountId());
        metadata.put("credentialId", lease.credentialIdentity().credentialId().toString());
        metadata.put("expiresAtEpochSecond", lease.expiresAtEpochSecond());
        metadata.put("jobId", lease.jobId());
        metadata.put("materialVersion", Long.toString(lease.credentialIdentity().materialVersion()));
        metadata.put("nonce", lease.nonce());
        metadata.put("sourceAppId", lease.sourceAppId().toString());
        metadata.put("tenantId", lease.tenantId().toString());
        metadata.put("version", VERSION);
        var secrets = json.createObjectNode();
        secrets.put("credentialJson", lease.credentialJson());
        secrets.put("checkpoint", lease.checkpoint());
        secrets.put("mfaCode", lease.mfaCode());
        try {
            String ciphertext = cipher.encrypt(json.writeValueAsString(secrets),
                    json.writeValueAsString(metadata).getBytes(StandardCharsets.UTF_8));
            metadata.put("secretCiphertext", ciphertext);
            return json.writeValueAsString(metadata);
        } catch (Exception invalid) {
            throw new IllegalArgumentException("external automation credential lease cannot be encoded");
        }
    }
}

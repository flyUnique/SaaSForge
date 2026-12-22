-- Independently maintained channel configuration. Offline adoption preserves the original SYS_USER facts.
ALTER TABLE im_provider_channel
    ALTER COLUMN secret_ciphertext DROP NOT NULL,
    ALTER COLUMN secret_nonce DROP NOT NULL,
    ALTER COLUMN secret_key_version DROP NOT NULL,
    ADD CONSTRAINT im_provider_channel_legacy_envelope_check CHECK (
        (secret_ciphertext IS NULL AND secret_nonce IS NULL AND secret_key_version IS NULL)
        OR (secret_ciphertext IS NOT NULL AND secret_nonce IS NOT NULL AND secret_key_version IS NOT NULL)
    );

-- Each channel slot has one active association even when the destination policy changes.
CREATE UNIQUE INDEX uk_credential_active_im_provider_slot
    ON credential_binding (consumer_app_id, consumer_tenant_id, consumer_id, use_purpose)
    WHERE consumer_owner_scope = 'TENANT' AND consumer_type = 'IM_PROVIDER_CHANNEL' AND status = 'ACTIVE';

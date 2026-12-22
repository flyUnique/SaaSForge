ALTER TABLE im_channel DROP CONSTRAINT im_channel_type_check;
ALTER TABLE im_channel ADD CONSTRAINT im_channel_type_check CHECK (type IN ('NATIVE', 'SIGNED_HTTP', 'PROVIDER'));
ALTER TABLE im_channel ADD CONSTRAINT im_channel_provider_delivery_check
    CHECK (type <> 'PROVIDER' OR (destination IS NULL AND NOT receiver_dedupe));

-- Independently maintained configuration. Only authenticated SYS_USER actors create this record.
CREATE TABLE im_provider_channel (
    tenant_id bigint NOT NULL CHECK (tenant_id > 0),
    source_app_id bigint NOT NULL CHECK (source_app_id > 0),
    channel_id bigint NOT NULL CHECK (channel_id > 0),
    provider_code varchar(32) NOT NULL,
    transport_mode varchar(16) NOT NULL CHECK (transport_mode IN ('WEBHOOK', 'POLLING', 'STREAM')),
    account_id varchar(256) NOT NULL,
    settings jsonb NOT NULL CHECK (jsonb_typeof(settings) = 'object'),
    allowed_groups jsonb NOT NULL CHECK (jsonb_typeof(allowed_groups) = 'array'),
    upstream_key varchar(64),
    receiver_credential_digest varchar(64),
    secret_ciphertext text NOT NULL,
    secret_nonce text NOT NULL,
    secret_key_version varchar(128) NOT NULL,
    secret_generation bigint NOT NULL CHECK (secret_generation > 0),
    created_by bigint NOT NULL CHECK (created_by > 0),
    updated_by bigint NOT NULL CHECK (updated_by > 0),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    PRIMARY KEY (tenant_id, source_app_id, channel_id),
    UNIQUE (tenant_id, source_app_id, provider_code, account_id),
    UNIQUE (upstream_key),
    UNIQUE (receiver_credential_digest),
    CHECK ((transport_mode = 'WEBHOOK') = (upstream_key IS NULL))
);

-- Technical lease and polling checkpoint. The worker token identifies the executing runtime.
CREATE TABLE im_provider_runtime (
    tenant_id bigint NOT NULL CHECK (tenant_id > 0),
    source_app_id bigint NOT NULL CHECK (source_app_id > 0),
    channel_id bigint NOT NULL CHECK (channel_id > 0),
    lease_token varchar(36),
    lease_until timestamptz NOT NULL,
    polling_cursor text,
    last_event_at timestamptz,
    failure_code varchar(96),
    PRIMARY KEY (tenant_id, source_app_id, channel_id)
);
CREATE INDEX idx_im_provider_runtime_lease ON im_provider_runtime (lease_until, channel_id);

-- Immutable technical routing fact. The original user message supplies the execution reference.
CREATE TABLE im_provider_reply_address (
    tenant_id bigint NOT NULL CHECK (tenant_id > 0),
    source_app_id bigint NOT NULL CHECK (source_app_id > 0),
    input_message_id bigint NOT NULL CHECK (input_message_id > 0),
    channel_id bigint NOT NULL CHECK (channel_id > 0),
    group_id varchar(256),
    address_ciphertext text NOT NULL,
    address_nonce text NOT NULL,
    address_key_version varchar(128) NOT NULL,
    received_at timestamptz NOT NULL,
    PRIMARY KEY (tenant_id, source_app_id, input_message_id)
);

ALTER TABLE im_delivery ADD COLUMN provider_dispatched_attempt integer;
ALTER TABLE im_delivery ADD CONSTRAINT im_delivery_provider_dispatch_check
    CHECK (provider_dispatched_attempt > 0 AND provider_dispatched_attempt <= attempts);

-- Device enrollment is a bounded technical process with a real requesting user and session.
CREATE TABLE im_provider_enrollment (
    tenant_id bigint NOT NULL CHECK (tenant_id > 0),
    source_app_id bigint NOT NULL CHECK (source_app_id > 0),
    id bigint NOT NULL CHECK (id > 0),
    provider_code varchar(32) NOT NULL,
    definition_id bigint NOT NULL CHECK (definition_id > 0),
    route_alias varchar(128) NOT NULL,
    requested_by bigint NOT NULL CHECK (requested_by > 0),
    requested_session_id bigint NOT NULL CHECK (requested_session_id > 0),
    requested_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL,
    phase varchar(16) NOT NULL CHECK (phase IN ('WAIT_SCAN', 'WAIT_PIN', 'WAIT_MESSAGE', 'EXPIRED', 'CANCELLED', 'COMPLETE')),
    state_ciphertext text,
    state_nonce text,
    state_key_version varchar(128),
    channel_id bigint,
    poll_after timestamptz NOT NULL,
    version bigint NOT NULL CHECK (version >= 0),
    PRIMARY KEY (tenant_id, source_app_id, id),
    CHECK ((state_ciphertext IS NOT NULL) = (phase IN ('WAIT_SCAN', 'WAIT_PIN', 'WAIT_MESSAGE'))),
    CHECK ((state_ciphertext IS NULL) = (state_nonce IS NULL) AND (state_nonce IS NULL) = (state_key_version IS NULL)),
    CHECK ((phase = 'COMPLETE') = (channel_id IS NOT NULL))
);
CREATE UNIQUE INDEX uq_im_provider_enrollment_pending
    ON im_provider_enrollment (tenant_id, source_app_id, requested_by, requested_session_id, provider_code)
    WHERE phase IN ('WAIT_SCAN', 'WAIT_PIN', 'WAIT_MESSAGE');
CREATE INDEX idx_im_provider_enrollment_expiry ON im_provider_enrollment (tenant_id, source_app_id, expires_at)
    WHERE phase IN ('WAIT_SCAN', 'WAIT_PIN', 'WAIT_MESSAGE');

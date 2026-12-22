-- Short-lived technical staging of authenticated external events. The message key and verified binding identify the source.
CREATE TABLE im_provider_attachment_inbox (
    id bigint PRIMARY KEY CHECK (id > 0),
    tenant_id bigint NOT NULL CHECK (tenant_id > 0),
    source_app_id bigint NOT NULL CHECK (source_app_id > 0),
    channel_id bigint NOT NULL CHECK (channel_id > 0),
    channel_version bigint NOT NULL CHECK (channel_version >= 0),
    secret_generation bigint NOT NULL CHECK (secret_generation > 0),
    external_binding_id bigint NOT NULL CHECK (external_binding_id > 0),
    external_session_id bigint NOT NULL CHECK (external_session_id > 0),
    route_key varchar(73) NOT NULL CHECK (route_key ~ '^provider:[0-9a-f]{64}$'),
    message_key varchar(73) NOT NULL CHECK (message_key ~ '^provider:[0-9a-f]{64}$'),
    received_at timestamptz NOT NULL,
    contains_media boolean NOT NULL,
    next_attempt_at timestamptz NOT NULL,
    attempts integer NOT NULL CHECK (attempts >= 0),
    lease_token varchar(36),
    event_ciphertext text,
    event_nonce text,
    event_key_version varchar(64),
    completed_at timestamptz,
    failure_code varchar(64),
    UNIQUE (tenant_id, source_app_id, channel_id, message_key),
    CHECK ((completed_at IS NULL AND event_ciphertext IS NOT NULL AND event_nonce IS NOT NULL AND event_key_version IS NOT NULL)
        OR (completed_at IS NOT NULL AND event_ciphertext IS NULL AND event_nonce IS NULL AND event_key_version IS NULL AND lease_token IS NULL))
);

CREATE INDEX im_provider_attachment_inbox_due
    ON im_provider_attachment_inbox (tenant_id, source_app_id, next_attempt_at, id) WHERE completed_at IS NULL;
CREATE INDEX im_provider_attachment_inbox_route
    ON im_provider_attachment_inbox (tenant_id, source_app_id, channel_id, route_key, id) WHERE completed_at IS NULL;
CREATE INDEX im_provider_attachment_inbox_completed
    ON im_provider_attachment_inbox (tenant_id, source_app_id, completed_at, id) WHERE completed_at IS NOT NULL;
CREATE INDEX im_provider_attachment_inbox_key
    ON im_provider_attachment_inbox (event_key_version) WHERE event_key_version IS NOT NULL;

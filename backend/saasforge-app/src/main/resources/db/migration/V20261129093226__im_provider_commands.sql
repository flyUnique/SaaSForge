ALTER TABLE im_message DROP CONSTRAINT im_message_role_check;
ALTER TABLE im_message ADD CONSTRAINT im_message_role_check CHECK (role IN ('USER', 'BOT', 'HUMAN', 'SYSTEM'));
ALTER TABLE im_message DROP CONSTRAINT im_message_check1;
ALTER TABLE im_message ADD CONSTRAINT im_message_check1 CHECK (
    (role IN ('USER', 'HUMAN') AND sender_id IS NOT NULL AND sender_id > 0)
    OR (role = 'BOT' AND sender_id IS NULL AND run_id IS NOT NULL)
    OR (role = 'SYSTEM' AND sender_id IS NULL AND run_id IS NULL AND result_key IS NOT NULL
        AND visibility = 'RECIPIENT' AND NOT draft AND reply_to_id IS NULL)
);

-- Technical route generation. The original authenticated command inbox receipt is the execution reference.
CREATE TABLE im_provider_route (
    tenant_id bigint NOT NULL CHECK (tenant_id > 0),
    source_app_id bigint NOT NULL CHECK (source_app_id > 0),
    channel_id bigint NOT NULL CHECK (channel_id > 0),
    route_key varchar(73) NOT NULL CHECK (route_key ~ '^provider:[0-9a-f]{64}$'),
    generation bigint NOT NULL CHECK (generation > 0),
    advanced_by_message_id bigint NOT NULL CHECK (advanced_by_message_id > 0),
    advanced_at timestamptz NOT NULL,
    PRIMARY KEY (tenant_id, source_app_id, channel_id, route_key)
);

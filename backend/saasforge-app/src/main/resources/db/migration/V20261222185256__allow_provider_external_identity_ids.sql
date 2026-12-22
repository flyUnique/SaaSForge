ALTER TABLE public.iam_user_directory_sync_item
    DROP CONSTRAINT iam_user_directory_sync_item_external_user_uuid_check;

ALTER TABLE public.iam_user_directory_sync_item
    ADD CONSTRAINT iam_user_directory_sync_item_external_user_uuid_check
        CHECK (external_user_uuid ~ '^(0|-?[1-9][0-9]*|[A-Za-z0-9][A-Za-z0-9._:@-]{0,79})$');

ALTER TABLE public.sys_user_external_identity
    DROP CONSTRAINT sys_user_external_identity_external_user_uuid_check;

ALTER TABLE public.sys_user_external_identity
    ADD CONSTRAINT sys_user_external_identity_external_user_uuid_check
        CHECK (external_user_uuid ~ '^(0|-?[1-9][0-9]*|[A-Za-z0-9][A-Za-z0-9._:@-]{0,79})$');

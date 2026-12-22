DELETE FROM public.credential_adoption_batch
WHERE batch_code = 'NOTIFICATION_WRAPPED_SMS'
  AND execution_scope = 'PLATFORM'
  AND state = 'VERIFIED_EMPTY'
  AND source_count = 0;

DROP TABLE public.notification_wrapped_sms_credential_binding;

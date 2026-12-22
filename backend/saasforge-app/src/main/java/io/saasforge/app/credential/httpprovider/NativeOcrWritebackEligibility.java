package io.saasforge.app.credential.httpprovider;

final class NativeOcrWritebackEligibility {
    private NativeOcrWritebackEligibility() {
    }

    // The scanner applies a grace cutoff. A newly started worker protects any previous recoverable evidence.
    static final String RETURNED_EVIDENCE = """
            exists(select 1 from ocr_native_provider_dispatch d
              where d.tenant_id=j.tenant_id and d.source_app_id=j.source_app_id and d.job_id=j.job_id
                and d.job_attempt<=j.attempts and d.outcome='RETURNED' and (
                  (((d.owner_kind='FILE_PARSE_REQUEST' and j.job_type='file-parsing.pipeline')
                     or (d.owner_kind='FILE_PARSE_DEBUG_CASE' and j.job_type='file-parsing.debug')) and
                    exists(select 1 from ocr_native_provider_result s where s.dispatch_id=d.id
                      and s.tenant_id=d.tenant_id and s.source_app_id=d.source_app_id
                      and s.staged_at<=coalesce(cast(? as timestamptz),'infinity'::timestamptz)))
                  or (d.owner_kind='OCR_RECOGNITION' and j.job_type='ocr_recognition' and j.biz_type='ocr_recognition'
                    and exists(select 1 from ocr_recognition o
                      where o.tenant_id=d.tenant_id and o.source_app_id=d.source_app_id and o.id=d.owner_id
                        and o.native_state is null and o.async_job_id=j.job_id and j.biz_id=o.id::text and (
                          (o.completed_at<=coalesce(cast(? as timestamptz),'infinity'::timestamptz)
                            and o.result_payload is not null)
                          or exists(select 1 from ocr_native_provider_result s where s.dispatch_id=d.id
                            and s.tenant_id=d.tenant_id and s.source_app_id=d.source_app_id
                            and s.staged_at<=coalesce(cast(? as timestamptz),'infinity'::timestamptz)))))
                ))
            """;

    // An admitted predecessor may still confirm its result after the successor has been claimed.
    static final String UNCONFIRMED_PREDECESSOR = """
            exists(select 1 from ocr_native_provider_dispatch d
              where d.tenant_id=j.tenant_id and d.source_app_id=j.source_app_id and d.job_id=j.job_id
                and d.job_attempt<j.attempts and d.outcome='UNKNOWN' and (
                  (d.owner_kind='FILE_PARSE_REQUEST' and j.job_type='file-parsing.pipeline'
                    and exists(select 1 from file_parse_request r where r.tenant_id=d.tenant_id
                      and r.source_app_id=d.source_app_id and r.id=d.owner_id and r.async_job_id=j.job_id
                      and r.biz_type=j.biz_type and r.biz_id=j.biz_id))
                  or (d.owner_kind='FILE_PARSE_DEBUG_CASE' and j.job_type='file-parsing.debug'
                    and j.biz_type='FILE_PARSE_DEBUG_RUN'
                    and exists(select 1 from file_parse_debug_run_case c join file_parse_debug_run r
                      on r.tenant_id=c.tenant_id and r.source_app_id=c.source_app_id and r.id=c.run_id
                      where c.tenant_id=d.tenant_id and c.source_app_id=d.source_app_id and c.id=d.owner_id
                        and r.async_job_id=j.job_id and r.id::text=j.biz_id))
                  or (d.owner_kind='OCR_RECOGNITION' and j.job_type='ocr_recognition' and j.biz_type='ocr_recognition'
                    and exists(select 1 from ocr_recognition o where o.tenant_id=d.tenant_id
                      and o.source_app_id=d.source_app_id and o.id=d.owner_id and o.async_job_id=j.job_id
                      and o.native_state is null and o.id::text=j.biz_id))))
            """;

    static final String HISTORICAL_STANDALONE_PIN = """
            j.timeout_at is null and j.job_type='ocr_recognition'
              and j.biz_type='ocr_recognition' and exists(select 1 from ocr_recognition o
                join ocr_native_provider_effect_pin p on p.tenant_id=o.tenant_id and p.source_app_id=o.source_app_id
                  and p.owner_kind='OCR_RECOGNITION' and p.owner_id=o.id and p.job_id=o.async_job_id
                where o.tenant_id=j.tenant_id and o.source_app_id=j.source_app_id and o.async_job_id=j.job_id
                  and j.biz_id=o.id::text and o.native_state is null)
            """;
}

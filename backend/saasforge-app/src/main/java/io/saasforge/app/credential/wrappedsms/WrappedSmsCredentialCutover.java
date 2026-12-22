package io.saasforge.app.credential.wrappedsms;

import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

public final class WrappedSmsCredentialCutover {
    public static final String BATCH = WrappedSmsCredentialBinding.TYPE;
    public static final String STAGE = "20261109191702";
    public static final String INVENTORY = "SAASFORGE_WRAPPED_SMS_LEGACY_INVENTORY";
    public static final String LEGACY_PREFIX = "NOTIFICATION_SMS_ALIYUN_WRAPPER_";

    private WrappedSmsCredentialCutover() { }

    static void requireReady(CredentialAdoptionReadiness readiness, Environment environment) {
        boolean legacy = List.of(INVENTORY, LEGACY_PREFIX + "TOKEN", LEGACY_PREFIX + "TOKEN_FILE",
                "SAASFORGE_" + LEGACY_PREFIX + "TOKEN", "SAASFORGE_" + LEGACY_PREFIX + "TOKEN_FILE",
                "saasforge.notification.sms.aliyun-wrapper.token", "saasforge.notification.sms.aliyun-wrapper.token-file")
                .stream().anyMatch(environment::containsProperty);
        readiness.requireReady(BATCH, STAGE, legacy);
    }

    public static boolean quiescent(JdbcTemplate jdbc, boolean domesticEnabled, boolean globalEnabled) {
        if (!domesticEnabled) return true;
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select not exists (
                    select 1 from message_delivery d
                    left join message_request r on r.id=d.request_id and r.tenant_id=d.tenant_id
                    left join message_template t on t.id=d.template_id and t.app_id=r.source_app_id
                        and (t.tenant_id is null or t.tenant_id=d.tenant_id)
                    cross join lateral (select regexp_replace(t.config_payload->>'providerRoute',
                        '^[[:space:]]+|[[:space:]]+$','','g') as code) route
                    where d.channel='SMS' and (nullif(route.code,'') is null
                        or route.code='ALIYUN_DOMESTIC' or (? and route.code='ALIYUN_GLOBAL'))
                    and (d.status='SENDING' or d.status in ('PENDING','RETRYING') and exists (
                        select 1 from async_job j where j.tenant_id=d.tenant_id and j.source_app_id=r.source_app_id
                            and j.job_type='notification.send-delivery' and j.biz_type='message_delivery'
                            and j.biz_id=d.id::text and j.status='RUNNING')))
                """, Boolean.class, globalEnabled));
    }
}

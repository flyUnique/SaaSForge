package io.saasforge.app.credential.dingtalk;

import org.springframework.jdbc.core.JdbcTemplate;

public final class DingTalkRobotCredentialCutover {
    public static final String BATCH = DingTalkRobotCredentialSlots.TYPE;
    public static final String STAGE = "20261109200644";

    private DingTalkRobotCredentialCutover() { }

    public static boolean quiescent(JdbcTemplate jdbc) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select not exists (
                    select 1 from message_delivery d
                    left join message_request r on r.id=d.request_id and r.tenant_id=d.tenant_id
                    where d.channel='DINGTALK' and (d.status='SENDING' or d.status in ('PENDING','RETRYING') and exists (
                        select 1 from async_job j where j.tenant_id=d.tenant_id and j.source_app_id=r.source_app_id
                            and j.job_type='notification.send-delivery' and j.biz_type='message_delivery'
                            and j.biz_id=d.id::text and j.status='RUNNING')))
                """, Boolean.class));
    }
}

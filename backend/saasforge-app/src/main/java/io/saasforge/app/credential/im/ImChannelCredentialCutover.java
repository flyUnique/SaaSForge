package io.saasforge.app.credential.im;

import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Map;

public final class ImChannelCredentialCutover {
    public static final String BATCH = "IM_HTTP";
    public static final String STAGE = "20261109163000";
    private static final String LEGACY_PROPERTY = "saasforge.im.secret-grants";

    private ImChannelCredentialCutover() { }

    public static void requireReady(CredentialAdoptionReadiness readiness, JdbcTemplate jdbc, Environment environment) {
        boolean configured;
        try {
            var grants = Binder.get(environment).bind(LEGACY_PROPERTY, Bindable.listOf(Map.class));
            configured = grants.isBound() && !grants.get().isEmpty();
        } catch (RuntimeException invalid) {
            throw new IllegalStateException("CREDENTIAL_ADOPTION_LEGACY_CONFIGURED");
        }
        readiness.requireReady(BATCH, STAGE, configured);
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from im_channel where secret_reference is not null)
                    or exists(select 1 from im_channel c where c.type='SIGNED_HTTP' and (
                        select count(*) from im_channel_credential_binding a join credential_binding b
                            on b.id=a.binding_id and b.consumer_type='IM_SIGNED_HTTP_CHANNEL' and b.consumer_id=c.id
                            and b.owner_scope='TENANT' and b.app_id=c.source_app_id and b.tenant_id=c.tenant_id
                            and b.consumer_owner_scope='TENANT' and b.consumer_app_id=c.source_app_id and b.consumer_tenant_id=c.tenant_id
                            and b.use_purpose=a.purpose and b.authentication_scheme='NATIVE_HMAC_SHA256'
                        where a.channel_id=c.id and a.tenant_id=c.tenant_id and a.source_app_id=c.source_app_id
                    ) <> 2)
                """, Boolean.class))) {
            throw new IllegalStateException("IM_CREDENTIAL_CUTOVER_INCOMPLETE");
        }
    }

    public static boolean quiescent(JdbcTemplate jdbc) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select not exists(select 1 from im_delivery d join im_channel c on c.id=d.channel_id
                    and c.tenant_id=d.tenant_id and c.source_app_id=d.source_app_id
                    where c.type='SIGNED_HTTP' and d.state='CLAIMED')
                    and not exists(select 1 from im_dispatch d join im_conversation v on v.id=d.conversation_id
                        and v.tenant_id=d.tenant_id and v.source_app_id=d.source_app_id
                        join im_channel c on c.id=v.channel_id and c.tenant_id=v.tenant_id and c.source_app_id=v.source_app_id
                        where c.type='SIGNED_HTTP' and d.state in ('CLAIMED','ACTIVE'))
                    and not exists(select 1 from async_job
                        where job_type in ('IM_DISPATCH','IM_DELIVERY') and status='RUNNING')
                """, Boolean.class));
    }
}

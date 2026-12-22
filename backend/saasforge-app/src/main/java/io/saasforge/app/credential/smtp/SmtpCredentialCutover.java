package io.saasforge.app.credential.smtp;

import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.notification.adapter.channel.email.EmailChannelProperties;
import io.saasforge.notification.adapter.channel.email.SmtpConnection;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

public final class SmtpCredentialCutover {
    public static final String BATCH = "NOTIFICATION_SMTP";
    public static final String STAGE = "20261109182345";
    public static final String INVENTORY = "SAASFORGE_SMTP_LEGACY_INVENTORY";

    private SmtpCredentialCutover() { }

    public static void requireReady(CredentialAdoptionReadiness readiness, EmailChannelProperties properties,
            Environment environment, JdbcTemplate jdbc) {
        readiness.requireReady(BATCH, STAGE, properties.hasLegacyMaterial() || hasText(environment.getProperty(INVENTORY))
                || hasText(environment.getProperty("NOTIFICATION_EMAIL_USERNAME"))
                || hasText(environment.getProperty("NOTIFICATION_EMAIL_PASSWORD"))
                || hasText(environment.getProperty("NOTIFICATION_EMAIL_USERNAME_FILE"))
                || hasText(environment.getProperty("NOTIFICATION_EMAIL_PASSWORD_FILE"))
                || hasText(environment.getProperty("saasforge.notification.email.username-file"))
                || hasText(environment.getProperty("saasforge.notification.email.password-file"))
                || hasText(environment.getProperty("SAASFORGE_NOTIFICATION_EMAIL_USERNAME_FILE"))
                || hasText(environment.getProperty("SAASFORGE_NOTIFICATION_EMAIL_PASSWORD_FILE")));
        var connection = properties.isEnabled() && properties.isAuthEnabled() ? SmtpConnection.from(properties) : null;
        Long appId = connection == null ? null : connection.owner().appId();
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from message_delivery d left join message_request r
                    on r.id=d.request_id and r.tenant_id=d.tenant_id
                    where d.channel='EMAIL' and d.status in ('PENDING','SENDING','RETRYING')
                    and d.smtp_connection_id is not null and d.smtp_data_version is null
                    and (d.smtp_connection_id is distinct from cast(? as bigint)
                        or d.smtp_connection_revision is distinct from cast(? as bigint)
                        or d.smtp_policy_digest is distinct from cast(? as char(64))
                        or r.id is null or (cast(? as bigint) is not null and r.source_app_id is distinct from cast(? as bigint))))
                """, Boolean.class, connection == null ? null : connection.id(), connection == null ? null : connection.revision(),
                connection == null ? null : SmtpCredentialPolicy.policy(connection).securityConfigurationDigest(), appId, appId))) {
            throw new IllegalStateException("SMTP_PINNED_CONNECTION_UNAVAILABLE");
        }
    }

    public static boolean eligibleDelivery(JdbcTemplate jdbc) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from message_delivery where channel='EMAIL'
                    and status in ('PENDING','SENDING','RETRYING'))
                """, Boolean.class));
    }

    public static boolean quiescent(JdbcTemplate jdbc) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select not exists (select 1 from message_delivery where channel='EMAIL' and status='SENDING')
                and not exists (select 1 from async_job j join message_delivery d on d.id::text=j.biz_id
                    join message_request r on r.id=d.request_id and r.tenant_id=d.tenant_id
                        and r.source_app_id=j.source_app_id
                    where j.tenant_id=d.tenant_id and j.job_type='notification.send-delivery'
                        and j.biz_type='message_delivery' and j.status='RUNNING' and d.channel='EMAIL')
                """, Boolean.class));
    }

    private static boolean hasText(String value) { return value != null && !value.isBlank(); }
}

package io.saasforge.app.credential.tencentsms;

import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.notification.adapter.channel.sms.tencent.TencentCloudSmsProperties;
import org.springframework.jdbc.core.JdbcTemplate;

public final class TencentSmsCredentialCutover {
    public static final String STAGE = "20261111051100";

    private TencentSmsCredentialCutover() { }

    static boolean managed(JdbcTencentSmsOwner owner, CredentialAdoptionReadiness readiness,
            TencentCloudSmsProperties properties, JdbcTemplate jdbc) {
        var state = readiness.status(TencentSmsRegistration.TYPE, STAGE, false);
        var active = owner.activeAttempt();
        boolean accepted = owner.accepted();
        if ((accepted || state == CredentialAdoptionReadiness.Status.CUTOVER)
                && (hasText(properties.getSecretId()) || hasText(properties.getSecretKey()))) {
            throw new IllegalStateException("TENCENT_SMS_LEGACY_RUNTIME_CONFIGURATION");
        }
        if (state != CredentialAdoptionReadiness.Status.CUTOVER) {
            if (active.isPresent()) throw new IllegalStateException("TENCENT_SMS_CUTOVER_RECEIPT_REQUIRED");
            return false;
        }

        if (active.isPresent() && !Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from credential_adoption_batch
                    where id=? and batch_code=? and execution_scope='PLATFORM' and state='CUTOVER'
                        and stage_version=? and superseded_by_attempt_id is null)
                """, Boolean.class, active.get(), TencentSmsRegistration.TYPE, STAGE))) {
            throw new IllegalStateException("TENCENT_SMS_CUTOVER_RECEIPT_REQUIRED");
        }
        return true;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}

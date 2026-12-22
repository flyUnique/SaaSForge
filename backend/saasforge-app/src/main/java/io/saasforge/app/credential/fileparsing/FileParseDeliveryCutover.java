package io.saasforge.app.credential.fileparsing;

import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Map;

public final class FileParseDeliveryCutover {
    public static final String BATCH = "FILE_PARSE_DELIVERY";
    public static final String STAGE = "20261109144000";
    private static final String LEGACY_PROPERTY = "saasforge.file-parsing.delivery.subscriptions";

    private FileParseDeliveryCutover() { }

    public static void requireReady(CredentialAdoptionReadiness readiness, JdbcTemplate jdbc, Environment environment) {
        boolean configured;
        try {
            var definitions = Binder.get(environment).bind(LEGACY_PROPERTY, Bindable.listOf(Map.class));
            configured = definitions.isBound() && !definitions.get().isEmpty();
        } catch (RuntimeException invalid) {
            throw new IllegalStateException("CREDENTIAL_ADOPTION_LEGACY_CONFIGURED");
        }
        readiness.requireReady(BATCH, STAGE, configured);
        if (hasLegacyWork(jdbc)) throw new IllegalStateException("FILE_PARSE_LEGACY_DELIVERY_NOT_DRAINED");
    }

    public static boolean hasLegacyWork(JdbcTemplate jdbc) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from async_job where job_type='FILE_PARSE_COMPLETION_DELIVERY'
                    and status in ('PENDING','RUNNING','WAITING_RETRY','WAITING_INPUT','WAITING_CALLBACK')
                    and not jsonb_exists_all(payload, array['subscriptionId','subscriptionVersion','configurationDigest','bindingId',
                        'bindingGeneration','credentialId','credentialPolicyGeneration','materialVersion']))
                """, Boolean.class));
    }
}

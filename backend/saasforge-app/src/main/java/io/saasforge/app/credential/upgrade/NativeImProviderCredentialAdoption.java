package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.Authorization;
import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.BindingPlan;
import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.MaterialOrigin;
import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.SourceCoordinate;
import io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.ImportPermit;
import io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.MaintenanceProof;
import io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Report;
import io.saasforge.app.im.provider.ImProviderCredentialPolicy;
import io.saasforge.app.im.provider.east.YunzhijiaImProviderAdapter;
import io.saasforge.credential.adapter.transaction.SpringCredentialUnitOfWork;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialValues;
import io.saasforge.security.crypto.EncryptedCredential;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

import javax.sql.DataSource;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Supplier;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.JSON;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.executeSanitized;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.failure;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.requireCurrent;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.requireRegisteredOwner;

/** Offline owner cutover for legacy IM provider channel envelopes and their exact vault slots. */
final class NativeImProviderCredentialAdoption {
    private static final String LEGACY_TYPE = "IM_PROVIDER_CONFIG";
    private static final String INVALID_MATERIAL = "IM_PROVIDER_LEGACY_MATERIAL_INVALID";
    private static final String SOURCE_CHANGED = "IM_PROVIDER_LEGACY_SOURCE_CHANGED";

    private NativeImProviderCredentialAdoption() { }

    static Report run(DataSource source, Map<String, String> keys, String activeKey,
            Clock clock, Supplier<Long> ids, MaintenanceProof proof) {
        return CredentialUpgradeLock.exclusiveOnConnection(source, connection -> {
            var lockedSource = new SingleConnectionDataSource(connection, true);
            var jdbc = new JdbcTemplate(lockedSource);
            var schema = new CredentialAdoptionSchema(source, jdbc);
            var manager = new DataSourceTransactionManager(lockedSource);
            return executeSanitized(new TransactionTemplate(manager), () -> {
                schema.lockAndValidate();
                requireCurrent(jdbc, proof);
                lockSources(jdbc);
                var channels = channels(jdbc);
                if (channels.isEmpty()) return new Report("CUTOVER", null, List.of(), 0, true, null);

                requireQuiescence(jdbc);
                var material = new CredentialAdoptionMaterialStore(jdbc, new SpringCredentialUnitOfWork(manager),
                        keys, activeKey, clock, ids);
                long attempt = ids.get();
                for (var channel : channels) {
                    requireCurrent(jdbc, proof);
                    adoptChannel(jdbc, material, channel, attempt, proof);
                }
                requireCurrent(jdbc, proof);
                return new Report("CUTOVER", null, List.of(), channels.size(), false, Long.toString(attempt));
            });
        }, () -> failure("ADOPTION_ALREADY_RUNNING"), () -> failure("ADOPTION_DATABASE_LOCK_FAILED"));
    }

    private static void lockSources(JdbcTemplate jdbc) {
        try {
            jdbc.execute("""
                    lock table im_conversation, im_dispatch, im_delivery, im_channel, im_provider_channel,
                        im_provider_runtime, credential_binding in share row exclusive mode nowait
                    """);
        } catch (CannotAcquireLockException busy) {
            throw failure("SOURCE_NOT_QUIESCENT");
        }
    }

    private static void requireQuiescence(JdbcTemplate jdbc) {
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from im_provider_channel p join im_provider_runtime r
                    using (tenant_id,source_app_id,channel_id)
                    where p.secret_ciphertext is not null and r.lease_token is not null
                        and r.lease_until>clock_timestamp())
                    or exists(select 1 from im_provider_channel p join im_delivery d
                        using (tenant_id,source_app_id,channel_id)
                        where p.secret_ciphertext is not null and d.state='CLAIMED')
                    or exists(select 1 from im_provider_channel p join im_conversation c
                        using (tenant_id,source_app_id,channel_id)
                        join im_dispatch d on d.tenant_id=c.tenant_id and d.source_app_id=c.source_app_id
                            and d.conversation_id=c.id
                        where p.secret_ciphertext is not null and d.state in ('CLAIMED','ACTIVE'))
                """, Boolean.class))) {
            throw failure("SOURCE_NOT_QUIESCENT");
        }
    }

    private static List<LegacyChannel> channels(JdbcTemplate jdbc) {
        return jdbc.query("""
                select p.tenant_id,p.source_app_id,p.channel_id,p.provider_code,p.transport_mode,p.account_id,
                    p.settings,p.secret_generation,p.secret_ciphertext,p.secret_nonce,p.secret_key_version,c.type
                from im_provider_channel p left join im_channel c
                    on c.tenant_id=p.tenant_id and c.source_app_id=p.source_app_id and c.id=p.channel_id
                where p.secret_ciphertext is not null or p.secret_nonce is not null or p.secret_key_version is not null
                order by p.source_app_id,p.tenant_id,p.channel_id
                """, (row, index) -> {
            if (!"PROVIDER".equals(row.getString("type"))) throw failure(SOURCE_CHANGED);
            String ciphertext = row.getString("secret_ciphertext");
            String nonce = row.getString("secret_nonce");
            String keyVersion = row.getString("secret_key_version");
            if (ciphertext == null || nonce == null || keyVersion == null) throw failure(SOURCE_CHANGED);
            var scope = new CredentialScope(row.getLong("source_app_id"), row.getLong("tenant_id"));
            return new LegacyChannel(scope, row.getLong("channel_id"), row.getString("provider_code"),
                    row.getString("transport_mode"), row.getString("account_id"), row.getString("settings"),
                    row.getLong("secret_generation"), new EncryptedCredential(ciphertext, nonce, keyVersion));
        });
    }

    private static void adoptChannel(JdbcTemplate jdbc, CredentialAdoptionMaterialStore material,
            LegacyChannel channel, long attempt, MaintenanceProof proof) {
        var scope = channel.scope();
        var consumer = ImProviderCredentialPolicy.consumer(channel.id());
        requireRegisteredOwner(jdbc, scope);
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from credential_binding where consumer_owner_scope='TENANT'
                    and consumer_app_id=? and consumer_tenant_id=? and consumer_id=? and consumer_type=?
                    and status='ACTIVE')
                """, Boolean.class, scope.appId(), scope.tenantId(), channel.id(), consumer.type()))) {
            throw failure("IM_PROVIDER_LEGACY_BINDING_CONFLICT");
        }
        var settings = stringFields(JSON.readTree(channel.settings()), SOURCE_CHANGED);
        var secrets = readSecrets(material, channel);
        var routingSettings = derivedRoutingSettings(channel, secrets);
        settings.putAll(routingSettings);
        for (var field : secrets.entrySet()) {
            var grant = authorization(channel, settings, field.getKey());
            CredentialMaterial.ApiKey apiKey;
            try {
                apiKey = new CredentialMaterial.ApiKey(field.getValue());
            } catch (RuntimeException invalid) {
                throw failure(INVALID_MATERIAL);
            }
            var binding = material.create(ImportPermit.forLockedSource(grant, attempt, proof), consumer, apiKey);
            material.verify(grant, binding.credentialId(), binding.id(), binding.bindingGeneration(), consumer, apiKey,
                    proof.executionReference());
        }

        var envelope = channel.envelope();
        if (jdbc.update("""
                update im_provider_channel
                set settings=settings || ?::jsonb,secret_ciphertext=null,secret_nonce=null,secret_key_version=null
                where tenant_id=? and source_app_id=? and channel_id=? and secret_generation=?
                    and secret_ciphertext=? and secret_nonce=? and secret_key_version=?
                """, JSON.writeValueAsString(routingSettings), scope.tenantId(), scope.appId(), channel.id(), channel.generation(),
                envelope.ciphertext(), envelope.nonce(), envelope.keyVersion()) != 1) {
            throw failure(SOURCE_CHANGED);
        }
    }

    private static Map<String, String> derivedRoutingSettings(LegacyChannel channel, Map<String, String> secrets) {
        if (!"yunzhijia".equals(channel.provider())) return Map.of();
        try {
            return Map.of(YunzhijiaImProviderAdapter.SEND_ORIGIN,
                    ImProviderCredentialPolicy.yunzhijiaOrigin(secrets.get("send_url")));
        } catch (RuntimeException invalid) {
            throw failure(INVALID_MATERIAL);
        }
    }

    private static Authorization authorization(LegacyChannel channel, Map<String, String> settings, String field) {
        try {
            var scope = channel.scope();
            String purpose = ImProviderCredentialPolicy.purpose(field);
            var policy = ImProviderCredentialPolicy.policy(channel.provider(), channel.mode(), channel.account(), settings, field);
            var source = new SourceCoordinate(purpose, scope, channel.id(), null, null, "g" + channel.generation());
            var plan = new BindingPlan(scope, ImProviderCredentialPolicy.TYPE, purpose, policy,
                    CredentialAuthenticationScheme.API_KEY, 1, false);
            return new Authorization(source, MaterialOrigin.ENCRYPTED_RECORD, scope, plan);
        } catch (RuntimeException invalid) {
            throw failure(INVALID_MATERIAL);
        }
    }

    private static Map<String, String> readSecrets(CredentialAdoptionMaterialStore material, LegacyChannel channel) {
        byte[] plaintext = null;
        try {
            plaintext = material.openLegacyEnvelope(channel.scope(), channel.id(), channel.generation(), LEGACY_TYPE,
                    channel.envelope());
            if (plaintext.length > CredentialValues.MAX_MATERIAL_BYTES) throw failure(INVALID_MATERIAL);
            var secrets = stringFields(JSON.readTree(plaintext), INVALID_MATERIAL);
            if (secrets.isEmpty()) throw failure(INVALID_MATERIAL);
            return secrets;
        } catch (RuntimeException denied) {
            throw failure(INVALID_MATERIAL);
        } finally {
            if (plaintext != null) Arrays.fill(plaintext, (byte) 0);
        }
    }

    private static Map<String, String> stringFields(JsonNode object, String rejection) {
        if (object == null || !object.isObject()) throw failure(rejection);
        var fields = new TreeMap<String, String>();
        for (var field : object.properties()) {
            if (!field.getValue().isString()) throw failure(rejection);
            fields.put(field.getKey(), field.getValue().asString());
        }
        return fields;
    }

    private record LegacyChannel(CredentialScope scope, Long id, String provider, String mode, String account,
                                 String settings, long generation, EncryptedCredential envelope) {
        @Override public String toString() { return "NativeImLegacyChannel[REDACTED]"; }
    }
}

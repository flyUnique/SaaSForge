package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.releasetarget.ReleaseTargetCredentialSlots;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.http.BoundedDnsLookup;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.metadatarelease.adapter.http.HttpReleaseTransport;
import io.saasforge.metadatarelease.port.ReleasePromotionRepository.TargetRecord;
import io.saasforge.security.crypto.AesGcmCredentialCipher;
import io.saasforge.security.crypto.EncryptedCredential;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static io.saasforge.app.credential.releasetarget.ReleaseTargetCredentialSlots.PURPOSE;
import static io.saasforge.app.credential.releasetarget.ReleaseTargetCredentialSlots.TYPE;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.failure;

public final class ReleaseTargetCredentialAdoptionFactory implements CredentialAdoptionSource.Factory {
    static final String KEYRING = "SAASFORGE_METADATA_RELEASE_LEGACY_KEYS";

    @Override public String batchCode() { return TYPE; }

    @Override public CredentialAdoptionSource create(Function<String, String> environment) {
        return new Source(environment, new ThreadLocal<>());
    }

    private record Legacy(TargetRecord target, String registeredAppCode, String ciphertext, String nonce, String keyVersion) {
        CredentialScope scope() { return CredentialScope.app(target.appId()); }

        CredentialAdoptionSource.Authorization authorization() {
            HttpReleaseTransport.validateBaseUri(target.serviceBaseUri(), true);
            String sourceRevision = "v" + target.versionNo() + "-" + Sha256Digests.framed(
                    target.targetCode(), target.targetEnvironmentId(), target.targetAppCode(), target.serviceBaseUri().toASCIIString(),
                    target.status(), ciphertext, nonce, keyVersion);
            return new CredentialAdoptionSource.Authorization(
                    new CredentialAdoptionSource.SourceCoordinate(TYPE, scope(), target.id(), null, null, sourceRevision),
                    CredentialAdoptionSource.MaterialOrigin.ENCRYPTED_RECORD, scope(),
                    new CredentialAdoptionSource.BindingPlan(scope(), TYPE, PURPOSE, ReleaseTargetCredentialSlots.policy(target),
                            CredentialAuthenticationScheme.API_KEY, 1, true));
        }

        boolean hasIdentity() {
            return target.targetAppCode().equals(registeredAppCode)
                    && !ciphertext.isBlank() && !nonce.isBlank() && keyVersion.matches("[A-Za-z0-9._-]{1,64}");
        }

        CredentialConsumerRef consumer() { return new CredentialConsumerRef(TYPE, target.id()); }

        @Override public String toString() { return "LegacyReleaseTarget[REDACTED]"; }
    }

    private record NetworkEvidence(Set<CredentialAdoptionSource.Authorization> approved, long expiresAt) {
        boolean permits(CredentialAdoptionSource.Authorization authorization) {
            return System.nanoTime() - expiresAt < 0 && approved.contains(authorization);
        }
    }

    private record Source(Function<String, String> environment, ThreadLocal<NetworkEvidence> network) implements CredentialAdoptionSource {
        @Override public String batchCode() { return TYPE; }
        @Override public String stageVersion() { return ReleaseTargetCredentialSlots.STAGE; }

        @Override public InventoryPreparation prepareInventory(JdbcTemplate jdbc) {
            var approved = new HashSet<Authorization>();
            var endpoints = new HashMap<URI, Boolean>();
            boolean allowLoopback = "true".equals(environment.apply("SAASFORGE_METADATA_RELEASE_LEGACY_ALLOW_LOOPBACK"));
            long cutoff = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            try {
                if (Boolean.TRUE.equals(jdbc.queryForObject("select to_regclass('metadata_release_target') is not null", Boolean.class))) {
                    for (var source : legacy(jdbc, null)) {
                        if (endpoints.computeIfAbsent(source.target().serviceBaseUri(),
                                endpoint -> allowed(endpoint, allowLoopback, cutoff))) approved.add(source.authorization());
                    }
                }
            } catch (RuntimeException invalid) {
                approved.clear();
            }
            network.set(new NetworkEvidence(Set.copyOf(approved), System.nanoTime() + Duration.ofMinutes(2).toNanos()));
            return network::remove;
        }

        private static boolean allowed(URI endpoint, boolean allowLoopback, long cutoff) {
            long remaining = cutoff - System.nanoTime();
            if (remaining <= 0) return false;
            try {
                HttpReleaseTransport.approvedAddresses(endpoint, allowLoopback,
                        Duration.ofNanos(Math.min(remaining, Duration.ofSeconds(2).toNanos())), BoundedDnsLookup::resolve);
                return true;
            } catch (RuntimeException unavailable) {
                return false;
            }
        }

        @Override public List<InventoryItem> inventory(JdbcTemplate jdbc) {
            return legacy(jdbc, null).stream().map(item -> {
                var authorization = item.authorization();
                requireNetwork(authorization);
                return new InventoryItem(authorization, item.hasIdentity());
            }).toList();
        }

        private void requireNetwork(Authorization authorization) {
            var evidence = network.get();
            if (evidence == null || !evidence.permits(authorization)) throw failure("RELEASE_LEGACY_TARGET_UNAVAILABLE");
        }

        @Override public void lockInventory(JdbcTemplate jdbc) {
            jdbc.execute("""
                    lock table sys_app,metadata_release_target,metadata_release_promotion,metadata_release_target_credential,
                        metadata_release_credential_dispatch in share row exclusive mode
                    """);
        }

        @Override public boolean quiescent(JdbcTemplate jdbc) {
            // Predecessor calls are synchronous. The external maintenance proof requires the old process to be drained.
            // A SENDING row without a receipt is an original recovery identity and remains eligible for lookup.
            return !Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists(select 1 from metadata_release_promotion p
                        left join metadata_release_target t on t.id=p.target_id and t.app_id=p.app_id
                        where t.id is null or t.target_environment_id<>p.target_environment_id)
                    or exists(select 1 from metadata_release_target_credential where state='STAGED')
                    """, Boolean.class));
        }

        @Override public CredentialMaterial readMaterial(JdbcTemplate jdbc, Authorization authorization) {
            requireNetwork(authorization);
            var source = exact(jdbc, authorization);
            byte[] key = oldKey(source.keyVersion());
            byte[] plaintext = null;
            try {
                var cipher = new AesGcmCredentialCipher(Map.of(source.keyVersion(), key), source.keyVersion(), new SecureRandom());
                byte[] aad = ("metadata-release-target:" + source.target().appId() + ":" + source.target().targetCode())
                        .getBytes(StandardCharsets.UTF_8);
                plaintext = cipher.decrypt(aad, new EncryptedCredential(source.ciphertext(), source.nonce(), source.keyVersion()));
                String material = new String(plaintext, StandardCharsets.UTF_8);
                if (material.length() > 4096 || !material.equals(material.trim())
                        || material.chars().anyMatch(value -> value < 32 || value > 126)) throw failure("RELEASE_LEGACY_MATERIAL_INVALID");
                return new CredentialMaterial.ApiKey(material);
            } catch (RuntimeException invalid) {
                throw failure("RELEASE_LEGACY_MATERIAL_INVALID");
            } finally {
                Arrays.fill(key, (byte) 0);
                if (plaintext != null) Arrays.fill(plaintext, (byte) 0);
            }
        }

        @Override public CredentialConsumerRef consumer(JdbcTemplate jdbc, Authorization authorization) {
            return exact(jdbc, authorization).consumer();
        }

        @Override public void attachBinding(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding) {
            var source = exact(jdbc, authorization);
            var target = source.target();
            new ReleaseTargetCredentialSlots(jdbc).requireCredentialDestination(target, binding.credentialId());
            if (!matches(source, binding) || jdbc.update("""
                    insert into metadata_release_target_credential
                        (id,app_id,target_id,target_code,target_environment_id,target_app_code,service_base_url,security_revision,
                         binding_id,selected_credential_id,selected_material_version,state,migration_execution_reference,created_at)
                    values (?,?,?,?,?,?,?,?,?,?,1,'IMPORTING',?,?) on conflict do nothing
                    """, source.consumer().id(), target.appId(), target.id(), target.targetCode(), target.targetEnvironmentId(),
                    target.targetAppCode(), target.serviceBaseUri().toASCIIString(), target.versionNo(), binding.id(), binding.credentialId(),
                    binding.boundBy().executionReference(), Timestamp.from(binding.boundAt())) != 1) {
                throw failure("RELEASE_LEGACY_BINDING_MISMATCH");
            }
        }

        @Override public boolean bindingMatches(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding) {
            var source = exact(jdbc, authorization);
            var target = source.target();
            new ReleaseTargetCredentialSlots(jdbc).requireCredentialDestination(target, binding.credentialId());
            return matches(source, binding) && Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists(select 1 from metadata_release_target_credential
                        where id=? and app_id=? and target_id=? and target_code=? and target_environment_id=? and target_app_code=?
                            and service_base_url=? and security_revision=? and binding_id=? and selected_credential_id=?
                            and selected_material_version=1 and state='IMPORTING' and migration_execution_reference=?)
                    """, Boolean.class, source.consumer().id(), target.appId(), target.id(), target.targetCode(),
                    target.targetEnvironmentId(), target.targetAppCode(), target.serviceBaseUri().toASCIIString(),
                    target.versionNo(), binding.id(), binding.credentialId(), binding.boundBy().executionReference()));
        }

        @Override public boolean retireStagedBinding(JdbcTemplate jdbc, SourceCoordinate source, CredentialBinding binding) {
            return source.kind().equals(TYPE) && source.owner().equals(binding.scope())
                    && source.owner().equals(binding.consumerScope()) && PURPOSE.equals(binding.purpose())
                    && new CredentialConsumerRef(TYPE, source.resourceId()).equals(binding.consumer()) && jdbc.update("""
                            delete from metadata_release_target_credential
                            where id=? and target_id=? and app_id=? and state='IMPORTING' and binding_id=?
                            """, binding.consumer().id(), source.resourceId(), source.owner().appId(), binding.id()) == 1;
        }

        @Override public void finishCutover(JdbcTemplate jdbc) {
            for (var source : legacy(jdbc, null)) {
                requireNetwork(source.authorization());
                var target = source.target();
                Long slotId = source.consumer().id();
                if (jdbc.update("""
                        update metadata_release_target_credential set state='ACTIVE'
                        where id=? and app_id=? and target_id=? and security_revision=? and state='IMPORTING'
                            and binding_id is not null and selected_credential_id is not null
                        """, slotId, target.appId(), target.id(), target.versionNo()) != 1
                        || jdbc.update("""
                        update metadata_release_target set credential_slot_id=?,credential_ciphertext=null,credential_nonce=null,credential_key_version=null
                        where app_id=? and id=? and version_no=? and credential_slot_id is null and status='ACTIVE'
                            and credential_ciphertext=? and credential_nonce=? and credential_key_version=?
                        """, slotId, target.appId(), target.id(), target.versionNo(),
                            source.ciphertext(), source.nonce(), source.keyVersion()) != 1) throw failure("RELEASE_LEGACY_SOURCE_CHANGED");
                jdbc.update("""
                        update metadata_release_promotion set credential_slot_id=?, legacy_receipt_only=true
                        where app_id=? and target_id=? and target_environment_id=? and credential_slot_id is null
                        """, slotId, target.appId(), target.id(), target.targetEnvironmentId());
            }
        }

        private byte[] oldKey(String version) {
            try {
                var encoded = environment.apply(KEYRING);
                if (encoded == null || encoded.length() > 65536) throw failure("RELEASE_LEGACY_KEY_UNAVAILABLE");
                var node = CredentialConsumerAdoptionCommand.JSON.readTree(encoded);
                if (!node.isObject() || node.size() > 100 || !node.path(version).isString()) throw failure("RELEASE_LEGACY_KEY_UNAVAILABLE");
                return Base64.getDecoder().decode(node.path(version).textValue());
            } catch (RuntimeException invalid) {
                throw failure("RELEASE_LEGACY_KEY_UNAVAILABLE");
            }
        }

        private static boolean matches(Legacy source, CredentialBinding binding) {
            return source.scope().equals(binding.scope()) && source.scope().equals(binding.consumerScope())
                    && source.consumer().equals(binding.consumer()) && PURPOSE.equals(binding.purpose())
                    && CredentialAuthenticationScheme.API_KEY == binding.scheme() && Long.valueOf(1).equals(binding.fixedMaterialVersion())
                    && ReleaseTargetCredentialSlots.policy(source.target()).equals(binding.consumerPolicy());
        }

        private static Legacy exact(JdbcTemplate jdbc, Authorization authorization) {
            return legacy(jdbc, authorization.source()).stream()
                    .filter(source -> source.hasIdentity() && source.authorization().equals(authorization))
                    .findFirst().orElseThrow(() -> failure("RELEASE_LEGACY_SOURCE_CHANGED"));
        }

        private static List<Legacy> legacy(JdbcTemplate jdbc, SourceCoordinate exact) {
            return jdbc.query("""
                    select t.id,t.app_id,t.target_code,t.target_environment_id,t.target_app_code,t.service_base_url,
                        t.version_no,t.status,t.credential_ciphertext,t.credential_nonce,t.credential_key_version,a.app_code
                    from metadata_release_target t left join sys_app a on a.id=t.app_id
                    where t.status='ACTIVE' and t.credential_ciphertext is not null
                    """ + (exact == null ? " order by t.app_id,t.id" : " and t.app_id=? and t.id=?"),
                    (row, index) -> new Legacy(new TargetRecord(row.getLong(1), row.getLong(2), row.getString(3), row.getString(4),
                            row.getString(5), URI.create(row.getString(6)), row.getString(8), row.getLong(7)),
                            row.getString(12), row.getString(9), row.getString(10), row.getString(11)),
                    exact == null ? new Object[0] : new Object[] {exact.owner().appId(), exact.resourceId()});
        }
    }
}

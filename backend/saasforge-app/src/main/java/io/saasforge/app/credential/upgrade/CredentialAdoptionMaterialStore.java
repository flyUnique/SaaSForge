package io.saasforge.app.credential.upgrade;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import io.saasforge.app.credential.upgrade.CredentialAdoptionFacts.Entry;
import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.Authorization;
import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.BindingPlan;
import io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.ImportPermit;
import io.saasforge.credential.adapter.crypto.CredentialMaterialCodec;
import io.saasforge.credential.adapter.crypto.CredentialTlsIdentityFactory;
import io.saasforge.credential.adapter.crypto.KeyringCredentialCipher;
import io.saasforge.credential.adapter.crypto.TypedCredentialMaterialValidator;
import io.saasforge.credential.adapter.maintenance.JdbcCredentialEnvelopeStore;
import io.saasforge.credential.adapter.maintenance.TrackedCredentialCipher;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialActionMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialBindingMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialRecordMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialSecretMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialUseLogMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialVersionMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.MybatisCredentialBindingRepository;
import io.saasforge.credential.adapter.persistence.mybatis.credential.MybatisCredentialRepository;
import io.saasforge.credential.core.model.CredentialActionType;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialPurpose;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialBindingPreparation;
import io.saasforge.credential.core.service.CredentialRecordPreparation;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.credential.port.CredentialCipherPort;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.security.crypto.EncryptedCredential;
import org.apache.ibatis.logging.nologging.NoLoggingImpl;
import org.apache.ibatis.mapping.Environment;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.core.JdbcTemplate;

import java.security.MessageDigest;
import java.time.Clock;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.JSON;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.failure;

/** Current-schema persistence constructed only in the offline command. */
final class CredentialAdoptionMaterialStore {
    private final CredentialMaterialCodec codec = new CredentialMaterialCodec(JSON);
    private final CredentialCipherPort cipher;
    private final CredentialRepository records;
    private final CredentialBindingRepository bindings;
    private final CredentialRecordPreparation preparation;
    private final Supplier<Long> ids;
    private final Clock clock;

    CredentialAdoptionMaterialStore(JdbcTemplate jdbc, CredentialUnitOfWork transactions, Map<String, String> keyring,
            String activeKey, Clock clock, Supplier<Long> ids) {
        this.ids = ids;
        this.clock = clock;
        var envelopes = new JdbcCredentialEnvelopeStore(jdbc);
        var keys = new HashMap<String, byte[]>();
        try {
            keyring.forEach((version, encoded) -> keys.put(version, Base64.getDecoder().decode(encoded)));
            var keyringCipher = keys.isEmpty() ? KeyringCredentialCipher.unavailable() : new KeyringCredentialCipher(keys, activeKey);
            cipher = new TrackedCredentialCipher(keyringCipher, envelopes, transactions);
        } finally {
            keys.values().forEach(key -> Arrays.fill(key, (byte) 0));
        }

        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.setLogImpl(NoLoggingImpl.class);
        configuration.setEnvironment(new Environment("credential-consumer-adoption", new SpringManagedTransactionFactory(),
                Objects.requireNonNull(jdbc.getDataSource())));
        for (Class<?> mapper : List.of(CredentialRecordMapper.class, CredentialVersionMapper.class, CredentialSecretMapper.class,
                CredentialActionMapper.class, CredentialBindingMapper.class, CredentialUseLogMapper.class)) {
            configuration.addMapper(mapper);
        }
        var sql = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(configuration));
        boolean signingKeyLengthAvailable = Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from pg_attribute where attrelid=to_regclass('credential_version')
                    and attname='symmetric_signing_key_bytes' and not attisdropped)
                """, Boolean.class));
        boolean cloudVendorAvailable = Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from pg_attribute where attrelid=to_regclass('credential_version')
                    and attname='cloud_vendor' and not attisdropped)
                """, Boolean.class));
        records = new MybatisCredentialRepository(sql.getMapper(CredentialRecordMapper.class),
                sql.getMapper(CredentialVersionMapper.class), sql.getMapper(CredentialSecretMapper.class),
                sql.getMapper(CredentialActionMapper.class), envelopes, signingKeyLengthAvailable, cloudVendorAvailable);
        bindings = new MybatisCredentialBindingRepository(sql.getMapper(CredentialBindingMapper.class),
                sql.getMapper(CredentialUseLogMapper.class), JSON);
        preparation = new CredentialRecordPreparation(cipher, codec,
                new TypedCredentialMaterialValidator(new CredentialTlsIdentityFactory(clock)), ids);
    }

    CredentialBinding create(ImportPermit permit, CredentialConsumerRef consumer, CredentialMaterial material) {
        var grant = permit.authorization();
        var plan = grant.binding();
        if (!consumer.type().equals(plan.consumerType())) throw failure("CONSUMER_MISMATCH");
        String code = "adopt-" + permit.attemptId() + "-" + permit.authorizationDigest();
        var command = new CreateCredentialCommand(grant.targetScope(), code, code, material, null);
        var facts = preparation.validateCreation(command);
        if (records.findByCode(grant.targetScope(), code).isPresent()) throw failure("TARGET_CHANGED");
        var prepared = preparation.prepare(command, permit.actor(), plan.materialVersion(), CredentialActionType.IMPORT,
                facts, clock.instant());
        records.insert(prepared.record(), prepared.version(), prepared.secret(), prepared.action());
        var bind = new BindCredentialCommand(grant.targetScope(), prepared.record().id(), plan.consumerScope(), consumer,
                plan.purpose(), plan.policy(), plan.scheme(), fixedVersion(plan));
        var binding = CredentialBindingPreparation.scoped(bind, records, bindings, permit.actor(), ids, clock);
        bindings.insert(binding);
        return binding;
    }

    byte[] openLegacyEnvelope(CredentialScope scope, Long resourceId, long generation, String type,
            EncryptedCredential envelope) {
        return cipher.decrypt(scope, resourceId, generation, type, CredentialPurpose.LONG_TERM, envelope);
    }

    CredentialBinding verify(Authorization grant, long credentialId, long bindingId, long bindingGeneration,
            CredentialConsumerRef consumer, CredentialMaterial material, String importedBy) {
        var actor = MetadataMaintenanceActor.system(importedBy);
        var scope = grant.targetScope();
        var plan = grant.binding();
        var root = records.findForUpdate(scope, credentialId).orElseThrow(() -> failure("TARGET_CHANGED"));
        var binding = bindings.findForUpdate(scope, bindingId).orElseThrow(() -> failure("TARGET_CHANGED"));
        if (root.status() != CredentialStatus.ACTIVE || root.kind() != plan.scheme().kind()
                || root.currentVersion() != plan.materialVersion() || root.versionNo() != 0
                || !root.createdBy().equals(actor)
                || root.expiresAt() != null && !root.expiresAt().isAfter(clock.instant())
                || binding.status() != CredentialBinding.Status.ACTIVE || binding.versionNo() != 0
                || binding.policyGeneration() != root.policyGeneration()
                || !exactBinding(binding, plan, credentialId, bindingGeneration, consumer, actor)) {
            throw failure("TARGET_CHANGED");
        }
        var version = records.version(scope, credentialId, plan.materialVersion()).orElseThrow(() -> failure("TARGET_CHANGED"));
        var secret = records.secret(scope, credentialId, plan.materialVersion()).orElseThrow(() -> failure("TARGET_CHANGED"));
        if (!version.id().equals(secret.versionId())
                || version.kind() != root.kind() || !Objects.equals(version.expiresAt(), root.expiresAt())) {
            throw failure("TARGET_CHANGED");
        }
        byte[] expected = codec.encode(material);
        try {
            byte[] actual = cipher.decrypt(scope, credentialId, root.currentVersion(), root.kind().name(),
                    CredentialPurpose.LONG_TERM, secret.envelope());
            try {
                if (!MessageDigest.isEqual(expected, actual)) throw failure("MATERIAL_CHANGED");
            } finally {
                Arrays.fill(actual, (byte) 0);
            }
        } finally {
            Arrays.fill(expected, (byte) 0);
        }
        return binding;
    }

    void retireStagedBinding(Entry entry, BindingPlan plan, MetadataMaintenanceActor actor,
            Predicate<CredentialBinding> detachNativeLink) {
        records.findForUpdate(entry.targetScope(), entry.credentialId()).orElseThrow(() -> failure("TARGET_CHANGED"));
        var binding = bindings.findForUpdate(entry.targetScope(), entry.bindingId())
                .orElseThrow(() -> failure("TARGET_CHANGED"));
        if (!exactBinding(binding, plan, entry.credentialId(), entry.bindingGeneration(), entry.consumer(),
                MetadataMaintenanceActor.system(entry.importedBy()))) {
            throw failure("TARGET_CHANGED");
        }
        if (!detachNativeLink.test(binding)) throw failure("STAGED_BINDING_RETIRE_DENIED");
        if (binding.status() == CredentialBinding.Status.ACTIVE
                && !bindings.unbind(binding.unbind(actor, clock.instant()), binding.versionNo())) {
            throw failure("TARGET_CHANGED");
        }
    }

    private static boolean exactBinding(CredentialBinding binding, BindingPlan plan, long credentialId, long generation,
            CredentialConsumerRef consumer, MetadataMaintenanceActor actor) {
        return binding.boundBy().equals(actor) && binding.credentialId().equals(credentialId)
                && binding.consumer().equals(consumer) && binding.consumer().type().equals(plan.consumerType())
                && binding.consumerScope().equals(plan.consumerScope()) && binding.purpose().equals(plan.purpose())
                && plan.policy().equals(binding.consumerPolicy()) && binding.scheme() == plan.scheme()
                && Objects.equals(binding.fixedMaterialVersion(), fixedVersion(plan))
                && binding.bindingGeneration() == generation;
    }

    private static Long fixedVersion(CredentialAdoptionSource.BindingPlan plan) {
        return plan.pinVersion() ? plan.materialVersion() : null;
    }
}

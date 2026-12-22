package io.saasforge.credential.adapter.persistence.mybatis.credential;

import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.common.persistence.SqlConstraintViolations;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialTarget;
import io.saasforge.credential.core.model.CredentialUseLog;
import io.saasforge.credential.core.model.CredentialValues;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.PrincipalType;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class MybatisCredentialBindingRepository implements CredentialBindingRepository {
    private final CredentialBindingMapper bindings;
    private final CredentialUseLogMapper logs;
    private final ObjectMapper json;

    public MybatisCredentialBindingRepository(CredentialBindingMapper bindings, CredentialUseLogMapper logs, ObjectMapper json) {
        this.bindings = Objects.requireNonNull(bindings);
        this.logs = Objects.requireNonNull(logs);
        this.json = Objects.requireNonNull(json);
    }

    @Override public Optional<CredentialBinding> find(CredentialScope scope, Long id) {
        return Optional.ofNullable(bindings.selectOne(scoped(Wrappers.<CredentialBindingEntity>query(), scope, "")
                .eq("id", CredentialValues.id(id)))).map(this::domain);
    }

    @Override public Optional<CredentialBinding> findActiveConsumer(CredentialScope scope, CredentialConsumerRef consumer, String purpose) {
        var matches = bindings.selectList(scoped(Wrappers.<CredentialBindingEntity>query(), scope, "consumer_")
                .eq("consumer_type", consumer.type()).eq("consumer_id", consumer.id()).eq("use_purpose", purpose)
                .eq("status", "ACTIVE").last("LIMIT 2"));
        if (matches.size() > 1) throw new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_CONSUMER_BINDING_AMBIGUOUS");
        return matches.stream().findFirst().map(this::domain);
    }

    @Override public Optional<CredentialBinding> findForUpdate(CredentialScope scope, Long id) {
        requireTransaction();
        return Optional.ofNullable(bindings.selectOne(scoped(Wrappers.<CredentialBindingEntity>query(), scope, "")
                .eq("id", CredentialValues.id(id)).last("FOR UPDATE"))).map(this::domain);
    }

    @Override public List<CredentialBinding> forCredential(CredentialScope scope, Long credentialId) {
        return bindings.selectList(scoped(Wrappers.<CredentialBindingEntity>query(), scope, "")
                .eq("credential_id", CredentialValues.id(credentialId)).orderByDesc("bound_at", "id"))
                .stream().map(this::domain).toList();
    }

    @Override public long lastGeneration(CredentialScope consumerScope, CredentialConsumerRef consumer,
            String purpose, CredentialTarget target) {
        var last = bindings.selectOne(scoped(Wrappers.<CredentialBindingEntity>query(), consumerScope, "consumer_")
                .select("binding_generation")
                .eq("consumer_type", consumer.type()).eq("consumer_id", consumer.id()).eq("use_purpose", purpose)
                .eq("target_kind", target.kind().name()).eq("target_identity", target.identity())
                .orderByDesc("binding_generation").last("LIMIT 1"));
        return last == null ? 0 : last.getBindingGeneration();
    }

    @Override public boolean hasActivePin(CredentialScope scope, Long credentialId, long materialVersion) {
        requireTransaction();
        return bindings.exists(scoped(Wrappers.<CredentialBindingEntity>query(), scope, "")
                .eq("credential_id", CredentialValues.id(credentialId)).eq("status", "ACTIVE")
                .eq("fixed_material_version", CredentialValues.positiveVersion(materialVersion)));
    }

    private static <W extends AbstractWrapper<CredentialBindingEntity, String, W>> W scoped(W query, CredentialScope scope,
            String prefix) {
        query.eq(prefix + "owner_scope", scope.ownerScope().name());
        if (scope.appId() == null) query.isNull(prefix + "app_id");
        else query.eq(prefix + "app_id", scope.appId());
        if (scope.tenantId() == null) query.isNull(prefix + "tenant_id");
        else query.eq(prefix + "tenant_id", scope.tenantId());
        return query;
    }

    @Override public void insert(CredentialBinding binding) {
        requireTransaction();
        var entity = new CredentialBindingEntity();
        entity.setId(binding.id());
        entity.setAppId(binding.scope().appId());
        entity.setTenantId(binding.scope().tenantId());
        entity.setOwnerScope(binding.scope().ownerScope().name());
        entity.setConsumerOwnerScope(binding.consumerScope().ownerScope().name());
        entity.setConsumerAppId(binding.consumerScope().appId());
        entity.setConsumerTenantId(binding.consumerScope().tenantId());
        entity.setCredentialId(binding.credentialId());
        entity.setConsumerType(binding.consumer().type());
        entity.setConsumerId(binding.consumer().id());
        entity.setUsePurpose(binding.purpose());
        entity.setTargetOrigin(binding.targetOrigin());
        entity.setTargetKind(binding.target().kind().name());
        entity.setTargetIdentity(binding.target().identity());
        if (binding.scoped()) {
            entity.setConsumerPolicyRevision(binding.consumerPolicy().revision());
            entity.setSecurityConfigurationDigest(binding.consumerPolicy().securityConfigurationDigest());
        }
        entity.setFixedMaterialVersion(binding.fixedMaterialVersion());
        entity.setAuthenticationScheme(binding.scheme().name());
        entity.setPolicyGeneration(binding.policyGeneration());
        entity.setBindingGeneration(binding.bindingGeneration());
        entity.setOauthConnectionId(binding.oauthConnectionId());
        entity.setAllowedScopes(json.writeValueAsString(binding.allowedScopes().stream().sorted().toList()));
        entity.setAudience(binding.audience());
        entity.setStatus(binding.status().name());
        entity.setVersionNo(binding.versionNo());
        entity.setBoundByType(binding.boundBy().type().name());
        entity.setBoundById(binding.boundBy().id());
        entity.setBoundExecutionReference(binding.boundBy().executionReference());
        entity.setBoundAt(binding.boundAt());
        if (binding.status() != CredentialBinding.Status.ACTIVE) {
            throw new IllegalArgumentException("CREDENTIAL_NEW_BINDING_INACTIVE");
        }
        try {
            bindings.insert(entity);
        } catch (DuplicateKeyException ex) {
            String index = switch (binding.consumerScope().ownerScope()) {
                case TENANT -> "uk_credential_active_consumer_binding";
                case APP -> "uk_credential_active_app_consumer_binding";
                case GLOBAL -> "uk_credential_active_global_consumer_binding";
            };
            if (SqlConstraintViolations.isUniqueConstraint(ex, index)) {
                throw new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_BINDING_EXISTS");
            }
            throw ex;
        }
    }

    @Override public boolean unbind(CredentialBinding binding, long expectedVersion) {
        requireTransaction();
        if (binding.status() != CredentialBinding.Status.UNBOUND || binding.versionNo() != Math.addExact(expectedVersion, 1)) {
            throw new IllegalArgumentException("CREDENTIAL_UNBIND_FACT_INVALID");
        }
        return bindings.update(null, scoped(Wrappers.<CredentialBindingEntity>update(), binding.scope(), "")
                .eq("id", binding.id()).eq("credential_id", binding.credentialId())
                .eq("version_no", expectedVersion).eq("status", "ACTIVE")
                .set("status", "UNBOUND").set("version_no", binding.versionNo())
                .set("unbound_by_type", binding.unboundBy().type().name()).set("unbound_by_id", binding.unboundBy().id())
                .set("unbound_execution_reference", binding.unboundBy().executionReference()).set("unbound_at", binding.unboundAt())) == 1;
    }

    @Override public void appendUseLog(CredentialUseLog log) {
        requireTransaction();
        var entity = new CredentialUseLogEntity();
        entity.setId(log.id());
        entity.setAppId(log.scope().appId());
        entity.setTenantId(log.scope().tenantId());
        entity.setOwnerScope(log.scope().ownerScope().name());
        entity.setConsumerOwnerScope(log.consumerScope().ownerScope().name());
        entity.setConsumerAppId(log.consumerScope().appId());
        entity.setConsumerTenantId(log.consumerScope().tenantId());
        entity.setExecutionScope(log.executionScope().name());
        entity.setSourceAppId(log.sourceAppId());
        entity.setExecutionTenantId(log.executionTenantId());
        entity.setCredentialId(log.credentialId());
        entity.setMaterialVersion(log.materialVersion());
        entity.setBindingId(log.bindingId());
        entity.setBindingGeneration(log.bindingGeneration());
        entity.setPermitId(log.permitId());
        entity.setConsumerType(log.consumer().type());
        entity.setConsumerId(log.consumer().id());
        entity.setAdmissionPhase(log.phase());
        entity.setOutcomeCode(log.outcomeCode());
        entity.setActorType(log.actor().type().name());
        entity.setActorId(log.actor().id());
        entity.setExecutionReference(log.executionReference());
        entity.setOccurredAt(log.occurredAt());
        logs.insert(entity);
    }

    private CredentialBinding domain(CredentialBindingEntity row) {
        var scope = new CredentialScope(MetadataScope.valueOf(row.getOwnerScope()), row.getAppId(), row.getTenantId());
        var consumerScope = new CredentialScope(MetadataScope.valueOf(row.getConsumerOwnerScope()), row.getConsumerAppId(),
                row.getConsumerTenantId());
        var scheme = CredentialAuthenticationScheme.valueOf(row.getAuthenticationScheme());
        var target = CredentialTarget.fromBinding(CredentialTarget.Kind.valueOf(row.getTargetKind()), row.getTargetIdentity(), scheme);
        var policy = row.getConsumerPolicyRevision() == null ? null
                : new CredentialConsumerPolicy(target, row.getConsumerPolicyRevision(), row.getSecurityConfigurationDigest());
        return new CredentialBinding(row.getId(), scope, row.getCredentialId(),
                new CredentialConsumerRef(row.getConsumerType(), row.getConsumerId()), row.getUsePurpose(), target,
                scheme, row.getPolicyGeneration(), row.getBindingGeneration(),
                row.getOauthConnectionId(), json.readValue(row.getAllowedScopes(), new TypeReference<Set<String>>() { }), row.getAudience(),
                CredentialBinding.Status.valueOf(row.getStatus()), row.getVersionNo(),
                new MetadataMaintenanceActor(PrincipalType.valueOf(row.getBoundByType()), row.getBoundById(), row.getBoundExecutionReference()),
                row.getBoundAt(), row.getUnboundByType() == null ? null : new MetadataMaintenanceActor(
                        PrincipalType.valueOf(row.getUnboundByType()), row.getUnboundById(), row.getUnboundExecutionReference()), row.getUnboundAt(),
                consumerScope, policy, row.getFixedMaterialVersion());
    }

    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("CREDENTIAL_TRANSACTION_REQUIRED");
        }
    }
}

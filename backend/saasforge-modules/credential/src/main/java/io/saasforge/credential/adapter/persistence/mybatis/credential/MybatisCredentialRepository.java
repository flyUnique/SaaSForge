package io.saasforge.credential.adapter.persistence.mybatis.credential;

import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.saasforge.common.persistence.SqlConstraintViolations;
import io.saasforge.credential.core.model.CredentialAction;
import io.saasforge.credential.core.model.CredentialKind;
import io.saasforge.credential.core.model.CredentialPage;
import io.saasforge.credential.core.model.CredentialQuery;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialSecret;
import io.saasforge.credential.core.model.CredentialValues;
import io.saasforge.credential.core.model.CredentialVersion;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.error.ErrorType;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisCredentialRepository implements CredentialRepository {
    private final io.saasforge.credential.port.CredentialEnvelopeStore envelopes;
    private final CredentialRecordMapper records;
    private final CredentialVersionMapper versions;
    private final CredentialSecretMapper secrets;
    private final CredentialActionMapper actions;
    private final boolean signingKeyLengthAvailable;
    private final boolean cloudVendorAvailable;

    public MybatisCredentialRepository(CredentialRecordMapper records, CredentialVersionMapper versions,
            CredentialSecretMapper secrets, CredentialActionMapper actions, io.saasforge.credential.port.CredentialEnvelopeStore envelopes) {
        this(records, versions, secrets, actions, envelopes, true, true);
    }

    /** The offline adopter can open a fixed checkpoint before this fact was introduced. */
    public MybatisCredentialRepository(CredentialRecordMapper records, CredentialVersionMapper versions,
            CredentialSecretMapper secrets, CredentialActionMapper actions,
            io.saasforge.credential.port.CredentialEnvelopeStore envelopes, boolean signingKeyLengthAvailable) {
        this(records, versions, secrets, actions, envelopes, signingKeyLengthAvailable, false);
    }

    public MybatisCredentialRepository(CredentialRecordMapper records, CredentialVersionMapper versions,
            CredentialSecretMapper secrets, CredentialActionMapper actions,
            io.saasforge.credential.port.CredentialEnvelopeStore envelopes, boolean signingKeyLengthAvailable,
            boolean cloudVendorAvailable) {
        this.signingKeyLengthAvailable = signingKeyLengthAvailable;
        this.cloudVendorAvailable = cloudVendorAvailable;
        this.envelopes=Objects.requireNonNull(envelopes);
        this.records = Objects.requireNonNull(records);
        this.versions = Objects.requireNonNull(versions);
        this.secrets = Objects.requireNonNull(secrets);
        this.actions = Objects.requireNonNull(actions);
    }

    @Override
    public Optional<CredentialRecord> find(CredentialScope scope, Long id) {
        Objects.requireNonNull(scope, "scope");
        return Optional.ofNullable(records.selectOne(recordQuery(scope).eq("id", CredentialValues.id(id))))
                .map(CredentialEntities::domain);
    }

    @Override
    public Optional<CredentialRecord> findForUpdate(CredentialScope scope, Long id) {
        requireTransaction();
        var row = records.selectOne(scoped(Wrappers.<CredentialRecordEntity>query(), scope)
                .eq("id", CredentialValues.id(id)).last("FOR UPDATE"));
        if (row == null) return Optional.empty();
        if (CredentialKind.CLOUD_ACCESS_KEY.name().equals(row.getKind())) {
            // Read the selected immutable version after acquiring the root lock. A statement waiting on a
            // concurrent rotation can lock the new root tuple while its earlier snapshot cannot see that version.
            var current = version(scope, id, row.getCurrentVersion())
                    .orElseThrow(() -> new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_VERSION_NOT_FOUND"));
            if (current.kind() != CredentialKind.CLOUD_ACCESS_KEY || !Objects.equals(row.getExpiresAt(), current.expiresAt())) {
                throw new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_VERSION_FACTS_MISMATCH");
            }
            row.setCloudVendor(current.materialFacts().cloudVendor().name());
        }
        return Optional.of(CredentialEntities.domain(row));
    }

    @Override
    public Optional<CredentialRecord> findByCode(CredentialScope scope, String code) {
        Objects.requireNonNull(scope, "scope");
        if (code == null || code.isBlank()) return Optional.empty();
        return Optional.ofNullable(records.selectOne(recordQuery(scope).eq("credential_code", code)))
                .map(CredentialEntities::domain);
    }

    @Override
    public CredentialPage page(CredentialQuery query) {
        var filter = recordQuery(query.scope());
        if (query.kind() != null) filter.eq("material_kind", query.kind().name());
        if (query.cloudVendor() != null) {
            if (!cloudVendorAvailable) return new CredentialPage(List.of(), 0, query.pageNo(), query.pageSize());
            filter.apply(cloudVendorProjection(query.scope()) + " = {0}", query.cloudVendor().name());
        }
        if (query.status() != null) filter.eq("status", query.status().name());
        if (query.keyword() != null) {
            filter.and(w -> w.like("credential_code", query.keyword()).or().like("credential_name", query.keyword()));
        }
        filter.orderByDesc("updated_at", "id");
        var page = records.selectPage(new Page<>(query.pageNo(), query.pageSize()), filter);
        return new CredentialPage(page.getRecords().stream().map(CredentialEntities::domain).toList(),
                page.getTotal(), query.pageNo(), query.pageSize());
    }

    @Override
    public void insert(CredentialRecord record, CredentialVersion version, CredentialSecret secret,
            CredentialAction action) {
        requireTransaction();
        requireAggregate(record, version, secret, action);
        envelopes.acquireKeyReadLease(secret.envelope().keyVersion());
        try {
            records.insert(CredentialEntities.entity(record));
        } catch (DuplicateKeyException ex) {
            String codeIndex = switch (record.scope().ownerScope()) {
                case TENANT -> "uk_credential_scope_code";
                case APP -> "uk_credential_app_code";
                case GLOBAL -> "uk_credential_global_code";
            };
            if (SqlConstraintViolations.isUniqueConstraint(ex, codeIndex)) {
                throw new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_CODE_EXISTS");
            }
            throw ex;
        }
        insertVersion(version);
        secrets.insert(CredentialEntities.entity(secret, action));
        actions.insert(CredentialEntities.entity(action));
    }

    @Override
    public boolean rotate(CredentialRecord record, long expectedVersion, CredentialVersion version,
            CredentialSecret secret, CredentialAction action) {
        requireAggregate(record, version, secret, action);
        envelopes.acquireKeyReadLease(secret.envelope().keyVersion());
        if (!update(record, expectedVersion, action)) return false;
        secrets.update(null, scoped(Wrappers.<CredentialSecretEntity>update(), record.scope())
                .eq("credential_id", record.id()).eq("material_version", record.currentVersion() - 1)
                .eq("material_state", "AVAILABLE").set("destroy_after", action.occurredAt().plusSeconds(86400))
                .set("write_execution_reference", "credential-rotation:" + version.id()).set("updated_at", action.occurredAt()));
        insertVersion(version);
        secrets.insert(CredentialEntities.entity(secret, action));
        return true;
    }

    @Override
    public boolean update(CredentialRecord record, long expectedVersion, CredentialAction action) {
        requireTransaction();
        if (!record.scope().equals(action.scope()) || !record.id().equals(action.credentialId())) {
            throw new IllegalArgumentException("CREDENTIAL_AGGREGATE_SCOPE_INVALID");
        }
        // Creation facts and stable identity are intentionally absent from the update set.
        int count = records.update(null, scoped(Wrappers.<CredentialRecordEntity>update(), record.scope())
                .eq("id", record.id()).eq("version_no", expectedVersion)
                .set("credential_name", record.name()).set("status", record.status().name())
                .set("current_version", record.currentVersion()).set("policy_generation", record.policyGeneration())
                .set("version_no", record.versionNo()).set("expires_at", record.expiresAt())
                .set("updated_by_type", record.updatedBy().type().name()).set("updated_by_id", record.updatedBy().id())
                .set("updated_execution_reference", record.updatedBy().executionReference()).set("updated_at", record.updatedAt()));
        if (count != 1) return false;
        actions.insert(CredentialEntities.entity(action));
        return true;
    }

    @Override
    public Optional<CredentialVersion> version(CredentialScope scope, Long id, long materialVersion) {
        return Optional.ofNullable(versions.selectOne(versionQuery(scope)
                .eq("credential_id", CredentialValues.id(id)).eq("material_version", CredentialValues.positiveVersion(materialVersion)))).map(CredentialEntities::domain);
    }

    @Override
    public List<CredentialVersion> versions(CredentialScope scope, Long id) {
        return versions.selectList(versionQuery(scope).eq("credential_id", CredentialValues.id(id)).orderByAsc("material_version"))
                .stream().map(CredentialEntities::domain).toList();
    }

    private QueryWrapper<CredentialRecordEntity> recordQuery(CredentialScope scope) {
        var query = Wrappers.<CredentialRecordEntity>query();
        if (cloudVendorAvailable) {
            query.select(TableInfoHelper.getTableInfo(CredentialRecordEntity.class).getAllSqlSelect(),
                    "case when credential.material_kind = 'CLOUD_ACCESS_KEY' then " + cloudVendorProjection(scope)
                            + " end as cloud_vendor");
        }
        return scoped(query, scope);
    }

    private static String cloudVendorProjection(CredentialScope scope) {
        // Each branch can use the existing partial unique index for that owner.
        String owner = switch (scope.ownerScope()) {
            case TENANT -> "v.owner_scope = 'TENANT' and v.app_id = credential.app_id and v.tenant_id = credential.tenant_id";
            case APP -> "v.owner_scope = 'APP' and v.app_id = credential.app_id and v.tenant_id is null";
            case GLOBAL -> "v.owner_scope = 'GLOBAL' and v.app_id is null and v.tenant_id is null";
        };
        return """
                (select v.cloud_vendor from credential_version v
                 where v.credential_id = credential.id and v.material_version = credential.current_version and
                """ + owner + ")";
    }

    private void insertVersion(CredentialVersion version) {
        var row = CredentialEntities.entity(version);
        if (signingKeyLengthAvailable) row.setSymmetricSigningKeyBytes(version.materialFacts().symmetricSigningKeyBytes());
        versions.insert(row);
    }

    private QueryWrapper<CredentialVersionEntity> versionQuery(CredentialScope scope) {
        var query = Wrappers.<CredentialVersionEntity>query();
        query.select(CredentialVersionEntity.class, field -> field.isSelect()
                || signingKeyLengthAvailable && "symmetricSigningKeyBytes".equals(field.getProperty())
                || cloudVendorAvailable && "cloudVendor".equals(field.getProperty()));
        return scoped(query, scope);
    }

    @Override
    public Optional<CredentialSecret> secret(CredentialScope scope, Long id, long materialVersion) {
        return Optional.ofNullable(secrets.selectOne(scoped(Wrappers.<CredentialSecretEntity>query(), scope).eq("credential_id", CredentialValues.id(id))
                .eq("material_version", CredentialValues.positiveVersion(materialVersion)).eq("material_state", "AVAILABLE")))
                .map(CredentialEntities::domain);
    }

    @Override
    public List<CredentialAction> actions(CredentialScope scope, Long id) {
        return actions.selectList(scoped(Wrappers.<CredentialActionEntity>query(), scope).eq("credential_id", CredentialValues.id(id)).orderByAsc("occurred_at", "id"))
                .stream().map(CredentialEntities::domain).toList();
    }

    private static <W extends AbstractWrapper<?, String, W>> W scoped(W wrapper, CredentialScope scope) {
        return switch (scope.ownerScope()) {
            case TENANT -> wrapper.apply("owner_scope = 'TENANT'").eq("app_id", scope.appId()).eq("tenant_id", scope.tenantId());
            case APP -> wrapper.apply("owner_scope = 'APP'").eq("app_id", scope.appId()).isNull("tenant_id");
            case GLOBAL -> wrapper.apply("owner_scope = 'GLOBAL'").isNull("app_id").isNull("tenant_id");
        };
    }

    static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("CREDENTIAL_TRANSACTION_REQUIRED");
        }
    }

    static void requireAggregate(CredentialRecord record, CredentialVersion version, CredentialSecret secret,
            CredentialAction action) {
        if (!record.scope().equals(version.scope()) || !record.scope().equals(secret.scope())
                || !record.scope().equals(action.scope()) || !record.id().equals(version.credentialId())
                || !record.id().equals(secret.credentialId()) || !record.id().equals(action.credentialId())
                || record.currentVersion() != version.materialVersion() || record.currentVersion() != secret.materialVersion()
                || !version.id().equals(secret.versionId()) || record.kind() != version.kind()
                || record.cloudVendor() != version.materialFacts().cloudVendor()) {
            throw new IllegalArgumentException("CREDENTIAL_AGGREGATE_SCOPE_INVALID");
        }
    }
}

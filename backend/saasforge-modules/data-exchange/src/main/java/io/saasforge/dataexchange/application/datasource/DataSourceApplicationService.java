package io.saasforge.dataexchange.application.datasource;

import io.saasforge.dataexchange.application.common.ExchangeConfigurationException;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.common.VersionView;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceConnectionTester;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.JdbcCredentialExecution;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.EncryptedCredentialEnvelope;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceTenantGrant;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.function.Supplier;

public class DataSourceApplicationService {

    private static final Logger log = LoggerFactory.getLogger(DataSourceApplicationService.class);

    private final ExchangeDataSourceRepository repository;
    private final Supplier<Long> idSupplier;
    private final Clock clock;
    private final ExchangeDataSourceConnectionTester connectionTester;
    private final DataSourceConfigurationRevisionService configurations;

    public DataSourceApplicationService(ExchangeDataSourceRepository repository, Supplier<Long> idSupplier, Clock clock) {
        this(repository, idSupplier, clock, null, null);
    }

    public DataSourceApplicationService(ExchangeDataSourceRepository repository, Supplier<Long> idSupplier, Clock clock,
            ExchangeDataSourceConnectionTester connectionTester, DataSourceConfigurationRevisionService configurations) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.connectionTester = connectionTester;
        this.configurations = configurations;
    }

    @Transactional
    public ExchangeDataSource create(SecurityContext context, CreateDataSourceCommand command) {
        requirePermission(context, ExchangePermissionCodes.DATA_SOURCE_CREATE);
        Objects.requireNonNull(command, "command");
        Instant now = clock.instant();
        Long tenantId = tenantIdForScope(context, command.scope());
        if (command.scope() == MetadataScope.APP) {
            java.util.Optional<ExchangeDataSource> existing =
                    repository.findAppSharedByCode(context.appId(), command.dataSourceCode());
            if (existing.isPresent()) {
                return existing.get();
            }
        }
        ExchangeDataSource dataSource = ExchangeDataSource.create(
                idSupplier.get(), context.appId(),
                command.dataSourceCode(),
                command.scope(),
                tenantId,
                now
        );
        repository.saveDataSource(context.appId(), dataSource);
        logResourceDecision(context, dataSource, "CREATE", now);
        return dataSource;
    }

    @Transactional(readOnly = true)
    public ExchangeDataSourcePage page(
            SecurityContext context,
            String keyword,
            Boolean enabled,
            int pageNo,
            int pageSize
    ) {
        requirePermission(context, ExchangePermissionCodes.DATA_SOURCE_READ);
        return repository.page(new ExchangeDataSourcePageQuery(
                context.appId(),
                context.tenantId(),
                keyword,
                enabled,
                pageNo,
                pageSize,
                context.isSuperAdmin()
        ));
    }

    @Transactional(readOnly = true)
    public ExchangeDataSource get(SecurityContext context, Long dataSourceId) {
        requirePermission(context, ExchangePermissionCodes.DATA_SOURCE_READ);
        return requireDataSource(context, dataSourceId);
    }

    @Transactional(readOnly = true)
    public java.util.Optional<VersionView> latestPendingReviewVersion(SecurityContext context, Long dataSourceId) {
        requirePermission(context, ExchangePermissionCodes.DATA_SOURCE_READ);
        ExchangeDataSource dataSource = requireDataSource(context, dataSourceId);
        return repository.findLatestPendingReviewVersion(context.appId(), dataSource.dataSourceId())
                .map(DataSourceApplicationService::view);
    }

    @Transactional(readOnly = true)
    public ExchangeDataSourceVersion getVersion(SecurityContext context, Long versionId) {
        return requireVersionDetail(context, versionId).version();
    }

    @Transactional(readOnly = true)
    public VersionDetail getVersionDetail(SecurityContext context, Long versionId) {
        var selected = requireVersionDetail(context, versionId);
        return new VersionDetail(selected.version(), credentialsConfigured(selected.source(), selected.version()));
    }

    private OwnedVersion requireVersionDetail(SecurityContext context, Long versionId) {
        requirePermission(context, ExchangePermissionCodes.DATA_SOURCE_READ);
        ExchangeDataSourceVersion version = findVersionForManagement(context, versionId)
                .orElseThrow(() -> ExchangeConfigurationException.notFound(
                        ExchangeResourceType.DATA_SOURCE,
                        versionId
                ));
        return new OwnedVersion(requireDataSource(context, version.dataSourceId()), version);
    }

    public DataSourceConnectionTestResult testConnection(SecurityContext context, Long versionId) {
        requirePermission(context, ExchangePermissionCodes.DATA_SOURCE_TEST);
        ExchangeDataSourceVersion version = findVersionForManagement(context, versionId)
                .orElseThrow(() -> ExchangeConfigurationException.notFound(
                        ExchangeResourceType.DATA_SOURCE,
                        versionId
                ));
        ExchangeDataSource dataSource = requireDataSource(context, version.dataSourceId());
        if (connectionTester == null) {
            return DataSourceConnectionTestResult.failed(version.versionId(), "连接测试能力未启用");
        }
        try {
            return connectionTester.test(JdbcCredentialExecution.session(context, JdbcCredentialExecution.Operation.PROBE),
                    dataSource, version);
        } catch (RuntimeException exception) {
            log.warn(
                    "dataExchangeDataSourceConnectionTestFailed tenantId={} dataSourceId={} versionId={} traceId={}",
                    context.tenantId(),
                    version.dataSourceId(),
                    version.versionId(),
                    context.traceId()
            );
            return DataSourceConnectionTestResult.failed(
                    version.versionId(),
                    "连接测试失败，请检查数据源配置或服务端网络"
            );
        }
    }

    @Transactional
    public VersionView createDraft(
            SecurityContext context,
            Long dataSourceId,
            CreateDataSourceDraft command
    ) {
        return createDraft(context, dataSourceId, command, null);
    }

    @Transactional
    public VersionView createDraft(SecurityContext context, Long dataSourceId, CreateDataSourceDraft command,
            Long credentialId) {
        requirePermission(context, ExchangePermissionCodes.DATA_SOURCE_CREATE);
        Objects.requireNonNull(command, "command");
        ExchangeDataSource dataSource = requireDataSource(context, dataSourceId);
        Instant now = clock.instant();
        ExchangeDataSourceVersion version = ExchangeDataSourceVersion.draft(
                idSupplier.get(),
                dataSourceId,
                repository.nextVersionNo(context.appId(), dataSourceId),
                ExchangeConfigSource.ONLINE,
                command.databaseType(),
                command.credentialMode(),
                command.configRef(),
                command.credentialEnvelope(),
                command.connectionConfigJson(),
                command.resourcePolicyJson(),
                command.tenantIsolationMode(),
                context.actor().actorId(),
                now
        );
        if (version.credentialMode() != CredentialMode.MANAGED && !version.isCurrentApplicationReference()) {
            throw ExchangeConfigurationException.stateConflict("DATA_SOURCE_MANAGED_CREDENTIAL_REQUIRED");
        }
        if (version.credentialMode() == CredentialMode.MANAGED && configurations == null
                || version.credentialMode() != CredentialMode.MANAGED && credentialId != null) {
            throw ExchangeConfigurationException.stateConflict("DATA_SOURCE_MANAGED_CREDENTIAL_REQUIRED");
        }
        repository.createVersion(context.appId(), version);
        if (version.credentialMode() == CredentialMode.MANAGED) {
            configurations.bindManagedDraft(context, dataSource, version, credentialId);
        }
        logVersionDecision(context, dataSource, version, "CREATE_DRAFT", now);
        return new VersionView(ExchangeResourceType.DATA_SOURCE, version.dataSourceId(), version.versionId(),
                version.versionNo(), version.source(), version.status(), version.contentDigest(),
                credentialsConfigured(dataSource, version));
    }

    @Transactional
    public VersionView updateDraft(
            SecurityContext context,
            Long versionId,
            String expectedContentDigest,
            String connectionConfigJson,
            String resourcePolicyJson
    ) {
        requirePermission(context, ExchangePermissionCodes.DATA_SOURCE_UPDATE);
        ExchangeDataSourceVersion current = findVersionForManagement(context, versionId)
                .orElseThrow(() -> ExchangeConfigurationException.notFound(
                ExchangeResourceType.DATA_SOURCE,
                versionId
        ));
        ExchangeDataSourceVersion updated;
        try {
            updated = current.editConfiguration(
                    connectionConfigJson,
                    resourcePolicyJson,
                    context.actor().actorId(),
                    clock.instant()
            );
        } catch (IllegalStateException exception) {
            throw ExchangeConfigurationException.stateConflict(exception.getMessage());
        }
        if (configurations != null && configurations.managed(updated)
                && (updated.credentialMode() != CredentialMode.MANAGED
                        || !updated.contentDigest().equals(current.contentDigest()))) {
            throw ExchangeConfigurationException.stateConflict("DATA_SOURCE_MANAGED_CREDENTIAL_REQUIRED");
        }
        if (!repository.updateDraft(context.appId(), updated, expectedContentDigest)) {
            throw ExchangeConfigurationException.concurrentModification();
        }
        log.info(
                "dataExchangeDataSourceVersionChanged tenantId={} dataSourceId={} versionId={} versionNo={} action={} outcome={} operatorId={} traceId={}",
                context.tenantId(),
                updated.dataSourceId(),
                updated.versionId(),
                updated.versionNo(),
                "UPDATE_DRAFT",
                "SUCCESS",
                context.actor().actorId(),
                context.traceId()
        );
        return view(updated);
    }

    @Transactional
    public void grantPlatformDataSource(
            SecurityContext context,
            Long dataSourceId,
            Long granteeTenantId
    ) {
        Objects.requireNonNull(context, "context");
        Instant now = clock.instant();
        ExchangeDataSource dataSource;
        try {
            requirePermission(context, ExchangePermissionCodes.DATA_SOURCE_GRANT);
            requireSuperAdmin(context);
            dataSource = repository.findAppShared(context.appId(), dataSourceId).orElseThrow(() ->
                    ExchangeConfigurationException.notFound(ExchangeResourceType.DATA_SOURCE, dataSourceId)
            );
            if (!repository.hasActiveGrant(context.appId(), dataSourceId, granteeTenantId)) {
                repository.saveGrant(ExchangeDataSourceTenantGrant.create(
                        idSupplier.get(),
                        dataSourceId,
                        granteeTenantId,
                        context.actor().actorId(),
                        now
                ));
            }
        } catch (RuntimeException exception) {
            logResourceDecision(context, dataSourceId, "UNRESOLVED", "GRANT", "FAILURE", now);
            throw exception;
        }
        logResourceDecision(context, dataSourceId, dataSource.dataSourceCode(), "GRANT", "SUCCESS", now);
    }

    @Transactional
    public void revokePlatformDataSource(
            SecurityContext context,
            Long dataSourceId,
            Long granteeTenantId
    ) {
        Objects.requireNonNull(context, "context");
        Instant now = clock.instant();
        ExchangeDataSource dataSource;
        try {
            requirePermission(context, ExchangePermissionCodes.DATA_SOURCE_GRANT);
            requireSuperAdmin(context);
            dataSource = repository.findAppShared(context.appId(), dataSourceId).orElseThrow(() ->
                    ExchangeConfigurationException.notFound(ExchangeResourceType.DATA_SOURCE, dataSourceId)
            );
            if (!repository.deleteGrant(context.appId(), dataSourceId, granteeTenantId)) {
                throw ExchangeConfigurationException.concurrentModification();
            }
        } catch (RuntimeException exception) {
            logResourceDecision(context, dataSourceId, "UNRESOLVED", "REVOKE_GRANT", "FAILURE", now);
            throw exception;
        }
        logResourceDecision(context, dataSource, "REVOKE_GRANT", now);
    }

    @Transactional
    public void setEnabled(SecurityContext context, Long dataSourceId, boolean enabled) {
        Objects.requireNonNull(context, "context");
        Instant now = clock.instant();
        String action = enabled ? "ENABLE" : "DISABLE";
        ExchangeDataSource current;
        ExchangeDataSource updated;
        try {
            requirePermission(context, ExchangePermissionCodes.DATA_SOURCE_DISABLE);
            current = requireDataSource(context, dataSourceId);
            updated = enabled ? current.enable(now) : current.disable(now);
            boolean changed = current.scope() == MetadataScope.APP
                    ? repository.updateAppSharedEnabled(context.appId(), dataSourceId, enabled, now)
                    : repository.updateEnabled(context.appId(), context.tenantId(), dataSourceId, enabled, now);
            if (!changed) {
                throw ExchangeConfigurationException.concurrentModification();
            }
        } catch (RuntimeException exception) {
            logResourceDecision(context, dataSourceId, "UNRESOLVED", action, "FAILURE", now);
            throw exception;
        }
        logResourceDecision(context, updated, action, now);
    }

    private ExchangeDataSource requireDataSource(SecurityContext context, Long dataSourceId) {
        ExchangeDataSource dataSource = (context.isSuperAdmin()
                ? repository.findAppShared(context.appId(), dataSourceId).or(() ->
                        repository.findForManagement(context.appId(), context.tenantId(), dataSourceId))
                : repository.findForManagement(context.appId(), context.tenantId(), dataSourceId))
                .orElseThrow(() -> ExchangeConfigurationException.notFound(
                        ExchangeResourceType.DATA_SOURCE,
                        dataSourceId
                ));
        if (dataSource.scope() == MetadataScope.APP && !context.isSuperAdmin()) {
            throw ExchangeConfigurationException.forbidden("SUPER_ADMIN");
        }
        return dataSource;
    }

    private java.util.Optional<ExchangeDataSourceVersion> findVersionForManagement(
            SecurityContext context,
            Long versionId
    ) {
        return context.isSuperAdmin()
                ? repository.findAppSharedVersion(context.appId(), versionId).or(() ->
                        repository.findVersionForManagement(context.appId(), context.tenantId(), versionId))
                : repository.findVersionForManagement(context.appId(), context.tenantId(), versionId);
    }

    private void logVersionDecision(
            SecurityContext context,
            ExchangeDataSource dataSource,
            ExchangeDataSourceVersion version,
            String action,
            Instant now
    ) {
        log.info(
                "dataExchangeDataSourceVersionChanged tenantId={} dataSourceId={} dataSourceCode={} versionId={} versionNo={} action={} outcome={} operatorId={} traceId={}",
                context.tenantId(),
                dataSource.dataSourceId(),
                dataSource.dataSourceCode(),
                version.versionId(),
                version.versionNo(),
                action,
                "SUCCESS",
                context.actor().actorId(),
                context.traceId()
        );
    }

    private void logResourceDecision(
            SecurityContext context,
            ExchangeDataSource dataSource,
            String action,
            Instant now
    ) {
        logResourceDecision(
                context, dataSource.dataSourceId(), dataSource.dataSourceCode(), action, "SUCCESS", now
        );
    }

    private void logResourceDecision(
            SecurityContext context,
            Long dataSourceId,
            String dataSourceCode,
            String action,
            String outcome,
            Instant now
    ) {
        log.info(
                "dataExchangeDataSourceChanged tenantId={} dataSourceId={} dataSourceCode={} action={} outcome={} operatorId={} traceId={}",
                context.tenantId(),
                dataSourceId,
                dataSourceCode,
                action,
                outcome,
                context.actor().actorId(),
                context.traceId()
        );
    }

    private boolean credentialsConfigured(ExchangeDataSource source, ExchangeDataSourceVersion version) {
        return configurations != null && configurations.credentialsConfigured(source, version);
    }

    private static VersionView view(ExchangeDataSourceVersion version) {
        return new VersionView(
                ExchangeResourceType.DATA_SOURCE,
                version.dataSourceId(),
                version.versionId(),
                version.versionNo(),
                version.source(),
                version.status(),
                version.contentDigest()
        );
    }

    private static void requirePermission(SecurityContext context, String permissionCode) {
        Objects.requireNonNull(context, "context");
        if (context.actor().actorType() != PrincipalType.SYS_USER
                || !context.hasPermission(permissionCode)) {
            throw ExchangeConfigurationException.forbidden(permissionCode);
        }
    }

    private static void requireSuperAdmin(SecurityContext context) {
        if (!context.isSuperAdmin()) {
            throw ExchangeConfigurationException.forbidden("SUPER_ADMIN");
        }
    }

    private static Long tenantIdForScope(SecurityContext context, MetadataScope scope) {
        Objects.requireNonNull(scope, "scope");
        if (scope == MetadataScope.APP) {
            requireSuperAdmin(context);
            return null;
        }
        return context.tenantId();
    }

    private record OwnedVersion(ExchangeDataSource source, ExchangeDataSourceVersion version) {
    }

    public record VersionDetail(ExchangeDataSourceVersion version, boolean credentialsConfigured) {
    }

    public record CreateDataSourceCommand(
            String dataSourceCode,
            MetadataScope scope
    ) {
    }

    public record CreateDataSourceDraft(
            String databaseType,
            CredentialMode credentialMode,
            String configRef,
            EncryptedCredentialEnvelope credentialEnvelope,
            String connectionConfigJson,
            String resourcePolicyJson,
            TenantIsolationMode tenantIsolationMode
    ) {
    }

}

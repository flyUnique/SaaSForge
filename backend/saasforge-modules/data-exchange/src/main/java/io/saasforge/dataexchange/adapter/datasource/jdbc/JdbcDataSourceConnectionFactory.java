package io.saasforge.dataexchange.adapter.datasource.jdbc;

import io.saasforge.dataexchange.application.datasource.ExchangeDataSourceAccessDeniedException;
import io.saasforge.dataexchange.application.port.BoundDataSourceConnectionFactory;
import io.saasforge.dataexchange.application.port.DataSourceConnectionFactory;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevision;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevisionRepository;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceLease;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.SecretContext;
import io.saasforge.dataexchange.application.port.JdbcCredentialExecution;
import io.saasforge.dataexchange.application.port.JdbcManagedCredentialPort;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.dataexchange.config.DataExchangeProperties;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.security.SecurityContext;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

public final class JdbcDataSourceConnectionFactory
        implements DataSourceConnectionFactory, BoundDataSourceConnectionFactory {

    private final ExchangeDataSourceRepository repository;
    private final JdbcConnectionPropertiesResolver resolver;
    private final DataExchangeProperties properties;
    private final DataSourceConfigurationRevisionRepository configurationRevisions;
    private final JdbcPoolFactory poolFactory;
    private final JdbcManagedCredentialPort credentials;
    private final JdbcManagedConnections managed;
    private final Map<PoolKey, PoolHolder> pools = new LinkedHashMap<>(16, 0.75f, true);
    private int trackedPoolCount;
    private boolean closed;

    public JdbcDataSourceConnectionFactory(
            ExchangeDataSourceRepository repository,
            JdbcConnectionPropertiesResolver resolver,
            DataExchangeProperties properties
    ) {
        this(repository, null, resolver, properties, new HikariJdbcPoolFactory());
    }

    public JdbcDataSourceConnectionFactory(
            ExchangeDataSourceRepository repository,
            DataSourceConfigurationRevisionRepository configurationRevisions,
            JdbcConnectionPropertiesResolver resolver,
            DataExchangeProperties properties
    ) {
        this(repository, configurationRevisions, resolver, properties, new HikariJdbcPoolFactory());
    }

    public JdbcDataSourceConnectionFactory(ExchangeDataSourceRepository repository,
            DataSourceConfigurationRevisionRepository revisions, JdbcConnectionPropertiesResolver resolver,
            DataExchangeProperties properties, JdbcManagedCredentialPort credentials) {
        this(repository, revisions, resolver, properties, new HikariJdbcPoolFactory(), credentials);
    }

    JdbcDataSourceConnectionFactory(
            ExchangeDataSourceRepository repository,
            JdbcConnectionPropertiesResolver resolver,
            DataExchangeProperties properties,
            JdbcPoolFactory poolFactory
    ) {
        this(repository, null, resolver, properties, poolFactory);
    }

    JdbcDataSourceConnectionFactory(
            ExchangeDataSourceRepository repository,
            DataSourceConfigurationRevisionRepository configurationRevisions,
            JdbcConnectionPropertiesResolver resolver,
            DataExchangeProperties properties,
            JdbcPoolFactory poolFactory
    ) {
        this(repository, configurationRevisions, resolver, properties, poolFactory, null);
    }

    private JdbcDataSourceConnectionFactory(ExchangeDataSourceRepository repository,
            DataSourceConfigurationRevisionRepository configurationRevisions, JdbcConnectionPropertiesResolver resolver,
            DataExchangeProperties properties, JdbcPoolFactory poolFactory, JdbcManagedCredentialPort credentials) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.configurationRevisions = configurationRevisions;
        this.resolver = Objects.requireNonNull(resolver, "resolver must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.poolFactory = Objects.requireNonNull(poolFactory, "poolFactory must not be null");
        this.credentials = credentials;
        this.managed = new JdbcManagedConnections(resolver, credentials);
    }

    @Override
    public ExchangeDataSourceLease acquire(Long appId, ExchangeDataSourceVersion version, Long tenantId) {
        ValidatedAccess access = validateAccess(appId, version, tenantId);
        if (resolver.managed(access.version())) throw denied();
        return acquire(access, null, tenantId, null);
    }

    @Override
    public ExchangeDataSourceLease acquire(JdbcCredentialExecution execution, ExchangeDataSourceVersion version) {
        var access = validateAccess(execution.context().appId(), version, execution.consumingTenantId());
        if (!resolver.managed(access.version())) return acquire(access, null, execution.consumingTenantId(), null);
        if (credentials == null) throw denied();
        var revision = credentials.findDefault(access.context().owner(), access.version())
                .orElseThrow(JdbcDataSourceConnectionFactory::denied);
        return acquireBound(access, revision, execution.consumingTenantId(), execution);
    }

    @Override
    public ExchangeDataSourceLease openBound(
            SecurityContext context,
            Long dataSourceVersionId,
            Long configRevisionId
    ) {
        return openBound(context, context.tenantId(), dataSourceVersionId, configRevisionId, null);
    }

    @Override
    public ExchangeDataSourceLease openBound(JdbcCredentialExecution execution, Long versionId, Long revisionId) {
        return openBound(execution.context(), execution.consumingTenantId(), versionId, revisionId, execution);
    }

    private ExchangeDataSourceLease openBound(SecurityContext context, Long tenantId, Long dataSourceVersionId,
            Long configRevisionId, JdbcCredentialExecution execution) {
        Objects.requireNonNull(context, "context must not be null");
        if (configurationRevisions == null || dataSourceVersionId == null || dataSourceVersionId <= 0
                || configRevisionId == null || configRevisionId <= 0) {
            throw denied();
        }
        ExchangeDataSourceVersion requested = repository.findVersion(
                context.appId(), tenantId, dataSourceVersionId
        ).orElseThrow(JdbcDataSourceConnectionFactory::denied);
        ValidatedAccess access = validateAccess(context.appId(), requested, tenantId);
        DataSourceConfigurationRevision revision = configurationRevisions.find(
                context.appId(), configRevisionId
        ).orElseThrow(JdbcDataSourceConnectionFactory::denied);
        return acquireBound(access, revision, tenantId, execution);
    }

    private ExchangeDataSourceLease acquireBound(ValidatedAccess access, DataSourceConfigurationRevision revision,
            Long tenantId, JdbcCredentialExecution execution) {
        if (!revision.appId().equals(access.context().owner().appId()) || revision.revoked()
                || !revision.dataSourceId().equals(access.version().dataSourceId())
                || !revision.dataSourceVersionId().equals(access.version().versionId())
                || !revision.dataSourceVersionDigest().equals(access.version().contentDigest())
                || revision.metadataScope() != access.context().owner().scope()
                || !Objects.equals(revision.tenantId(), access.context().owner().tenantId())) {
            throw denied();
        }
        var authorized = resolver.managed(access.version())
                ? managed.authorize(execution, access.version(), access.context(), revision) : null;
        ValidatedAccess boundAccess = new ValidatedAccess(
                access.version(),
                access.context(),
                new PoolKey(
                        access.context().owner(),
                        access.version().versionId(),
                        access.version().contentDigest(),
                        revision.id(),
                        revision.configurationIdentityDigest(),
                        authorized == null ? null : authorized.generation()
                )
        );
        return acquire(boundAccess, revision, tenantId, authorized);
    }

    private ExchangeDataSourceLease acquire(
            ValidatedAccess access,
            DataSourceConfigurationRevision revision,
            Long tenantId,
            JdbcManagedConnections.Authorized authorized
    ) {
        synchronized (pools) {
            ensureOpen();
            PoolHolder holder = pools.get(access.key());
            try {
                if (authorized != null) authorized.admit();
            } catch (RuntimeException rejected) {
                if (holder != null && pools.remove(access.key(), holder)) retire(holder);
                throw rejected;
            }
            if (holder == null) {
                evictIdleForCapacity();
                holder = authorized == null ? createPool(access, revision) : createManagedPool(access, authorized);
                trackedPoolCount++;
                pools.put(access.key(), holder);
            }
            try {
                Connection connection = authorized == null
                        ? holder.pool.connection()
                        : holder.pool.connection(authorized::connect);
                holder.activeLeases++;
                PoolHolder borrowedHolder = holder;
                var guarded = JdbcConnectionAdmission.guard(connection, () -> {
                    try {
                        if (authorized == null) revalidate(access, revision, tenantId);
                        else authorized.admit();
                    } catch (RuntimeException rejected) {
                        synchronized (pools) {
                            pools.remove(access.key(), borrowedHolder);
                            retire(borrowedHolder);
                        }
                        throw rejected;
                    }
                });
                return new Lease(guarded, holder);
            } catch (SQLException exception) {
                pools.remove(access.key(), holder);
                retire(holder);
                throw new IllegalStateException("JDBC connection acquisition failed");
            }
        }
    }

    private void revalidate(ValidatedAccess access, DataSourceConfigurationRevision revision, Long tenantId) {
        validateAccess(access.context().owner().appId(), access.version(), tenantId);
        if (revision != null && configurationRevisions.find(revision.appId(), revision.id())
                .filter(revision::equals).isEmpty()) {
            throw denied();
        }
    }

    @Override
    public void evict(Long versionId) {
        if (versionId == null || versionId <= 0) {
            throw new IllegalArgumentException("versionId must be positive");
        }
        evictMatching(key -> key.versionId().equals(versionId));
    }

    public void evictBinding(Long appId, Long bindingId, long generation) {
        evictMatching(key -> key.owner().appId().equals(appId) && key.generation() != null
                && key.generation().bindingId().equals(bindingId) && key.generation().bindingGeneration() == generation);
    }

    private void evictMatching(java.util.function.Predicate<PoolKey> matches) {
        synchronized (pools) {
            var iterator = pools.entrySet().iterator();
            while (iterator.hasNext()) {
                var entry = iterator.next();
                if (matches.test(entry.getKey())) {
                    iterator.remove();
                    retire(entry.getValue());
                }
            }
        }
    }

    @Override
    public void close() {
        synchronized (pools) {
            if (closed) {
                return;
            }
            closed = true;
            List<PoolHolder> holders = new ArrayList<>(pools.values());
            pools.clear();
            holders.forEach(this::retire);
        }
    }

    private ValidatedAccess validateAccess(Long appId, ExchangeDataSourceVersion requestedVersion, Long tenantId) {
        if (appId == null || appId <= 0 || requestedVersion == null || tenantId == null || tenantId <= 0) {
            throw denied();
        }
        ExchangeDataSource source = repository.findForAcquisition(appId, requestedVersion.dataSourceId())
                .orElseThrow(JdbcDataSourceConnectionFactory::denied);
        if (!Objects.equals(appId, source.appId()) || !source.enabled()) {
            throw denied();
        }
        if (source.scope() == MetadataScope.TENANT) {
            if (!tenantId.equals(source.tenantId())) {
                throw denied();
            }
        } else if (!repository.hasActiveGrant(appId, source.dataSourceId(), tenantId)) {
            throw denied();
        }
        ExchangeDataSourceVersion storedVersion = repository.findVersionForAcquisition(
                appId,
                source.dataSourceId(),
                requestedVersion.versionId(),
                requestedVersion.contentDigest()
        ).orElseThrow(JdbcDataSourceConnectionFactory::denied);
        if (!storedVersion.versionId().equals(requestedVersion.versionId())
                || !storedVersion.dataSourceId().equals(source.dataSourceId())
                || !storedVersion.contentDigest().equals(requestedVersion.contentDigest())
                || !storedVersion.isExecutableWhenPinned()) {
            throw denied();
        }
        SecretContext context = new SecretContext(source.dataSourceId(), storedVersion.versionId(), source.owner());
        return new ValidatedAccess(
                storedVersion,
                context,
                new PoolKey(source.owner(), storedVersion.versionId(), storedVersion.contentDigest(), null, null, null)
        );
    }

    private PoolHolder createManagedPool(ValidatedAccess access, JdbcManagedConnections.Authorized authorized) {
        var limits = authorized.limits();
        return new PoolHolder(poolFactory.createManaged(access.version().versionId(),
                JdbcDatabaseStrategies.require(access.version().databaseType()), limits), limits.executionLimits());
    }

    private PoolHolder createPool(
            ValidatedAccess access,
            DataSourceConfigurationRevision revision
    ) {
        try (ResolvedJdbcConnectionProperties resolved = revision == null
                ? resolver.resolve(access.version(), access.context())
                : resolver.resolveBound(access.version(), access.context(), revision)) {
            try {
                return new PoolHolder(poolFactory.create(access.version().versionId(), resolved), resolved.limits().executionLimits());
            } catch (RuntimeException exception) {
                throw new IllegalStateException("JDBC pool creation failed");
            }
        }
    }

    private void evictIdleForCapacity() {
        int maximum = properties.getLimits().getMaxCachedPools();
        if (trackedPoolCount < maximum) {
            return;
        }
        Iterator<Map.Entry<PoolKey, PoolHolder>> iterator = pools.entrySet().iterator();
        while (iterator.hasNext()) {
            PoolHolder holder = iterator.next().getValue();
            if (holder.activeLeases == 0) {
                iterator.remove();
                retire(holder);
                return;
            }
        }
        throw new IllegalStateException("JDBC pool cache capacity is exhausted");
    }

    private void release(PoolHolder holder) {
        synchronized (pools) {
            if (holder.activeLeases <= 0) {
                throw new IllegalStateException("JDBC lease accounting is invalid");
            }
            holder.activeLeases--;
            if (holder.retired && holder.activeLeases == 0) {
                closePool(holder);
            }
        }
    }

    private void retire(PoolHolder holder) {
        if (!holder.retired) {
            holder.retired = true;
            if (holder.activeLeases == 0) {
                closePool(holder);
            }
        }
    }

    private void closePool(PoolHolder holder) {
        if (!holder.closed) {
            holder.closed = true;
            trackedPoolCount--;
            holder.pool.close();
        }
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("JDBC data source factory is closed");
        }
    }

    private static ExchangeDataSourceAccessDeniedException denied() {
        return new ExchangeDataSourceAccessDeniedException();
    }

    private record PoolKey(
            MetadataOwner owner,
            Long versionId,
            String contentDigest,
            Long configurationRevisionId,
            String configurationIdentityDigest,
            JdbcManagedCredentialPort.Generation generation
    ) {

        @Override
        public String toString() {
            return "PoolKey[versionId=" + versionId
                    + ", configurationRevisionId=" + configurationRevisionId
                    + ", digests=REDACTED]";
        }
    }

    private record ValidatedAccess(
            ExchangeDataSourceVersion version,
            SecretContext context,
            PoolKey key
    ) {
    }

    private static final class PoolHolder {

        private final JdbcPool pool;
        private final io.saasforge.dataexchange.application.port.SqlExecutionLimits limits;
        private int activeLeases;
        private boolean retired;
        private boolean closed;

        private PoolHolder(JdbcPool pool, io.saasforge.dataexchange.application.port.SqlExecutionLimits limits) {
            this.pool = Objects.requireNonNull(pool, "pool must not be null");
            this.limits = Objects.requireNonNull(limits);
        }
    }

    private final class Lease implements ExchangeDataSourceLease {

        private final Connection connection;
        private final PoolHolder holder;
        private final AtomicBoolean leaseClosed = new AtomicBoolean();

        private Lease(Connection connection, PoolHolder holder) {
            this.connection = connection;
            this.holder = holder;
        }

        @Override
        public Connection connection() {
            if (leaseClosed.get()) {
                throw new IllegalStateException("JDBC data source lease is closed");
            }
            return connection;
        }

        @Override
        public io.saasforge.dataexchange.application.port.SqlExecutionLimits executionLimits() { return holder.limits; }

        @Override
        public void close() {
            if (leaseClosed.compareAndSet(false, true)) {
                try {
                    connection.close();
                } catch (SQLException ignored) {
                    // The holder must still be released; callers only receive a generic lifecycle outcome.
                } finally {
                    release(holder);
                }
            }
        }

        @Override
        public String toString() {
            return "ExchangeDataSourceLease[REDACTED]";
        }
    }
}

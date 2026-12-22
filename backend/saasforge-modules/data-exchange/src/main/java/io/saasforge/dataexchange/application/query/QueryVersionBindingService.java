package io.saasforge.dataexchange.application.query;

import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.QueryVersionBindingRepository;
import io.saasforge.dataexchange.application.port.SqlConnectionBinding;
import io.saasforge.dataexchange.application.port.QueryVersionBinding;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.security.PrincipalType;
import java.time.Instant;
import io.saasforge.security.SecurityContext;
import java.util.Objects;
import java.util.Optional;

public final class QueryVersionBindingService {
    private final QueryVersionBindingRepository bindings;
    private final ExchangeQueryRepository queries;
    private final DataSourceConfigurationRevisionService revisions;
    public QueryVersionBindingService(QueryVersionBindingRepository bindings, ExchangeQueryRepository queries,
                                      DataSourceConfigurationRevisionService revisions) {
        this.bindings = Objects.requireNonNull(bindings);
        this.queries = Objects.requireNonNull(queries);
        this.revisions = Objects.requireNonNull(revisions);
    }
    public Optional<SqlConnectionBinding> configurationForDraft(SecurityContext context, Long parentVersionId,
            Long dataSourceVersionId, Long explicitRevisionId) {
        if (explicitRevisionId != null) {
            revisions.verify(context, explicitRevisionId);
            revisions.verifyBound(context, explicitRevisionId, dataSourceVersionId);
            return Optional.of(new SqlConnectionBinding(context, explicitRevisionId,
                    digest(dataSourceVersionId, explicitRevisionId)));
        }
        if (parentVersionId == null) return Optional.empty();
        return bindings.find(context.appId(), parentVersionId).map(binding -> {
            if (!binding.dataSourceVersionId().equals(dataSourceVersionId)) {
                throw new IllegalStateException("QUERY_CONFIGURATION_REVISION_REQUIRED");
            }
            revisions.verifyBound(context, binding.configRevisionId(), dataSourceVersionId);
            return new SqlConnectionBinding(context, binding.configRevisionId(), binding.bindingDigest());
        });
    }

    public void bindDraft(SecurityContext context, ExchangeQueryVersion version, SqlConnectionBinding binding, Instant now) {
        if (binding == null) return;
        if (context.actor().actorType() != PrincipalType.SYS_USER
                || !context.appId().equals(binding.context().appId())) {
            throw new IllegalArgumentException("binding requires trusted SYS_USER in the current App");
        }
        revisions.verifyBound(context, binding.configRevisionId(), version.dataSourceVersionId());
        bindings.insert(context.appId(), new QueryVersionBinding(version.versionId(), version.dataSourceVersionId(),
                binding.configRevisionId(), binding.bindingDigest(), context.actor().actorId(), now));
    }

    public static String digest(Long sourceVersionId, Long configRevisionId) {
        return ExchangeContentDigest.sha256("QUERY_CONFIGURATION_BINDING_V1", sourceVersionId, configRevisionId);
    }

    public Optional<SqlConnectionBinding> resolve(SecurityContext context, Long queryVersionId) {
        return resolve(context, queryVersionId, false);
    }

    public Optional<SqlConnectionBinding> resolveStored(SecurityContext context, Long queryVersionId) {
        return resolve(context, queryVersionId, true);
    }

    /** Native publication fence: a configured target version is mandatory and locked before the Query parent. */
    public void lockStored(SecurityContext context, Long queryVersionId) {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("QUERY_VERSION_BINDING_LOCK_REQUIRES_TRANSACTION");
        }
        var binding = bindings.find(context.appId(), queryVersionId)
                .orElseThrow(() -> new IllegalStateException("QUERY_VERSION_BINDING_UNAVAILABLE"));
        var version = queries.findVersion(context.appId(), context.tenantId(), queryVersionId)
                .orElseThrow(() -> new IllegalStateException("QUERY_VERSION_BINDING_MISMATCH"));
        if (!binding.queryVersionId().equals(queryVersionId)
                || !binding.dataSourceVersionId().equals(version.dataSourceVersionId())) {
            throw new IllegalStateException("QUERY_VERSION_BINDING_MISMATCH");
        }
        revisions.lockBound(context, binding.configRevisionId(), binding.dataSourceVersionId());
    }

    private Optional<SqlConnectionBinding> resolve(SecurityContext context, Long queryVersionId, boolean storedOnly) {
        Objects.requireNonNull(context, "context");
        if (context.appId() == null || context.appId() <= 0
                || context.tenantId() == null || context.tenantId() <= 0
                || queryVersionId == null || queryVersionId <= 0) {
            throw new IllegalArgumentException("query binding requires a valid App, tenant and version");
        }
        return bindings.find(context.appId(), queryVersionId).map(binding -> {
            var version = queries.findVersion(context.appId(), context.tenantId(), queryVersionId)
                    .orElseThrow(() -> new IllegalStateException("QUERY_VERSION_BINDING_MISMATCH"));
            if (!binding.queryVersionId().equals(queryVersionId)
                    || !binding.dataSourceVersionId().equals(version.dataSourceVersionId())) {
                throw new IllegalStateException("QUERY_VERSION_BINDING_MISMATCH");
            }
            if (storedOnly) revisions.verifyBoundStored(context, binding.configRevisionId(), binding.dataSourceVersionId());
            else revisions.verifyBound(context, binding.configRevisionId(), binding.dataSourceVersionId());
            return new SqlConnectionBinding(context, binding.configRevisionId(), binding.bindingDigest());
        });
    }
}

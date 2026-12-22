package io.saasforge.agent.application.studio;

import io.saasforge.agent.application.security.AgentCallerContexts;
import io.saasforge.agent.application.definition.AgentDefinitionCommands;
import io.saasforge.agent.application.definition.AgentDefinitionService;
import io.saasforge.agent.application.definition.AgentDefinitionViews;
import io.saasforge.agent.core.definition.AgentAlias;
import io.saasforge.agent.core.definition.AgentAliasStatus;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.agent.core.scope.AgentMetadataNotFoundException;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionOperations;

import java.util.Objects;

public final class AgentStudioRollbackService {

    public record RollbackAlias(
            Long releaseId,
            String aliasCode,
            long expectedAliasVersionNo,
            String operationKey
    ) {
        public RollbackAlias {
            if (releaseId == null || releaseId <= 0L) {
                throw new IllegalArgumentException("releaseId must be positive");
            }
            if (expectedAliasVersionNo < 0L) {
                throw new IllegalArgumentException("expectedAliasVersionNo must not be negative");
            }
            aliasCode = requireText(aliasCode, "aliasCode");
            operationKey = requireText(operationKey, "operationKey");
        }
    }

    private final AgentDefinitionService definitions;
    private final AgentReleaseRepository releases;
    private final AgentAliasRepository aliases;
    private final TransactionOperations transactions;

    public AgentStudioRollbackService(
            AgentDefinitionService definitions,
            AgentReleaseRepository releases,
            AgentAliasRepository aliases,
            TransactionOperations transactions
    ) {
        this.definitions = Objects.requireNonNull(definitions, "definitions must not be null");
        this.releases = Objects.requireNonNull(releases, "releases must not be null");
        this.aliases = Objects.requireNonNull(aliases, "aliases must not be null");
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
    }

    public AgentDefinitionViews.AliasView rollback(
            SecurityContext context,
            Long definitionId,
            RollbackAlias command
    ) {
        AgentCallerContexts.requireAuthenticated(context);
        Objects.requireNonNull(command, "command must not be null");
        return transactions.execute(status -> {
            MetadataOwner accessScope = MetadataOwner.tenant(context.appId(), context.tenantId());
            AgentRelease release = releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope), command.releaseId())
                    .filter(candidate -> candidate.definitionId().equals(definitionId))
                    .orElseThrow(() -> new AgentMetadataNotFoundException("agent release not found"));
            if (release.status() != AgentReleaseStatus.ACTIVE) {
                throw new ApplicationException(
                        ErrorType.BAD_REQUEST,
                        "AGENT_ROLLBACK_RELEASE_NOT_ACTIVE",
                        "agent rollback can only target an ACTIVE release"
                );
            }
            AgentAlias current = aliases.findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope), definitionId, command.aliasCode()).orElse(null);
            if (current != null
                    && current.status() == AgentAliasStatus.ACTIVE
                    && current.releaseId().equals(release.id())) {
                return AgentStudioVersionQueryService.aliasView(current);
            }
            AgentDefinitionViews.AliasView result = definitions.putAlias(
                    context,
                    new AgentDefinitionCommands.PutAlias(
                            (release.scope().scope() == io.saasforge.metadata.MetadataScope.APP)
                                    ? io.saasforge.metadata.MetadataScope.APP
                                    : io.saasforge.metadata.MetadataScope.TENANT,
                            definitionId,
                            command.aliasCode(),
                            release.id(),
                            command.expectedAliasVersionNo()
                    )
            );
            aliases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(release.scope()), result.aliasId()).orElseThrow();
            return result;
        });
    }

    private static String requireText(String value, String field) {
        String normalized = Objects.requireNonNull(value, field + " must not be null").trim();
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return normalized;
    }
}

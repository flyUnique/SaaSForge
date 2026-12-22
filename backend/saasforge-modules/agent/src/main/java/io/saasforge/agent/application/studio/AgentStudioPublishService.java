package io.saasforge.agent.application.studio;


import io.saasforge.agent.application.definition.AgentDefinitionCommands;
import io.saasforge.agent.application.definition.AgentDefinitionService;
import io.saasforge.agent.application.definition.AgentDefinitionViews;
import io.saasforge.agent.core.definition.AgentAlias;
import io.saasforge.agent.core.definition.AgentAliasStatus;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.security.SecurityContext;
import java.util.Objects;
import org.springframework.transaction.support.TransactionOperations;

public final class AgentStudioPublishService {

    public record PublishDraft(
            long expectedDraftVersionNo,
            String aliasCode,
            long expectedAliasVersionNo,
            String operationKey
    ) {
        public PublishDraft {
            if (expectedDraftVersionNo < 0L || expectedAliasVersionNo < 0L) {
                throw new IllegalArgumentException("expected versions must be non-negative");
            }
            aliasCode = Objects.requireNonNull(aliasCode, "aliasCode must not be null").trim();
            if (aliasCode.isEmpty()) {
                throw new IllegalArgumentException("aliasCode must not be blank");
            }
            operationKey = Objects.requireNonNull(operationKey, "operationKey must not be null").trim();
            if (operationKey.isEmpty()) {
                throw new IllegalArgumentException("operationKey must not be blank");
            }
        }
    }

    public record PublishResult(
            Long releaseId,
            int releaseNo,
            String contentHash,
            String aliasCode,
            Long aliasId,
            long aliasVersionNo
    ) {
    }

    private final AgentDraftMaterializationService materialization;
    private final AgentDefinitionService definitions;
    private final AgentReleaseRepository releases;
    private final AgentAliasRepository aliases;
    private final TransactionOperations transactions;

    public AgentStudioPublishService(
            AgentDraftMaterializationService materialization,
            AgentDefinitionService definitions,
            AgentReleaseRepository releases,
            AgentAliasRepository aliases,
            TransactionOperations transactions
    ) {
        this.materialization = Objects.requireNonNull(materialization, "materialization must not be null");
        this.definitions = Objects.requireNonNull(definitions, "definitions must not be null");
        this.releases = Objects.requireNonNull(releases, "releases must not be null");
        this.aliases = Objects.requireNonNull(aliases, "aliases must not be null");
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
    }

    public PublishResult publish(SecurityContext context, Long definitionId, PublishDraft command) {
        Objects.requireNonNull(command, "command must not be null");
        return transactions.execute(status -> {
            AgentDraftMaterializationService.MaterializedRelease materialized = materialization.materialize(
                    context, definitionId, command.expectedDraftVersionNo()
            );
            MetadataOwner accessScope = MetadataOwner.tenant(context.appId(), context.tenantId());
            var release = releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope), materialized.releaseId()).orElseThrow();
            definitions.requireCompatibleModel(context,release.content());
            io.saasforge.metadata.MetadataScope scope = (release.scope().scope() == io.saasforge.metadata.MetadataScope.APP)
                    ? io.saasforge.metadata.MetadataScope.APP
                    : io.saasforge.metadata.MetadataScope.TENANT;
            AgentDefinitionViews.ReleaseDetail published = release.status()
                    == io.saasforge.agent.core.definition.AgentReleaseStatus.ACTIVE
                    ? AgentStudioVersionQueryService.releaseDetail(release)
                    : definitions.publish(context, new AgentDefinitionCommands.PublishRelease(
                            scope, definitionId, release.id(), release.versionNo()
                    ));
            AgentAlias currentAlias = aliases.findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope), definitionId, command.aliasCode()).orElse(null);
            if (currentAlias != null
                    && currentAlias.status() == AgentAliasStatus.ACTIVE
                    && currentAlias.releaseId().equals(published.releaseId())) {
                AgentDefinitionViews.AliasView replayed = AgentStudioVersionQueryService.aliasView(currentAlias);
                return new PublishResult(
                        published.releaseId(), published.releaseNo(), published.contentHash(), replayed.aliasCode(),
                        replayed.aliasId(), replayed.versionNo()
                );
            }
            AgentDefinitionViews.AliasView alias = definitions.putAlias(
                    context,
                    new AgentDefinitionCommands.PutAlias(
                            scope,
                            definitionId,
                            command.aliasCode(),
                            published.releaseId(),
                            command.expectedAliasVersionNo()
                    )
            );
            return new PublishResult(
                    published.releaseId(), published.releaseNo(), published.contentHash(), alias.aliasCode(),
                    alias.aliasId(), alias.versionNo()
            );
        });
    }
}

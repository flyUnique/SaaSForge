package io.saasforge.agent.application.studio;


import io.saasforge.agent.application.definition.AgentDefinitionCommands;
import io.saasforge.agent.application.definition.AgentDefinitionService;
import io.saasforge.agent.application.definition.AgentDefinitionViews;
import io.saasforge.agent.core.definition.AgentDefinition;
import io.saasforge.agent.core.definition.AgentDraft;
import io.saasforge.agent.core.definition.AgentDraftContent;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.scope.AgentMetadataNotFoundException;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentDraftRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentStudioResourceValidationPort;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Objects;

public final class AgentDraftMaterializationService {

    public record MaterializedRelease(
            Long releaseId,
            int releaseNo,
            String contentHash,
            long draftVersionNo,
            boolean reused
    ) {
    }

    private final AgentDefinitionRepository definitions;
    private final AgentDraftRepository drafts;
    private final AgentReleaseRepository releases;
    private final AgentDefinitionService definitionService;
    private final AgentStudioResourceValidationPort resources;
    private final AgentDraftValidation validation;
    private final TransactionOperations transactions;
    private final Clock clock;

    public AgentDraftMaterializationService(
            AgentDefinitionRepository definitions,
            AgentDraftRepository drafts,
            AgentReleaseRepository releases,
            AgentDefinitionService definitionService,
            AgentStudioResourceValidationPort resources,
            TransactionOperations transactions,
            Clock clock
    ) {
        this.definitions = Objects.requireNonNull(definitions, "definitions must not be null");
        this.drafts = Objects.requireNonNull(drafts, "drafts must not be null");
        this.releases = Objects.requireNonNull(releases, "releases must not be null");
        this.definitionService = Objects.requireNonNull(definitionService, "definitionService must not be null");
        this.resources = Objects.requireNonNull(resources, "resources must not be null");
        this.validation = new AgentDraftValidation();
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public MaterializedRelease materialize(
            SecurityContext context,
            Long definitionId,
            long expectedDraftVersion
    ) {
        return transactions.execute(status -> materializeInTransaction(context, definitionId, expectedDraftVersion));
    }

    private MaterializedRelease materializeInTransaction(
            SecurityContext context,
            Long definitionId,
            long expectedDraftVersion
    ) {
        Objects.requireNonNull(context, "context must not be null");
        if (expectedDraftVersion < 0L) {
            throw new IllegalArgumentException("expectedDraftVersion must be non-negative");
        }
        MetadataOwner accessScope = MetadataOwner.tenant(context.appId(), context.tenantId());
        AgentDefinition definition = definitions.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope), definitionId)
                .orElseThrow(() -> new AgentMetadataNotFoundException("agent definition not found"));
        requireMutable(context, definition);
        AgentDraft draft = drafts.lock(definition.scope(), definition.id());
        if (draft.versionNo() != expectedDraftVersion) {
            throw conflict("AGENT_DRAFT_VERSION_CONFLICT", "agent draft version conflict");
        }
        if (draft.materializedDraftVersionNo() != null
                && draft.materializedDraftVersionNo() == draft.versionNo()) {
            AgentRelease release = releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(definition.scope()), draft.materializedReleaseId())
                    .orElseThrow(() -> new IllegalStateException("materialized agent release is missing"));
            return result(release, draft.versionNo(), true);
        }
        AgentDraftViews.ValidationResult result = validation.validate(draft.content());
        if (!result.valid()) {
            throw new ApplicationException(
                    ErrorType.BAD_REQUEST,
                    "AGENT_DRAFT_INVALID",
                    result.issues().getFirst().message()
            );
        }
        resources.validateForMaterialization(context, definitionId, draft.content());
        AgentDefinitionViews.ReleaseDetail detail = definitionService.createRelease(
                context,
                createReleaseCommand(definition, draft)
        );
        AgentRelease release = releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(definition.scope()), detail.releaseId())
                .orElseThrow(() -> new IllegalStateException("materialized agent release is missing"));
        AgentDraft marked = draft.markMaterialized(
                release.id(),
                draft.versionNo(),
                release.contentHash(),
                Instant.now(clock)
        );
        if (!drafts.updateIfVersionMatches(marked, draft.versionNo())) {
            throw conflict("AGENT_DRAFT_VERSION_CONFLICT", "agent draft changed during materialization");
        }
        return result(release, draft.versionNo(), false);
    }

    private static AgentDefinitionCommands.CreateRelease createReleaseCommand(
            AgentDefinition definition,
            AgentDraft draft
    ) {
        AgentDraftContent content = draft.content();
        return new AgentDefinitionCommands.CreateRelease(
                scope(definition.scope()),
                definition.id(),
                content.systemInstruction(),
                content.modelProfileCode(),
                content.inputMessageClassification(),
                content.outputMessageClassification(),
                content.outputSchema(),
                content.retentionPolicy(),
                content.timingPolicy(),
                content.capabilityBindings().stream()
                        .map(binding -> binding.capabilityRef())
                        .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new)),
                content.skillBindings().stream()
                        .map(binding -> binding.skillRef())
                        .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new)),
                content.audiences(),
                content.allowedPrincipalTypes(),
                content.allowedAuthenticationMethods(),
                content.maxModelTurns(),
                content.maxToolCalls(),
                content.maxWriteActions(),
                content.maxWallClockMillis(),
                content.maxInputTokens(),
                content.maxOutputTokens(),
                content.maxOutputBytes(),
                content.minimumRiskLevel(),
                content.minimumApprovalMode(),
                "studio-draft-" + draft.id() + "-v" + draft.versionNo(),
                content.modelParameterOverrides(),
                content.conversationExperience()
        );
    }

    private static MaterializedRelease result(AgentRelease release, long draftVersion, boolean reused) {
        return new MaterializedRelease(
                release.id(), release.releaseNo(), release.contentHash(), draftVersion, reused
        );
    }

    private static io.saasforge.metadata.MetadataScope scope(MetadataOwner scope) {
        return (scope.scope() == io.saasforge.metadata.MetadataScope.APP)
                ? io.saasforge.metadata.MetadataScope.APP
                : io.saasforge.metadata.MetadataScope.TENANT;
    }

    private static void requireMutable(SecurityContext context, AgentDefinition definition) {
        if ((definition.scope().scope() == io.saasforge.metadata.MetadataScope.APP)) {
            AgentDefinitionService.requirePlatformAdministrator(context);
            return;
        }
        MetadataOwner expected = MetadataOwner.tenant(context.appId(), context.tenantId());
        if (!definition.scope().equals(expected)) {
            throw new AgentMetadataNotFoundException("agent definition not found");
        }
    }

    private static ApplicationException conflict(String code, String message) {
        return new ApplicationException(ErrorType.CONFLICT, code, message);
    }
}

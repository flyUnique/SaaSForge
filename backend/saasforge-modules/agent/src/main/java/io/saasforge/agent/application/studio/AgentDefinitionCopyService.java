package io.saasforge.agent.application.studio;


import io.saasforge.agent.application.definition.AgentDefinitionCommands;
import io.saasforge.agent.application.definition.AgentDefinitionService;
import io.saasforge.agent.application.definition.AgentDefinitionViews;
import io.saasforge.agent.application.security.AgentCallerContexts;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.definition.AgentDefinition;
import io.saasforge.agent.core.definition.AgentDefinitionCodeConflictException;
import io.saasforge.agent.core.definition.AgentDraftContent;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.agent.core.scope.AgentMetadataNotFoundException;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionOperations;

import java.util.Objects;
import java.util.LinkedHashMap;
import java.util.Optional;

public final class AgentDefinitionCopyService {

    public enum SourceType {
        DRAFT,
        RELEASE
    }

    public record CopyDefinition(
            SourceType sourceType,
            Long sourceReleaseId,
            String code,
            String name,
            String description,
            String mutationId
    ) {
        public CopyDefinition {
            sourceType = Objects.requireNonNull(sourceType, "sourceType must not be null");
            if (sourceType == SourceType.RELEASE && (sourceReleaseId == null || sourceReleaseId <= 0L)) {
                throw new IllegalArgumentException("sourceReleaseId must be positive for RELEASE copy");
            }
            if (sourceType == SourceType.DRAFT && sourceReleaseId != null) {
                throw new IllegalArgumentException("sourceReleaseId is only valid for RELEASE copy");
            }
            code = requireText(code, "code");
            name = requireText(name, "name");
            description = description == null ? null : description.trim();
            mutationId = requireText(mutationId, "mutationId");
        }
    }

    public record CopyResult(Long definitionId, Long draftId, long draftVersionNo) {
    }

    private final AgentDefinitionRepository definitions;
    private final AgentReleaseRepository releases;
    private final AgentDefinitionService definitionService;
    private final AgentDraftService draftService;
    private final TransactionOperations transactions;

    public AgentDefinitionCopyService(
            AgentDefinitionRepository definitions,
            AgentReleaseRepository releases,
            AgentDefinitionService definitionService,
            AgentDraftService draftService,
            TransactionOperations transactions
    ) {
        this.definitions = Objects.requireNonNull(definitions, "definitions must not be null");
        this.releases = Objects.requireNonNull(releases, "releases must not be null");
        this.definitionService = Objects.requireNonNull(definitionService, "definitionService must not be null");
        this.draftService = Objects.requireNonNull(draftService, "draftService must not be null");
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
    }

    public CopyResult copy(SecurityContext context, Long sourceDefinitionId, CopyDefinition command) {
        AgentCallerContexts.requireAuthenticated(context);
        Objects.requireNonNull(command, "command must not be null");
        MetadataOwner accessScope = MetadataOwner.tenant(context.appId(), context.tenantId());
        AgentDefinition source = definitions.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope), sourceDefinitionId)
                .orElseThrow(() -> new AgentMetadataNotFoundException("agent definition not found"));
        MetadataOwner targetOwner = source.scope().scope() == MetadataScope.APP
                ? MetadataOwner.app(context.appId()) : accessScope;
        if (targetOwner.scope() == MetadataScope.APP) AgentDefinitionService.requirePlatformAdministrator(context);
        String marker = copyMutationMarker(context, sourceDefinitionId, command);
        Optional<CopyResult> replay = replay(context, targetOwner, command.code(), marker);
        if (replay.isPresent()) return replay.get();
        AgentDraftContent content = sourceContent(context, source, command);
        try {
            return transactions.execute(status -> {
                AgentDefinitionViews.DefinitionDetail created = definitionService.create(
                        context,
                        new AgentDefinitionCommands.CreateDefinition(
                                targetOwner.scope(), command.code(), command.name(), command.description())
                );
                Long definitionId = created.definition().definitionId();
                AgentDraftViews.DraftView draft = draftService.save(context, definitionId,
                        new AgentDraftCommands.SaveDraft(0L, marker, content));
                return new CopyResult(definitionId, draft.draftId(), draft.versionNo());
            });
        } catch (AgentDefinitionCodeConflictException conflict) {
            // A concurrent copy may have committed while native code selection was locked.
            return replay(context, targetOwner, command.code(), marker).orElseThrow(() -> conflict);
        }
    }

    private Optional<CopyResult> replay(SecurityContext context, MetadataOwner owner, String code, String marker) {
        Optional<AgentDefinition> existing = definitions.findExactByCode(owner, code);
        if (existing.isEmpty()) return Optional.empty();
        AgentDefinition target = existing.get();
        if (target.createdBy().equals(context.actor().actorId())) {
            Optional<AgentDraftViews.DraftView> draft = draftService.findCopyMutation(context, target.id(), marker);
            if (draft.isPresent()) {
                var persisted = draft.get();
                return Optional.of(new CopyResult(target.id(), persisted.draftId(), persisted.versionNo()));
            }
        }
        throw new AgentDefinitionCodeConflictException();
    }

    static String copyMutationMarker(SecurityContext context, Long sourceDefinitionId, CopyDefinition command) {
        var request = new LinkedHashMap<String, Object>();
        request.put("namespace", "agent-definition-copy:v1");
        request.put("appId", context.appId());
        request.put("tenantId", context.tenantId());
        request.put("actorType", context.actor().actorType().name());
        request.put("actorId", context.actor().actorId());
        request.put("sourceDefinitionId", sourceDefinitionId);
        request.put("sourceType", command.sourceType().name());
        request.put("sourceReleaseId", command.sourceReleaseId());
        request.put("code", command.code());
        request.put("name", command.name());
        request.put("description", command.description());
        request.put("mutationId", command.mutationId());
        return "agent-copy:v1:" + AgentCanonicalJson.sha256Value(request);
    }

    private AgentDraftContent sourceContent(
            SecurityContext context,
            AgentDefinition source,
            CopyDefinition command
    ) {
        if (command.sourceType() == SourceType.DRAFT) {
            AgentDraftViews.DraftView draft = draftService.get(context, source.id());
            if (!draft.persisted()) {
                throw new IllegalStateException("AGENT_DRAFT_NOT_PERSISTED");
            }
            return draft.content();
        }
        MetadataOwner accessScope = MetadataOwner.tenant(context.appId(), context.tenantId());
        AgentRelease release = releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope), command.sourceReleaseId())
                .filter(candidate -> candidate.definitionId().equals(source.id()))
                .filter(candidate -> candidate.status() != AgentReleaseStatus.ABANDONED)
                .orElseThrow(() -> new AgentMetadataNotFoundException("agent release not found"));
        return AgentDraftService.fromRelease(release);
    }

    private static String requireText(String value, String field) {
        String normalized = Objects.requireNonNull(value, field + " must not be null").trim();
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return normalized;
    }
}

package io.saasforge.agent.application.studio;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.agent.application.security.AgentCallerContexts;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.definition.AgentDefinitionService;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.definition.AgentDefinition;
import io.saasforge.agent.core.definition.AgentConversationExperience;
import io.saasforge.agent.core.definition.AgentDraft;
import io.saasforge.agent.core.definition.AgentDraftContent;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.agent.core.scope.AgentMetadataNotFoundException;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentDraftRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.SecurityContext;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.support.TransactionOperations;

import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;

public final class AgentDraftService {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();

    private final AgentDefinitionRepository definitions;
    private final AgentDraftRepository drafts;
    private final TransactionOperations transactions;
    private final Supplier<Long> idSupplier;
    private final Clock clock;
    private final AgentDraftValidation validation;
    private final AgentReleaseRepository releases;

    public AgentDraftService(
            AgentDefinitionRepository definitions,
            AgentDraftRepository drafts,
            TransactionOperations transactions,
            Supplier<Long> idSupplier,
            Clock clock,
            AgentDraftValidation validation,
            AgentReleaseRepository releases
    ) {
        this.definitions = Objects.requireNonNull(definitions, "definitions must not be null");
        this.drafts = Objects.requireNonNull(drafts, "drafts must not be null");
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.validation = Objects.requireNonNull(validation, "validation must not be null");
        this.releases = Objects.requireNonNull(releases, "releases must not be null");
    }

    public AgentDraftViews.DraftView get(SecurityContext context, Long definitionId) {
        AgentCallerContexts.requireAuthenticated(context);
        AgentDefinition definition = visibleDefinition(context, definitionId);
        AgentDraftViews.DraftView result = drafts.find(definition.scope(), definition.id())
                .map(AgentDraftService::view)
                .orElseGet(() -> transientView(definition));
        return result;
    }

    Optional<AgentDraftViews.DraftView> findCopyMutation(SecurityContext context, Long definitionId, String marker) {
        AgentCallerContexts.requireAuthenticated(context);
        AgentDefinition definition = mutableDefinition(context, definitionId);
        if (definition.versionNo() != 0L || definition.lastReleaseNo() != 0
                || definition.status() != io.saasforge.agent.core.definition.AgentDefinitionStatus.ACTIVE
                || definition.updatedBy() != null
                || (definition.updatedAt() != null && !definition.updatedAt().equals(definition.createdAt()))
                || !definition.createdBy().equals(actorId(context))) {
            return Optional.empty();
        }
        return drafts.find(definition.scope(), definition.id())
                .filter(draft -> draft.versionNo() == 1L && draft.baseReleaseId() == null
                        && draft.materializedReleaseId() == null && draft.materializedDraftVersionNo() == null
                        && draft.materializedContentHash() == null)
                .filter(draft -> draft.createdBy().equals(actorId(context)))
                .filter(draft -> draft.createdBy().equals(draft.updatedBy())
                        && draft.createdAt().equals(draft.updatedAt())
                        && !draft.createdAt().isBefore(definition.createdAt()))
                .filter(draft -> draft.lastMutationId() != null && MessageDigest.isEqual(
                        marker.getBytes(StandardCharsets.UTF_8), draft.lastMutationId().getBytes(StandardCharsets.UTF_8)))
                .filter(draft -> draft.lastMutationRequestHash() != null && MessageDigest.isEqual(
                        requestHash(draft.content()).getBytes(StandardCharsets.UTF_8),
                        draft.lastMutationRequestHash().getBytes(StandardCharsets.UTF_8)))
                .map(AgentDraftService::view);
    }

    public AgentDraftViews.DraftView save(
            SecurityContext context,
            Long definitionId,
            AgentDraftCommands.SaveDraft command
    ) {
        AgentCallerContexts.requireAuthenticated(context);
        Objects.requireNonNull(command, "command must not be null");
        AgentDefinition definition = mutableDefinition(context, definitionId);
        try {
            return transactions.execute(status -> saveInTransaction(context, definition, command));
        } catch (DuplicateKeyException ex) {
            AgentDraft committed = drafts.find(definition.scope(), definition.id()).orElseThrow(() -> ex);
            String requestHash = requestHash(resolveContent(committed, command));
            committed.requireReplayCompatible(command.mutationId(), requestHash);
            if (committed.replayOf(command.mutationId(), requestHash)) {
                return view(committed);
            }
            throw conflict("AGENT_DRAFT_VERSION_CONFLICT", "agent draft version conflict");
        }
    }

    public AgentDraftViews.ValidationResult validate(
            SecurityContext context,
            Long definitionId,
            AgentDraftContent content
    ) {
        visibleDefinition(context, definitionId);
        return validation.validate(Objects.requireNonNull(content, "content must not be null"));
    }

    public AgentDraftViews.DraftView reset(
            SecurityContext context,
            Long definitionId,
            AgentDraftCommands.ResetDraft command
    ) {
        AgentCallerContexts.requireAuthenticated(context);
        Objects.requireNonNull(command, "command must not be null");
        AgentDefinition definition = mutableDefinition(context, definitionId);
        AgentReleaseRepository releaseRepository = releases;
        MetadataOwner accessScope = MetadataOwner.tenant(context.appId(), context.tenantId());
        AgentRelease release = releaseRepository.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope), command.releaseId())
                .filter(candidate -> candidate.definitionId().equals(definition.id()))
                .filter(candidate -> candidate.status() != AgentReleaseStatus.ABANDONED)
                .orElseThrow(() -> new AgentMetadataNotFoundException("agent release not found"));
        return transactions.execute(status -> resetInTransaction(context, definition, release, command));
    }

    private AgentDraftViews.DraftView saveInTransaction(
            SecurityContext context,
            AgentDefinition definition,
            AgentDraftCommands.SaveDraft command
    ) {
        AgentDraft current = drafts.find(definition.scope(), definition.id()).orElse(null);
        AgentDraftContent resolvedContent = resolveContent(current, command);
        String requestHash = requestHash(resolvedContent);
        if (current != null) {
            current.requireReplayCompatible(command.mutationId(), requestHash);
            if (current.replayOf(command.mutationId(), requestHash)) {
                return view(current);
            }
            if (current.versionNo() != command.expectedVersionNo()) {
                throw conflict("AGENT_DRAFT_VERSION_CONFLICT", "agent draft version conflict");
            }
            AgentDraft next = current.update(
                    resolvedContent,
                    command.mutationId(),
                    requestHash,
                    actorId(context),
                    Instant.now(clock)
            );
            if (!drafts.updateIfVersionMatches(next, command.expectedVersionNo())) {
                throw conflict("AGENT_DRAFT_VERSION_CONFLICT", "agent draft version conflict");
            }
            return view(next);
        }
        if (command.expectedVersionNo() != drafts.emptyVersion(definition.scope(), definition.id())) {
            throw conflict("AGENT_DRAFT_VERSION_CONFLICT", "agent draft version conflict");
        }
        Instant now = Instant.now(clock);
        AgentDraft created = AgentDraft.create(
                idSupplier.get(),
                definition.scope(),
                definition.id(),
                null,
                AgentDraftContent.empty(),
                actorId(context),
                now,
                command.expectedVersionNo()
        ).update(resolvedContent, command.mutationId(), requestHash, actorId(context), now);
        drafts.insert(created);
        return view(created);
    }

    private AgentDraftViews.DraftView resetInTransaction(
            SecurityContext context,
            AgentDefinition definition,
            AgentRelease release,
            AgentDraftCommands.ResetDraft command
    ) {
        AgentDraft current = drafts.find(definition.scope(), definition.id()).orElse(null);
        AgentDraftContent content = fromRelease(release);
        String requestHash = resetRequestHash(release.id(), content);
        Instant now = Instant.now(clock);
        if (current != null) {
            current.requireReplayCompatible(command.mutationId(), requestHash);
            if (current.replayOf(command.mutationId(), requestHash)) {
                return view(current);
            }
            if (current.versionNo() != command.expectedVersionNo()) {
                throw conflict("AGENT_DRAFT_VERSION_CONFLICT", "agent draft version conflict");
            }
            AgentDraft next = current.reset(
                    release.id(), content, command.mutationId(), requestHash, actorId(context), now
            );
            if (!drafts.updateIfVersionMatches(next, command.expectedVersionNo())) {
                throw conflict("AGENT_DRAFT_VERSION_CONFLICT", "agent draft version conflict");
            }
            return view(next);
        }
        if (command.expectedVersionNo() != drafts.emptyVersion(definition.scope(), definition.id())) {
            throw conflict("AGENT_DRAFT_VERSION_CONFLICT", "agent draft version conflict");
        }
        AgentDraft created = AgentDraft.create(
                idSupplier.get(), definition.scope(), definition.id(), release.id(), content, actorId(context), now,
                command.expectedVersionNo()
        ).reset(release.id(), content, command.mutationId(), requestHash, actorId(context), now);
        drafts.insert(created);
        return view(created);
    }

    static AgentDraftContent fromRelease(AgentRelease release) {
        var content = release.content();
        return new AgentDraftContent(
                content.modelProfileCode(), content.modelParameterOverrides(), content.systemInstruction(),
                content.inputMessageClassification(), content.outputMessageClassification(), content.outputSchema(),
                content.retentionPolicy(), content.timingPolicy(), content.audiences(), content.allowedPrincipalTypes(),
                content.allowedAuthenticationMethods(), content.maxModelTurns(), content.maxToolCalls(),
                content.maxWriteActions(), content.maxWallClockMillis(), content.maxInputTokens(),
                content.maxOutputTokens(), content.maxOutputBytes(), content.minimumRiskLevel(),
                content.minimumApprovalMode(), content.conversationExperience(), release.capabilityBindings(), release.skillBindings()
        );
    }

    private static AgentDraftContent resolveContent(
            AgentDraft current,
            AgentDraftCommands.SaveDraft command
    ) {
        Long avatarFileId;
        if (command.authorizedAvatarFileId() != null) {
            avatarFileId = command.authorizedAvatarFileId();
        } else if (command.clearAvatar()) {
            avatarFileId = null;
        } else {
            avatarFileId = current == null
                    ? null
                    : current.content().conversationExperience().avatarFileId();
        }
        AgentDraftContent content = command.content();
        AgentConversationExperience experience = content.conversationExperience();
        return new AgentDraftContent(
                content.modelProfileCode(), content.modelParameterOverrides(), content.systemInstruction(),
                content.inputMessageClassification(), content.outputMessageClassification(), content.outputSchema(),
                content.retentionPolicy(), content.timingPolicy(), content.audiences(), content.allowedPrincipalTypes(),
                content.allowedAuthenticationMethods(), content.maxModelTurns(), content.maxToolCalls(),
                content.maxWriteActions(), content.maxWallClockMillis(), content.maxInputTokens(),
                content.maxOutputTokens(), content.maxOutputBytes(), content.minimumRiskLevel(),
                content.minimumApprovalMode(),
                new AgentConversationExperience(
                        avatarFileId,
                        experience.prologue(),
                        experience.suggestedQuestions(),
                        experience.suggestReplies()
                ), content.capabilityBindings(), content.skillBindings()
        );
    }

    private AgentDefinition visibleDefinition(SecurityContext context, Long definitionId) {
        Objects.requireNonNull(context, "context must not be null");
        MetadataOwner accessScope = MetadataOwner.tenant(context.appId(), context.tenantId());
        return definitions.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope), definitionId)
                .orElseThrow(() -> new AgentMetadataNotFoundException("agent definition not found"));
    }

    private AgentDefinition mutableDefinition(SecurityContext context, Long definitionId) {
        AgentDefinition definition = visibleDefinition(context, definitionId);
        if ((definition.scope().scope() == io.saasforge.metadata.MetadataScope.APP)) {
            AgentDefinitionService.requirePlatformAdministrator(context);
        } else if (!definition.scope().equals(MetadataOwner.tenant(context.appId(), context.tenantId()))) {
            throw new AgentMetadataNotFoundException("agent definition not found");
        }
        return definition;
    }

    private AgentDraftViews.DraftView transientView(AgentDefinition definition) {
        return new AgentDraftViews.DraftView(
                null,
                definition.id(),
                AgentDefinitionService.scopeName(definition.scope()),
                false,
                null,
                AgentDraftContent.empty(),
                null,
                null,
                null,
                drafts.emptyVersion(definition.scope(), definition.id()),
                definition.updatedAt() == null ? definition.createdAt() : definition.updatedAt()
        );
    }

    private static AgentDraftViews.DraftView view(AgentDraft draft) {
        return new AgentDraftViews.DraftView(
                draft.id(),
                draft.definitionId(),
                AgentDefinitionService.scopeName(draft.scope()),
                true,
                draft.baseReleaseId(),
                draft.content(),
                draft.materializedReleaseId(),
                draft.materializedDraftVersionNo(),
                draft.materializedContentHash(),
                draft.versionNo(),
                draft.updatedAt()
        );
    }

    private static String requestHash(AgentDraftContent content) {
        byte[] canonical = AgentCanonicalJson.canonicalBytes(OBJECT_MAPPER.valueToTree(content));
        try {
            return Sha256Digests.bytes(canonical);
        } finally {
            java.util.Arrays.fill(canonical, (byte) 0);
        }
    }

    private static String resetRequestHash(Long releaseId, AgentDraftContent content) {
        return sha256(releaseId + ":" + requestHash(content));
    }

    private static String sha256(String value) {
        return Sha256Digests.bytes(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static Long actorId(SecurityContext context) {
        return context.actor().actorId();
    }

    private static ApplicationException conflict(String code, String message) {
        return new ApplicationException(ErrorType.CONFLICT, code, message);
    }
}

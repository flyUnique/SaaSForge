package io.saasforge.agent.application.definition;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.agent.application.security.AgentCallerContexts;
import io.saasforge.metadata.MetadataScope;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.definition.AgentAlias;
import io.saasforge.agent.core.definition.AgentAliasStatus;
import io.saasforge.agent.core.definition.AgentDefinition;
import io.saasforge.agent.core.definition.AgentDefinitionStatus;
import io.saasforge.agent.core.definition.AgentDefinitionCodeConflictException;
import io.saasforge.agent.core.definition.AgentExecutionMode;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding;
import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.agent.core.definition.AgentReleaseContentHasher;
import io.saasforge.agent.core.definition.AgentReleaseNumberAllocation;
import io.saasforge.agent.core.definition.AgentReleaseSkillBinding;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.agent.core.definition.AgentReleaseValidator;
import io.saasforge.agent.core.idempotency.AgentIdempotencyConflictException;
import io.saasforge.agent.core.scope.AgentMetadataNotFoundException;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.skill.AgentSkillRef;
import io.saasforge.agent.core.skill.AgentSkillDependencyTraversal;
import io.saasforge.agent.core.skill.AgentSkillRelease;
import io.saasforge.agent.core.skill.AgentSkillReleaseStatus;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentPublicationSelectionPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeMetadataOwner;

import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentModelProfileCompatibilityPort;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.runtime.CapabilityExecutor;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.SecurityContext;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionOperations;

public final class AgentDefinitionService {

    private static final int MAX_PAGE_SIZE = 500;
    private static final int DETAIL_LIMIT = 500;
    private static final Set<String> REQUIRED_NATIVE_CAPABILITIES = Set.of(
            "MULTI_MESSAGE",
            "NATIVE_TOOL_CALLING",
            "STRUCTURED_OUTPUT"
    );
    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    private final AgentDefinitionRepository definitions;
    private final AgentReleaseRepository releases;
    private final AgentAliasRepository aliases;
    private final AgentCapabilityRepository capabilities;
    private final AgentSkillReleaseRepository skillReleases;
    private final AgentReleaseValidator releaseValidator;
    private final AgentModelProfileCompatibilityPort modelProfiles;
    private final List<CapabilityExecutor> executors;
    private final TransactionOperations transactions;
    private final Supplier<Long> idSupplier;
    private final Clock clock;
    private final AgentPublicationSelectionPort selections;

    public AgentDefinitionService(
            AgentDefinitionRepository definitions,
            AgentReleaseRepository releases,
            AgentAliasRepository aliases,
            AgentCapabilityRepository capabilities,
            AgentSkillReleaseRepository skillReleases,
            AgentReleaseValidator releaseValidator,
            AgentModelProfileCompatibilityPort modelProfiles,
            List<CapabilityExecutor> executors,
            TransactionOperations transactions,
            Supplier<Long> idSupplier,
            Clock clock,
            AgentPublicationSelectionPort selections
    ) {
        this.definitions = Objects.requireNonNull(definitions, "definitions must not be null");
        this.releases = Objects.requireNonNull(releases, "releases must not be null");
        this.aliases = Objects.requireNonNull(aliases, "aliases must not be null");
        this.capabilities = Objects.requireNonNull(capabilities, "capabilities must not be null");
        this.skillReleases = Objects.requireNonNull(skillReleases, "skillReleases must not be null");
        this.releaseValidator = releaseValidator;
        this.modelProfiles = modelProfiles;
        this.executors = List.copyOf(Objects.requireNonNull(executors, "executors must not be null"));
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.selections = Objects.requireNonNull(selections);
    }

    public AgentDefinitionViews.DefinitionPage list(
            SecurityContext context,
            int pageSize,
            Long afterDefinitionId
    ) {
        MetadataOwner accessScope = accessScope(context);
        int limit = pageSize(pageSize);
        List<AgentDefinition> rows = definitions.listVisible(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope),
                afterDefinitionId == null ? 0L : Math.max(0L, afterDefinitionId),
                limit + 1
        );
        Long next = rows.size() > limit ? rows.get(limit - 1).id() : null;
        return new AgentDefinitionViews.DefinitionPage(
                rows.stream().limit(limit).map(AgentDefinitionService::definitionSummary).toList(),
                next
        );
    }

    public AgentDefinitionViews.DefinitionDetail get(SecurityContext context, Long definitionId) {
        MetadataOwner accessScope = accessScope(context);
        AgentDefinition definition = definitions.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope), definitionId)
                .orElseThrow(() -> new AgentMetadataNotFoundException("agent definition not found"));
        return detail(accessScope, definition);
    }

    public AgentDefinitionViews.DefinitionDetail create(
            SecurityContext context,
            AgentDefinitionCommands.CreateDefinition command
    ) {
        AgentCallerContexts.requireAuthenticated(context);
        return transactions.execute(status -> {
            MetadataOwner rowScope = rowScope(context, command.scope());
            selections.lock(selectionKey(rowScope, command.code()));
            if (definitions.findExactByCode(rowScope, command.code()).isPresent()) {
                throw new AgentDefinitionCodeConflictException();
            }
            Instant now = Instant.now(clock);
            AgentDefinition definition = AgentDefinition.create(
                    idSupplier.get(),
                    rowScope,
                    command.code(),
                    command.name(),
                    command.description(),
                    actorId(context),
                    now
            );
            definitions.insert(definition);
            return new AgentDefinitionViews.DefinitionDetail(definitionSummary(definition), List.of(), List.of());
        });
    }

    public AgentDefinitionViews.ReleaseDetail createRelease(
            SecurityContext context,
            AgentDefinitionCommands.CreateRelease command
    ) {
        AgentCallerContexts.requireAuthenticated(context);
        return transactions.execute(status -> {
            MetadataOwner rowScope = rowScope(context, command.scope());
            AgentDefinition definition = exactDefinition(rowScope, command.definitionId());
            selections.lock(selectionKey(rowScope, definition.code()));
            definition = exactDefinition(rowScope, command.definitionId());
            AgentReleaseContent content = releaseContent(command);
            AgentRelease existing = releases.findByDefinitionAndIdempotencyKey(
                    rowScope,
                    definition.id(),
                    command.idempotencyKey()
            ).orElse(null);
            if (existing != null) {
                // A committed request remains recoverable after pause, retirement or shadowing.
                if (!command.capabilityRefs().equals(Set.copyOf(existing.capabilityBindings().stream()
                            .map(AgentReleaseCapabilityBinding::capabilityRef).toList()))
                        || !command.skillRefs().equals(Set.copyOf(existing.skillBindings().stream()
                            .map(AgentReleaseSkillBinding::skillRef).toList()))
                        || !existing.requestHash().equals(requestHash(rowScope, command, content,
                            existing.capabilityBindings(), existing.skillBindings()))) {
                    throw new AgentIdempotencyConflictException(
                            command.idempotencyKey(),
                            "agent release idempotency key has already been used with a different request hash"
                    );
                }
                return releaseDetail(existing);
            }
            requireActive(definition);
            requireAiRuntime();
            releaseValidator.validate(content);
            requireCompatibleModel(context, content);
            MetadataOwner dependencyAccessScope = capabilityAccessScope(context, command.scope());
            List<AgentReleaseCapabilityBinding> bindings = capabilityBindings(
                    dependencyAccessScope,
                    command
            );
            List<AgentReleaseSkillBinding> skillBindings = skillBindings(
                    dependencyAccessScope,
                    command
            );
            validateSkillClosure(dependencyAccessScope, skillBindings);
            String requestHash = requestHash(rowScope, command, content, bindings, skillBindings);
            Instant now = Instant.now(clock);
            AgentReleaseNumberAllocation allocation = definitions.advanceReleaseSequence(
                    rowScope,
                    definition.id(),
                    definition.versionNo(),
                    definition.lastReleaseNo(),
                    now
            ).orElseThrow(() -> conflict("AGENT_METADATA_VERSION_CONFLICT", "agent definition version conflict"));
            AgentRelease release = AgentRelease.stage(
                    idSupplier.get(),
                    rowScope,
                    definition.id(),
                    allocation.releaseNo(),
                    content,
                    bindings,
                    skillBindings,
                    command.idempotencyKey(),
                    requestHash,
                    actorId(context),
                    now
            );
            releases.insert(release);
            return releaseDetail(releases.findByDefinitionAndIdempotencyKey(
                    rowScope,
                    definition.id(),
                    command.idempotencyKey()
            ).orElse(release));
        });
    }

    public AgentDefinitionViews.ReleaseDetail publish(
            SecurityContext context,
            AgentDefinitionCommands.PublishRelease command
    ) {
        AgentCallerContexts.requireAuthenticated(context);
        return transactions.execute(status -> {
            MetadataOwner rowScope = rowScope(context, command.scope());
            var parent = exactDefinition(rowScope, command.definitionId());
            var selectionKey = selectionKey(rowScope, parent.code());
            selections.lock(selectionKey);
            requireActive(exactDefinition(rowScope, command.definitionId()));
            AgentRelease release = exactRelease(rowScope, command.releaseId(), command.definitionId());
            requireAiRuntime();
            releaseValidator.validate(release.content());
            requireCompatibleModel(context, release.content());
            new AgentReleaseDependencyValidator(capabilities, skillReleases, executors)
                    .validate(context, capabilityAccessScope(context, command.scope()), release, modelProfiles);
            Instant now = Instant.now(clock);
            AgentRelease next = release.activate(actorId(context), now);
            if (!releases.updateStatusIfVersionMatches(next, command.expectedVersionNo())) {
                throw conflict("AGENT_METADATA_VERSION_CONFLICT", "agent release version conflict");
            }
            selections.select(context, selectionKey, next.definitionId(), next.id(), false);
            return releaseDetail(releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(rowScope), command.releaseId()).orElse(next));
        });
    }

    public AgentDefinitionViews.AliasView putAlias(
            SecurityContext context,
            AgentDefinitionCommands.PutAlias command
    ) {
        AgentCallerContexts.requireAuthenticated(context);
        return transactions.execute(status -> {
            MetadataOwner rowScope = rowScope(context, command.scope());
            var parent = exactDefinition(rowScope, command.definitionId());
            var selectionKey = selectionKey(rowScope, parent.code());
            selections.lock(selectionKey);
            requireActive(exactDefinition(rowScope, command.definitionId()));
            AgentRelease release = exactRelease(rowScope, command.releaseId(), command.definitionId());
            if (release.status() != AgentReleaseStatus.ACTIVE) {
                throw badRequest("AGENT_RELEASE_NOT_ACTIVE", "agent alias can only target an ACTIVE release");
            }
            skillReleases.lockRunDependencies(rowScope, release.id());
            AgentAlias existing = aliases.findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(rowScope), command.definitionId(), command.aliasCode())
                    .filter(alias -> alias.scope().equals(rowScope))
                    .orElse(null);
            if (existing == null) {
                if (command.expectedVersionNo() != 0L) {
                    throw conflict("AGENT_METADATA_VERSION_CONFLICT", "agent alias version conflict");
                }
                Instant now = Instant.now(clock);
                AgentAlias alias = new AgentAlias(
                        idSupplier.get(),
                        rowScope,
                        command.definitionId(),
                        command.aliasCode(),
                        command.releaseId(),
                        AgentAliasStatus.ACTIVE,
                        actorId(context),
                        now,
                        null,
                        null,
                        1L
                );
                aliases.insert(alias);
                return aliasView(alias);
            }
            // A paused route may need a replacement target before it can be enabled.
            // Changing its exact binding never changes the directory status.
            Instant now = Instant.now(clock);
            if (!aliases.compareAndSetRelease(
                    rowScope,
                    existing.id(),
                    command.expectedVersionNo(),
                    command.releaseId(),
                    actorId(context),
                    now
            )) {
                throw conflict("AGENT_METADATA_VERSION_CONFLICT", "agent alias version conflict");
            }
            AgentAlias next = aliases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(rowScope), existing.id()).orElseThrow();
            return aliasView(next);
        });
    }

    private List<AgentReleaseCapabilityBinding> capabilityBindings(
            MetadataOwner accessScope,
            AgentDefinitionCommands.CreateRelease command
    ) {
        return command.capabilityRefs().stream()
                .map(ref -> capabilityBinding(accessScope, ref))
                .toList();
    }

    private AgentReleaseCapabilityBinding capabilityBinding(MetadataOwner accessScope, AgentCapabilityRef ref) {
        AgentCapabilityVersion version = capabilities.findVisibleVersionByRef(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope), ref)
                .orElseThrow(() -> new AgentMetadataNotFoundException("agent capability version not found"));
        if (version.status() != AgentCapabilityVersionStatus.ACTIVE) {
            throw badRequest("AGENT_CAPABILITY_NOT_ACTIVE", "agent capability version is not ACTIVE");
        }
        if (!hasExecutor(version)) {
            throw badRequest(
                    "AGENT_CAPABILITY_EXECUTOR_UNAVAILABLE",
                    "agent capability executor is unavailable"
            );
        }
        return new AgentReleaseCapabilityBinding(
                version.id(),
                version.ref(),
                version.riskLevel(),
                version.minimumApprovalMode()
        );
    }

    private boolean hasExecutor(AgentCapabilityVersion version) {
        return executors.stream()
                .anyMatch(executor -> executor.executionTarget() == version.executionTarget() && executor.supports(version));
    }

    private List<AgentReleaseSkillBinding> skillBindings(
            MetadataOwner accessScope,
            AgentDefinitionCommands.CreateRelease command
    ) {
        return command.skillRefs().stream()
                .map(ref -> skillBinding(accessScope, ref))
                .toList();
    }

    private AgentReleaseSkillBinding skillBinding(MetadataOwner accessScope, AgentSkillRef ref) {
        AgentSkillRelease release = skillReleases
                .findVisibleByDefinitionCodeAndReleaseNo(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope), ref.skillCode(), ref.releaseNo())
                .orElseThrow(() -> new AgentMetadataNotFoundException("agent skill release not found"));
        if (release.status() != AgentSkillReleaseStatus.ACTIVE) {
            throw badRequest("AGENT_SKILL_NOT_ACTIVE", "agent skill release is not ACTIVE");
        }
        return new AgentReleaseSkillBinding(
                release.id(),
                ref,
                release.contentHash()
        );
    }

    private void validateSkillClosure(
            MetadataOwner accessScope,
            List<AgentReleaseSkillBinding> directBindings
    ) {
        var traversal = new AgentSkillDependencyTraversal();
        try {
            for (AgentReleaseSkillBinding binding : directBindings) {
                validateSkillClosure(accessScope, binding.skillReleaseId(), traversal);
            }
        } catch (ApplicationException exception) {
            if ("AGENT_SKILL_DEPENDENCY_CYCLE".equals(exception.errorCode())) {
                throw badRequest("AGENT_SKILL_DEPENDENCY_CYCLE", "agent skill dependencies contain a cycle");
            }
            throw exception;
        }
    }

    private void validateSkillClosure(
            MetadataOwner accessScope,
            Long releaseId,
            AgentSkillDependencyTraversal traversal
    ) {
        if (!traversal.enter(releaseId)) return;
        AgentSkillRelease release = skillReleases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope), releaseId)
                .orElseThrow(() -> new AgentMetadataNotFoundException("agent skill release not found"));
        if (release.status() != AgentSkillReleaseStatus.ACTIVE) {
            throw badRequest("AGENT_SKILL_NOT_ACTIVE", "agent skill release is not ACTIVE");
        }

        release.skillDependencies().forEach(dependency -> validateSkillClosure(
                accessScope,
                dependency.skillReleaseId(),
                traversal
        ));
        traversal.leave(releaseId);
    }

    private void requireAiRuntime() {
        if (releaseValidator == null || modelProfiles == null) {
            throw new ApplicationException(ErrorType.BUSINESS, "AI_FEATURE_UNAVAILABLE", "AI feature is not configured");
        }
    }

    public void requireCompatibleModel(SecurityContext context, AgentReleaseContent content) {
        requireAiRuntime();
        modelProfiles.requireCompatible(context, content);
    }

    private AgentReleaseContent releaseContent(AgentDefinitionCommands.CreateRelease command) {
        return new AgentReleaseContent(
                AgentExecutionMode.AGENT_LOOP,
                command.modelProfileCode(),
                REQUIRED_NATIVE_CAPABILITIES,
                command.systemInstruction(),
                command.inputMessageClassification(),
                command.outputMessageClassification(),
                command.outputSchema(),
                command.retentionPolicy(),
                command.timingPolicy(),
                command.audiences(),
                command.allowedPrincipalTypes(),
                command.allowedAuthenticationMethods(),
                command.maxModelTurns(),
                command.maxToolCalls(),
                command.maxWriteActions(),
                command.maxWallClockMillis(),
                command.maxInputTokens(),
                command.maxOutputTokens(),
                command.maxOutputBytes(),
                command.minimumRiskLevel(),
                command.minimumApprovalMode(),
                command.modelParameterOverrides(),
                command.conversationExperience()
        );
    }

    private AgentRelease exactRelease(MetadataOwner rowScope, Long releaseId, Long definitionId) {
        AgentRelease release = releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(rowScope), releaseId)
                .filter(row -> row.scope().equals(rowScope))
                .orElseThrow(() -> new AgentMetadataNotFoundException("agent release not found"));
        if (!release.definitionId().equals(definitionId)) {
            throw new AgentMetadataNotFoundException("agent release not found");
        }
        return release;
    }

    private AgentDefinition exactDefinition(MetadataOwner rowScope, Long definitionId) {
        return definitions.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(rowScope), definitionId)
                .filter(row -> row.scope().equals(rowScope))
                .orElseThrow(() -> new AgentMetadataNotFoundException("agent definition not found"));
    }

    private static void requireActive(AgentDefinition definition) {
        if (definition.status() != AgentDefinitionStatus.ACTIVE) {
            throw conflict("AGENT_DEFINITION_NOT_ACTIVE", "agent definition is not ACTIVE");
        }
    }

    private AgentDefinitionViews.DefinitionDetail detail(MetadataOwner accessScope, AgentDefinition definition) {
        return new AgentDefinitionViews.DefinitionDetail(
                definitionSummary(definition),
                releases.listVisibleByDefinition(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope), definition.id(), null, DETAIL_LIMIT).stream()
                        .map(AgentDefinitionService::releaseDetail)
                        .toList(),
                aliases.listVisibleByDefinition(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope), definition.id(), 0L, DETAIL_LIMIT).stream()
                        .map(AgentDefinitionService::aliasView)
                        .toList()
        );
    }

    private static AgentDefinitionViews.DefinitionSummary definitionSummary(AgentDefinition definition) {
        return new AgentDefinitionViews.DefinitionSummary(
                definition.id(),
                scopeName(definition.scope()),
                definition.code(),
                definition.name(),
                definition.description(),
                definition.status(),
                definition.lastReleaseNo(),
                definition.versionNo(),
                definition.createdAt(),
                definition.updatedAt() == null ? definition.createdAt() : definition.updatedAt()
        );
    }

    private static AgentDefinitionViews.ReleaseDetail releaseDetail(AgentRelease release) {
        AgentReleaseContent content = release.content();
        return new AgentDefinitionViews.ReleaseDetail(
                release.id(),
                release.definitionId(),
                scopeName(release.scope()),
                release.releaseNo(),
                release.status(),
                new AgentDefinitionViews.ReleaseContentView(
                        content.modelProfileCode(),
                        content.requiredProviderCapabilities(),
                        content.inputMessageClassification(),
                        content.outputMessageClassification(),
                        AgentCanonicalJson.sha256Hex(content.outputSchema()),
                        new AgentDefinitionViews.RetentionPolicyView(
                                content.retentionPolicy().messageContent().toString(),
                                content.retentionPolicy().toolArguments().toString(),
                                content.retentionPolicy().toolResult().toString(),
                                content.retentionPolicy().approvalFrozenArguments().toString()
                        ),
                        new AgentDefinitionViews.TimingPolicyView(content.timingPolicy().approvalTtl().toString()),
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
                        true,
                        content.systemInstruction().getBytes(StandardCharsets.UTF_8).length,
                        sha256Hex(content.systemInstruction())
                ),
                release.capabilityBindings().stream()
                        .map(binding -> new AgentDefinitionViews.CapabilityBindingView(
                                binding.capabilityVersionId(),
                                binding.capabilityRef().capabilityCode(),
                                binding.capabilityRef().capabilityVersion(),
                                binding.riskLevel(),
                                binding.minimumApprovalMode()
                        ))
                        .toList(),
                release.skillBindings().stream()
                        .map(binding -> new AgentDefinitionViews.SkillBindingView(
                                binding.skillReleaseId(),
                                binding.skillRef().skillCode(),
                                binding.skillRef().releaseNo(),
                                binding.contentHash()
                        ))
                        .toList(),
                release.idempotencyKey(),
                release.requestHash(),
                release.contentHash(),
                release.createdBy(),
                release.createdAt(),
                release.publishedBy(),
                release.publishedAt(),
                release.retiredBy(),
                release.retiredAt(),
                release.versionNo()
        );
    }

    private static AgentDefinitionViews.AliasView aliasView(AgentAlias alias) {
        return new AgentDefinitionViews.AliasView(
                alias.id(),
                alias.definitionId(),
                alias.code(),
                alias.releaseId(),
                alias.status(),
                alias.createdBy(),
                alias.createdAt(),
                alias.updatedBy(),
                alias.updatedAt(),
                alias.versionNo()
        );
    }

    private static String requestHash(
            MetadataOwner scope,
            AgentDefinitionCommands.CreateRelease command,
            AgentReleaseContent content,
            List<AgentReleaseCapabilityBinding> bindings,
            List<AgentReleaseSkillBinding> skillBindings
    ) {
        ObjectNode root = OBJECT_MAPPER.createObjectNode();
        root.put("scope", scopeName(scope));
        root.put("appId", scope.appId());
        if (scope.tenantId() != null) {
            root.put("tenantId", scope.tenantId());
        }
        root.put("definitionId", command.definitionId());
        root.put("idempotencyKey", command.idempotencyKey());
        root.put("contentHash", AgentReleaseContentHasher.sha256Hex(content, bindings, skillBindings));
        ArrayNode bindingNodes = root.putArray("capabilityBindings");
        bindings.stream()
                .sorted(Comparator.comparing(AgentReleaseCapabilityBinding::capabilityVersionId))
                .forEach(binding -> {
                    ObjectNode node = bindingNodes.addObject();
                    node.put("capabilityVersionId", binding.capabilityVersionId());
                    node.put("capabilityCode", binding.capabilityRef().capabilityCode());
                    node.put("capabilityVersion", binding.capabilityRef().capabilityVersion());
                });
        ArrayNode skillBindingNodes = root.putArray("skillBindings");
        skillBindings.stream()
                .sorted(Comparator.comparing(AgentReleaseSkillBinding::skillReleaseId))
                .forEach(binding -> {
                    ObjectNode node = skillBindingNodes.addObject();
                    node.put("skillReleaseId", binding.skillReleaseId());
                    node.put("skillCode", binding.skillRef().skillCode());
                    node.put("releaseNo", binding.skillRef().releaseNo());
                    node.put("contentHash", binding.contentHash());
                });
        return AgentCanonicalJson.sha256Hex(root);
    }

    private MetadataOwner accessScope(SecurityContext context) {
        Objects.requireNonNull(context, "context must not be null");
        return MetadataOwner.tenant(context.appId(), context.tenantId());
    }

    private MetadataOwner capabilityAccessScope(
            SecurityContext context,
            io.saasforge.metadata.MetadataScope scope
    ) {
        Objects.requireNonNull(context, "context must not be null");
        io.saasforge.agent.core.scope.AgentMetadataOwners.requireScope(scope);
        if (scope == io.saasforge.metadata.MetadataScope.APP) {
            return MetadataOwner.app(context.appId());
        }
        return accessScope(context);
    }

    private MetadataOwner rowScope(SecurityContext context, io.saasforge.metadata.MetadataScope scope) {
        Objects.requireNonNull(context, "context must not be null");
        io.saasforge.agent.core.scope.AgentMetadataOwners.requireScope(scope);
        if (scope == io.saasforge.metadata.MetadataScope.APP) {
            requirePlatformAdministrator(context);
            return MetadataOwner.app(context.appId());
        }
        return MetadataOwner.tenant(context.appId(), context.tenantId());
    }

    public static void requirePlatformAdministrator(SecurityContext context) {
        if (context == null || !context.isSuperAdmin() || !"ADMIN".equals(context.tenantContext().tenantType())) {
            throw new ApplicationException(
                    ErrorType.FORBIDDEN,
                    "AGENT_PLATFORM_ADMIN_REQUIRED",
                    "agent APP metadata mutation requires a platform administrator on an ADMIN tenant"
            );
        }
    }

    public static String scopeName(MetadataOwner scope) {
        return (scope.scope() == io.saasforge.metadata.MetadataScope.APP) ? "APP" : "TENANT";
    }

    private static int pageSize(int requested) {
        if (requested <= 0) {
            return 20;
        }
        return Math.min(requested, MAX_PAGE_SIZE);
    }

    private static NativeInstallationJournal.Key selectionKey(MetadataOwner scope, String code) {
        return new NativeInstallationJournal.Key("AGENT_RELEASE", new NativeMetadataOwner((scope.scope() == io.saasforge.metadata.MetadataScope.APP) ? MetadataScope.APP : MetadataScope.TENANT, scope.appId(), scope.tenantId()), code);
    }
    private static Long actorId(SecurityContext context) {
        return context.actor().actorId();
    }

    private static ApplicationException badRequest(String code, String message) {
        return new ApplicationException(ErrorType.BAD_REQUEST, code, message);
    }

    private static ApplicationException conflict(String code, String message) {
        return new ApplicationException(ErrorType.CONFLICT, code, message);
    }

    private static String sha256Hex(String value) {
        return Sha256Digests.bytes(value.getBytes(StandardCharsets.UTF_8));
    }

}

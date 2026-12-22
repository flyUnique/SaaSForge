package io.saasforge.agent.application.skill;

import io.saasforge.agent.application.definition.AgentDefinitionService;
import io.saasforge.agent.application.definition.AgentReleaseDependencyValidator;
import io.saasforge.agent.application.security.AgentCallerContexts;
import io.saasforge.agent.application.security.AgentManagementAccess;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.idempotency.AgentIdempotencyConflictException;
import io.saasforge.agent.core.skill.AgentSkillAction;
import io.saasforge.agent.core.skill.AgentSkillCapabilityDependency;
import io.saasforge.agent.core.skill.AgentSkillCatalogEntry;
import io.saasforge.agent.core.skill.AgentSkillContent;
import io.saasforge.agent.core.skill.AgentSkillContentHasher;
import io.saasforge.agent.core.skill.AgentSkillDefinition;
import io.saasforge.agent.core.skill.AgentSkillDefinitionStatus;
import io.saasforge.agent.core.skill.AgentSkillDependency;
import io.saasforge.agent.core.skill.AgentSkillRef;
import io.saasforge.agent.core.skill.AgentSkillRelease;
import io.saasforge.agent.core.skill.AgentSkillReleaseNumberAllocation;
import io.saasforge.agent.core.skill.AgentSkillReleaseStatus;
import io.saasforge.agent.port.metadata.AgentSkillLifecycleRepository;
import io.saasforge.agent.port.metadata.AgentSkillLifecycleRepository.Fact;
import io.saasforge.agent.port.metadata.AgentSkillLifecycleRepository.Key;
import io.saasforge.agent.port.metadata.AgentSkillLifecycleRepository.Receipt;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentPublicationSelectionPort;
import io.saasforge.agent.port.metadata.AgentSkillDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.runtime.CapabilityExecutor;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

public final class AgentSkillService {

    private static final int MAX_PAGE_SIZE = 500;
    private static final int DETAIL_LIMIT = 500;
    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    private final AgentSkillDefinitionRepository definitions;
    private final AgentSkillReleaseRepository releases;
    private final AgentCapabilityRepository capabilities;
    private final TransactionOperations transactions;
    private final Supplier<Long> idSupplier;
    private final Clock clock;
    private final AgentPublicationSelectionPort selections;
    private final AgentReleaseDependencyValidator dependencies;
    private final AgentManagementAccess access;
    private final AgentSkillLifecycleRepository lifecycle;
    private final AgentSkillImpactService impacts;

    public AgentSkillService(
            AgentSkillDefinitionRepository definitions,
            AgentSkillReleaseRepository releases,
            AgentCapabilityRepository capabilities,
            TransactionOperations transactions,
            Supplier<Long> idSupplier,
            Clock clock,
            AgentPublicationSelectionPort selections,
            List<CapabilityExecutor> executors,
            AgentManagementAccess access,
            AgentSkillLifecycleRepository lifecycle,
            AgentSkillImpactService impacts
    ) {
        this.definitions = Objects.requireNonNull(definitions, "definitions must not be null");
        this.releases = Objects.requireNonNull(releases, "releases must not be null");
        this.capabilities = Objects.requireNonNull(capabilities, "capabilities must not be null");
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.selections = Objects.requireNonNull(selections);
        this.dependencies = new AgentReleaseDependencyValidator(capabilities, releases, executors);
        this.access = Objects.requireNonNull(access);
        this.lifecycle = Objects.requireNonNull(lifecycle);
        this.impacts = Objects.requireNonNull(impacts);
    }

    public AgentSkillViews.DefinitionPage list(
            SecurityContext context,
            int pageSize,
            Long afterDefinitionId
    ) {
        return list(context, io.saasforge.metadata.MetadataScope.TENANT, pageSize, afterDefinitionId);
    }

    public AgentSkillViews.DefinitionPage list(
            SecurityContext context,
            io.saasforge.metadata.MetadataScope scope,
            int pageSize,
            Long afterDefinitionId
    ) {
        io.saasforge.agent.core.scope.AgentMetadataOwners.requireScope(scope);
        MetadataOwner tenantScope = accessScope(context);
        MetadataOwner accessScope = scope == io.saasforge.metadata.MetadataScope.APP
                ? MetadataOwner.app(tenantScope.appId()) : tenantScope;
        int limit = pageSize(pageSize);
        List<AgentSkillDefinition> rows = definitions.listVisible(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope),
                afterDefinitionId == null ? 0L : Math.max(0L, afterDefinitionId),
                limit + 1
        );
        Long next = rows.size() > limit ? rows.get(limit - 1).id() : null;
        return new AgentSkillViews.DefinitionPage(
                rows.stream().limit(limit).map(AgentSkillService::definitionSummary).toList(),
                next
        );
    }

    public record CatalogPage(List<AgentSkillCatalogEntry> items, Long nextDefinitionId) {
        public CatalogPage {
            items = List.copyOf(items);
        }
    }

    public CatalogPage availableSkills(SecurityContext context, Long afterDefinitionId, String keyword) {
        var scope = io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope(context));
        int limit = 100;
        var rows = definitions.catalog(scope, afterDefinitionId == null ? 0L : afterDefinitionId, limit + 1,
                keyword == null || keyword.isBlank() ? null : keyword.trim(), List.of());
        Long next = rows.size() > limit ? rows.get(limit - 1).definitionId() : null;
        return new CatalogPage(rows.stream().limit(limit).toList(), next);
    }

    public List<AgentSkillCatalogEntry> boundSkills(SecurityContext context, List<Long> releaseIds) {
        if (releaseIds.isEmpty()) return List.of();
        if (releaseIds.size() > 100 || releaseIds.stream().anyMatch(id -> id == null || id <= 0)) {
            throw new IllegalArgumentException("Expected up to 100 positive skill release IDs");
        }
        var scope = io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope(context));
        return definitions.catalog(scope, 0L, releaseIds.size(), null, releaseIds);
    }

    public AgentSkillViews.DefinitionDetail get(SecurityContext context, Long definitionId) {
        MetadataOwner accessScope = accessScope(context);
        AgentSkillDefinition definition = definitions.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope), definitionId)
                .orElseThrow(() -> notFound(
                        "AGENT_SKILL_DEFINITION_NOT_FOUND",
                        "agent skill definition not found"
                ));
        return detail(accessScope, definition);
    }

    public AgentSkillViews.DefinitionDetail create(
            SecurityContext context,
            AgentSkillCommands.CreateDefinition command
    ) {
        return transactions.execute(status -> {
            MetadataOwner rowScope = writeOwner(context, command.scope(), "manage");
            selections.lock(selectionKey(rowScope, command.code()));
            writeOwner(access.current(context), command.scope(), "manage");
            Instant now = Instant.now(clock);
            AgentSkillDefinition definition = AgentSkillDefinition.create(
                    idSupplier.get(),
                    rowScope,
                    command.code(),
                    command.name(),
                    command.description(),
                    actorType(context),
                    actorId(context),
                    now
            );
            definitions.insert(definition);
            return new AgentSkillViews.DefinitionDetail(definitionSummary(definition), List.of());
        });
    }

    public AgentSkillViews.ReleaseDetail createRelease(
            SecurityContext context,
            AgentSkillCommands.CreateRelease command
    ) {
        return transactions.execute(status -> {
            MetadataOwner rowScope = writeOwner(context, command.scope(), "manage");
            MetadataOwner dependencyScope = dependencyScope(context, command.scope());
            AgentSkillDefinition definition = exactDefinition(rowScope, command.definitionId());
            selections.lock(selectionKey(rowScope, definition.code()));
            writeOwner(access.current(context), command.scope(), "manage");
            definition = exactDefinition(rowScope, command.definitionId());
            AgentSkillContent content = new AgentSkillContent(
                    command.body(),
                    command.resourceRefs(),
                    command.applicability()
            );
            AgentSkillRelease existing = releases.findByDefinitionAndIdempotencyKey(
                    rowScope,
                    definition.id(),
                    command.idempotencyKey()
            ).orElse(null);
            if (existing != null) {
                if (!command.capabilityRefs().equals(Set.copyOf(existing.capabilityDependencies().stream()
                            .map(AgentSkillCapabilityDependency::capabilityRef).toList()))
                        || !command.skillRefs().equals(Set.copyOf(existing.skillDependencies().stream()
                            .map(AgentSkillDependency::skillRef).toList()))
                        || !existing.requestHash().equals(requestHash(rowScope, command, content,
                            existing.skillDependencies(), existing.capabilityDependencies()))) {
                    throw new AgentIdempotencyConflictException(
                            command.idempotencyKey(),
                            "agent skill release idempotency key has already been used with a different request hash"
                    );
                }
                return releaseDetail(existing);
            }
            if (definition.status() != AgentSkillDefinitionStatus.ACTIVE) {
                throw conflict("AGENT_SKILL_DEFINITION_NOT_ACTIVE", "agent skill definition is not ACTIVE");
            }
            List<AgentSkillDependency> skillDependencies = skillDependencies(dependencyScope, definition, command.skillRefs());
            List<AgentSkillCapabilityDependency> capabilityDependencies = capabilityDependencies(
                    dependencyScope,
                    command.capabilityRefs()
            );
            String requestHash = requestHash(rowScope, command, content, skillDependencies, capabilityDependencies);
            Instant now = Instant.now(clock);
            AgentSkillReleaseNumberAllocation allocation = definitions.advanceReleaseSequence(
                    rowScope,
                    definition.id(),
                    definition.versionNo(),
                    definition.lastReleaseNo(),
                    now
            ).orElseThrow(() -> conflict(
                    "AGENT_SKILL_DEFINITION_VERSION_CONFLICT",
                    "agent skill definition version conflict"
            ));
            AgentSkillRelease release = AgentSkillRelease.stage(
                    idSupplier.get(),
                    rowScope,
                    definition.id(),
                    allocation.releaseNo(),
                    content,
                    skillDependencies,
                    capabilityDependencies,
                    command.idempotencyKey(),
                    requestHash,
                    actorType(context),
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

    public AgentSkillViews.ReleaseDetail publish(
            SecurityContext context,
            AgentSkillCommands.PublishRelease command
    ) {
        return transactions.execute(status -> {
            MetadataOwner rowScope = writeOwner(context, command.scope(), "publish");
            var parent = exactDefinition(rowScope, command.definitionId());
            var selectionKey = selectionKey(rowScope, parent.code());
            selections.lock(selectionKey);
            var definition = exactDefinition(rowScope, command.definitionId());
            if (definition.status() != AgentSkillDefinitionStatus.ACTIVE) {
                throw conflict("AGENT_SKILL_DEFINITION_NOT_ACTIVE", "agent skill definition is not ACTIVE");
            }
            AgentSkillRelease release = exactRelease(rowScope, command.releaseId(), command.definitionId());
            if (release.status() != AgentSkillReleaseStatus.STAGED) {
                throw badRequest("AGENT_SKILL_RELEASE_NOT_STAGED", "agent skill release is not STAGED");
            }
            requireVersion(release, command.expectedVersionNo());
            var closure = dependencies.validateSkillContent(rowScope, definition.code(), release.content(),
                    release.skillDependencies(), release.capabilityDependencies());
            dependencies.lockForPublication(rowScope, closure);
            writeOwner(access.current(context), command.scope(), "publish");
            Instant now = Instant.now(clock);
            AgentSkillRelease next = release.activate(actorType(context), actorId(context), now);
            if (!releases.updateStatusIfVersionMatches(next, command.expectedVersionNo())) {
                throw conflict("AGENT_SKILL_RELEASE_VERSION_CONFLICT", "agent skill release version conflict");
            }
            selections.select(context, selectionKey, next.definitionId(), next.id(), false);
            return releaseDetail(releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(rowScope), command.releaseId()).orElse(next));
        });
    }

    public AgentSkillViews.Operation operation(SecurityContext context, MetadataScope scope, String idempotencyKey) {
        var key = operationKey(context, scope, idempotencyKey);
        var receipt = lifecycle.find(key).orElseThrow(() ->
                notFound("AGENT_SKILL_OPERATION_NOT_FOUND", "agent skill operation not found"));
        requirePermission(context, receipt.action().actionCode());
        recheckOperation(context, key, receipt.action());
        return operation(key, receipt);
    }

    public AgentSkillViews.Operation abandon(SecurityContext context, AgentSkillCommands.ReleaseAction command) {
        return apply(context, command, AgentSkillAction.ABANDON);
    }

    public AgentSkillViews.Operation retire(SecurityContext context, AgentSkillCommands.ReleaseAction command) {
        return apply(context, command, AgentSkillAction.RETIRE);
    }

    public AgentSkillViews.Operation securityRetire(SecurityContext context, AgentSkillCommands.ReleaseAction command) {
        return apply(context, command, AgentSkillAction.SECURITY_RETIRE);
    }

    public AgentSkillViews.Operation deleteEmpty(SecurityContext context, AgentSkillCommands.DeleteEmpty command) {
        return apply(context, command, AgentSkillAction.DELETE_EMPTY);
    }

    private AgentSkillViews.Operation apply(SecurityContext context, AgentSkillCommands.LifecycleCommand command,
            AgentSkillAction action) {
        return transactions.execute(status -> {
            Key key = operationKey(context, command.scope(), command.idempotencyKey());
            requirePermission(context, action.actionCode());
            String hash = AgentCanonicalJson.sha256Value(List.of(action, command));
            lifecycle.lockRequest(key);
            var existing = lifecycle.find(key);
            if (existing.isPresent()) {
                var receipt = existing.get();
                // A duplicate can wait behind the first transaction. Recheck the actual
                // action as well as read access before returning any previous result.
                var current = recheckOperation(context, key, action);
                if (receipt.action() != action) {
                    requirePermission(context, receipt.action().actionCode());
                    requirePermission(current, receipt.action().actionCode());
                }
                if (receipt.action() != action || !receipt.requestHash().equals(hash)) {
                    throw conflict("AGENT_SKILL_OPERATION_KEY_CONFLICT", "operation key already used for another request");
                }
                return operation(key, receipt);
            }
            // The request lock only serializes retries. Use the native installation lock
            // order for all writers sharing this owner and code, then refresh under lock.
            var initial = exactDefinition(key.owner(), command.definitionId());
            var selection = selectionKey(key.owner(), initial.code());
            selections.lock(selection);
            releases.lockExactHistory(key.owner(), initial.id());
            var parent = exactDefinition(key.owner(), initial.id());
            recheckOperation(context, key, action);
            Instant now = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
            Long releaseId = null;
            String impactJson = "{}";
            if (command instanceof AgentSkillCommands.ReleaseAction change) {
                releaseId = change.releaseId();
                impactJson = action == AgentSkillAction.ABANDON
                        ? abandonLocked(parent, change, now)
                        : retireLocked(context, action, parent, change, selection, now);
            } else {
                deleteLocked(parent, command.expectedVersionNo());
            }
            var receipt = new Receipt(idSupplier.get(), action, parent.id(), releaseId,
                    Math.addExact(command.expectedVersionNo(), 1L), hash, now);
            lifecycle.append(new Fact(key, receipt, actorType(context), parent.code(), command.expectedVersionNo(),
                    command.reason(), context.traceId(), impactJson));
            return operation(key, receipt);
        });
    }

    private String abandonLocked(AgentSkillDefinition parent, AgentSkillCommands.ReleaseAction command, Instant now) {
        var release = exactRelease(parent.scope(), command.releaseId(), parent.id());
        requireVersion(release, command.expectedVersionNo());
        if (release.status() != AgentSkillReleaseStatus.STAGED) {
            throw badRequest("AGENT_SKILL_RELEASE_NOT_STAGED", "agent skill release is not STAGED");
        }
        var snapshot = impacts.abandonmentSnapshot(parent.scope(), parent.id(), release.id());
        if (snapshot.blocked()) {
            throw conflict("AGENT_SKILL_RELEASE_IN_USE", "agent skill release is in use");
        }
        if (!lifecycle.abandonStaged(release, now)) {
            throw conflict("AGENT_SKILL_RELEASE_VERSION_CONFLICT", "agent skill release version conflict");
        }
        return snapshot.impactJson();
    }

    private String retireLocked(SecurityContext context, AgentSkillAction action, AgentSkillDefinition parent,
            AgentSkillCommands.ReleaseAction command, NativeInstallationJournal.Key selection, Instant now) {
        var release = exactRelease(parent.scope(), command.releaseId(), parent.id());
        requireVersion(release, command.expectedVersionNo());
        if (release.status() != AgentSkillReleaseStatus.ACTIVE) {
            throw badRequest("AGENT_SKILL_RELEASE_NOT_ACTIVE", "agent skill release is not ACTIVE");
        }
        var snapshot = action == AgentSkillAction.SECURITY_RETIRE
                ? impacts.snapshot(parent.scope(), parent.id(), release.id())
                : impacts.ordinarySnapshot(parent.scope(), parent.id(), release.id());
        if (action != AgentSkillAction.SECURITY_RETIRE && snapshot.blocked()) {
            throw conflict("AGENT_SKILL_RELEASE_IN_USE", "agent skill release is in use");
        }
        var next = release.retire(actorType(context), actorId(context), now);
        if (!releases.updateStatusIfVersionMatches(next, command.expectedVersionNo())) {
            throw conflict("AGENT_SKILL_RELEASE_VERSION_CONFLICT", "agent skill release version conflict");
        }
        selections.clearIfSelected(context, selection, next.definitionId(), next.id());
        return snapshot.impactJson();
    }

    private void deleteLocked(AgentSkillDefinition definition, long expectedVersionNo) {
        if (definition.versionNo() != expectedVersionNo) {
            throw conflict("AGENT_SKILL_DEFINITION_VERSION_CONFLICT", "agent skill definition version conflict");
        }
        if (definition.lastReleaseNo() != 0 || !lifecycle.deleteEmptyDefinition(definition, expectedVersionNo)) {
            throw conflict("AGENT_SKILL_DEFINITION_NOT_EMPTY", "agent skill definition has retained history or bindings");
        }
    }

    private Key operationKey(SecurityContext context, MetadataScope scope, String idempotencyKey) {
        var owner = writeOwner(context, scope, "read");
        return new Key(owner, context.tenantId(), actorId(context), io.saasforge.agent.core.directory.AgentDirectories.requireOperationKey(idempotencyKey));
    }

    private SecurityContext recheckOperation(SecurityContext caller, Key key, AgentSkillAction action) {
        var current = access.current(caller);
        writeOwner(current, key.owner().scope(), "read");
        requirePermission(current, action.actionCode());
        return current;
    }

    private MetadataOwner writeOwner(SecurityContext context, MetadataScope scope, String action) {
        AgentCallerContexts.requireDirectoryOperator(context);
        var owner = rowScope(context, scope);
        requirePermission(context, action);
        return owner;
    }

    private void requirePermission(SecurityContext context, String action) {
        if (!access.allowed(context, "agent:skill", action)) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "AUTH_FORBIDDEN", "agent skill operation access denied");
        }
    }

    private static AgentSkillViews.Operation operation(Key key, Receipt receipt) {
        return new AgentSkillViews.Operation(receipt.operationId(), key.idempotencyKey(), receipt.action(),
                scopeName(key.owner()), receipt.definitionId(), receipt.releaseId(),
                switch (receipt.action()) {
                    case DELETE_EMPTY -> "DELETED";
                    case ABANDON -> "ABANDONED";
                    case RETIRE, SECURITY_RETIRE -> "RETIRED";
                },
                receipt.versionNo(), receipt.occurredAt());
    }

    private static void requireVersion(AgentSkillRelease release, long expectedVersionNo) {
        if (release.versionNo() != expectedVersionNo) {
            throw conflict("AGENT_SKILL_RELEASE_VERSION_CONFLICT", "agent skill release version conflict");
        }
    }

    private List<AgentSkillDependency> skillDependencies(
            MetadataOwner dependencyScope,
            AgentSkillDefinition definition,
            Set<AgentSkillRef> skillRefs
    ) {
        return skillRefs.stream()
                .map(ref -> skillDependency(dependencyScope, definition, ref))
                .toList();
    }

    private AgentSkillDependency skillDependency(
            MetadataOwner dependencyScope,
            AgentSkillDefinition definition,
            AgentSkillRef ref
    ) {
        AgentSkillRelease release = releases.findVisibleByDefinitionCodeAndReleaseNo(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(dependencyScope),
                ref.skillCode(),
                ref.releaseNo()
        ).orElseThrow(() -> notFound("AGENT_SKILL_DEPENDENCY_NOT_FOUND", "agent skill dependency not found"));
        if (release.definitionId().equals(definition.id()) && release.scope().equals(definition.scope())) {
            throw badRequest("AGENT_SKILL_DEPENDENCY_SELF_REFERENCE", "agent skill cannot depend on itself");
        }
        if (release.status() != AgentSkillReleaseStatus.ACTIVE) {
            throw badRequest("AGENT_SKILL_DEPENDENCY_NOT_ACTIVE", "agent skill dependency is not ACTIVE");
        }
        return new AgentSkillDependency(release.id(), ref);
    }

    private List<AgentSkillCapabilityDependency> capabilityDependencies(
            MetadataOwner dependencyScope,
            Set<AgentCapabilityRef> capabilityRefs
    ) {
        return capabilityRefs.stream()
                .map(ref -> capabilityDependency(dependencyScope, ref))
                .toList();
    }

    private AgentSkillCapabilityDependency capabilityDependency(MetadataOwner dependencyScope, AgentCapabilityRef ref) {
        AgentCapabilityVersion version = capabilities.findVisibleVersionByRef(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(dependencyScope), ref)
                .orElseThrow(() -> notFound("AGENT_SKILL_DEPENDENCY_NOT_FOUND", "agent capability dependency not found"));
        if (version.status() != AgentCapabilityVersionStatus.ACTIVE) {
            throw badRequest("AGENT_SKILL_DEPENDENCY_NOT_ACTIVE", "agent capability dependency is not ACTIVE");
        }
        return new AgentSkillCapabilityDependency(version.id(), ref);
    }

    private AgentSkillRelease exactRelease(MetadataOwner rowScope, Long releaseId, Long definitionId) {
        AgentSkillRelease release = releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(rowScope), releaseId)
                .filter(row -> row.scope().equals(rowScope))
                .orElseThrow(() -> notFound("AGENT_SKILL_RELEASE_NOT_FOUND", "agent skill release not found"));
        if (!release.definitionId().equals(definitionId)) {
            throw notFound("AGENT_SKILL_RELEASE_NOT_FOUND", "agent skill release not found");
        }
        return release;
    }

    private AgentSkillDefinition exactDefinition(MetadataOwner rowScope, Long definitionId) {
        return definitions.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(rowScope), definitionId)
                .filter(row -> row.scope().equals(rowScope))
                .orElseThrow(() -> notFound(
                        "AGENT_SKILL_DEFINITION_NOT_FOUND",
                        "agent skill definition not found"
                ));
    }

    private AgentSkillViews.DefinitionDetail detail(
            MetadataOwner accessScope,
            AgentSkillDefinition definition
    ) {
        return new AgentSkillViews.DefinitionDetail(
                definitionSummary(definition),
                releases.listVisibleByDefinition(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope), definition.id(), null, DETAIL_LIMIT).stream()
                        .map(AgentSkillService::releaseDetail)
                        .toList()
        );
    }

    private static AgentSkillViews.DefinitionSummary definitionSummary(AgentSkillDefinition definition) {
        return new AgentSkillViews.DefinitionSummary(
                definition.id(),
                scopeName(definition.scope()),
                definition.code(),
                definition.name(),
                definition.description(),
                definition.status(),
                definition.lastReleaseNo(),
                definition.versionNo(),
                definition.createdAt(),
                definition.updatedAt()
        );
    }

    private static AgentSkillViews.ReleaseDetail releaseDetail(AgentSkillRelease release) {
        AgentSkillContent content = release.content();
        return new AgentSkillViews.ReleaseDetail(
                release.id(),
                release.definitionId(),
                scopeName(release.scope()),
                release.releaseNo(),
                release.status(),
                true,
                content.body().getBytes(StandardCharsets.UTF_8).length,
                sha256Hex(content.body()),
                AgentCanonicalJson.sha256Hex(content.resourceRefs()),
                AgentCanonicalJson.sha256Hex(content.applicability()),
                release.skillDependencies().stream()
                        .map(dependency -> new AgentSkillViews.SkillDependencyView(
                                dependency.skillReleaseId(),
                                dependency.skillRef().skillCode(),
                                dependency.skillRef().releaseNo()
                        ))
                        .toList(),
                release.capabilityDependencies().stream()
                        .map(dependency -> new AgentSkillViews.CapabilityDependencyView(
                                dependency.capabilityVersionId(),
                                dependency.capabilityRef().capabilityCode(),
                                dependency.capabilityRef().capabilityVersion()
                        ))
                        .toList(),
                release.idempotencyKey(),
                release.requestHash(),
                release.contentHash(),
                release.createdByType(),
                release.createdById(),
                release.createdAt(),
                release.publishedByType(),
                release.publishedById(),
                release.publishedAt(),
                release.retiredByType(),
                release.retiredById(),
                release.retiredAt(),
                release.versionNo()
        );
    }

    private static String requestHash(
            MetadataOwner scope,
            AgentSkillCommands.CreateRelease command,
            AgentSkillContent content,
            List<AgentSkillDependency> skillDependencies,
            List<AgentSkillCapabilityDependency> capabilityDependencies
    ) {
        ObjectNode root = OBJECT_MAPPER.createObjectNode();
        root.put("scope", scopeName(scope));
        root.put("appId", scope.appId());
        if (scope.tenantId() != null) {
            root.put("tenantId", scope.tenantId());
        }
        root.put("definitionId", command.definitionId());
        root.put("idempotencyKey", command.idempotencyKey());
        root.put("contentHash", AgentSkillContentHasher.sha256Hex(content, skillDependencies, capabilityDependencies));
        ArrayNode skillNodes = root.putArray("skillDependencies");
        skillDependencies.stream()
                .sorted(Comparator.comparing(AgentSkillDependency::skillReleaseId))
                .forEach(dependency -> {
                    ObjectNode node = skillNodes.addObject();
                    node.put("skillReleaseId", dependency.skillReleaseId());
                    node.put("skillCode", dependency.skillRef().skillCode());
                    node.put("releaseNo", dependency.skillRef().releaseNo());
                });
        ArrayNode capabilityNodes = root.putArray("capabilityDependencies");
        capabilityDependencies.stream()
                .sorted(Comparator.comparing(AgentSkillCapabilityDependency::capabilityVersionId))
                .forEach(dependency -> {
                    ObjectNode node = capabilityNodes.addObject();
                    node.put("capabilityVersionId", dependency.capabilityVersionId());
                    node.put("capabilityCode", dependency.capabilityRef().capabilityCode());
                    node.put("capabilityVersion", dependency.capabilityRef().capabilityVersion());
                });
        return AgentCanonicalJson.sha256Hex(root);
    }

    private MetadataOwner accessScope(SecurityContext context) {
        Objects.requireNonNull(context, "context must not be null");
        return MetadataOwner.tenant(context.appId(), context.tenantId());
    }

    private MetadataOwner dependencyScope(
            SecurityContext context,
            io.saasforge.metadata.MetadataScope scope
    ) {
        return rowScope(context, scope);
    }

    private MetadataOwner rowScope(SecurityContext context, io.saasforge.metadata.MetadataScope scope) {
        Objects.requireNonNull(context, "context must not be null");
        io.saasforge.agent.core.scope.AgentMetadataOwners.requireScope(scope);
        if (scope == io.saasforge.metadata.MetadataScope.APP) {
            AgentDefinitionService.requirePlatformAdministrator(context);
            return MetadataOwner.app(context.appId());
        }
        return MetadataOwner.tenant(context.appId(), context.tenantId());
    }

    private static String scopeName(MetadataOwner scope) {
        return (scope.scope() == io.saasforge.metadata.MetadataScope.APP) ? "APP" : "TENANT";
    }

    private static int pageSize(int requested) {
        if (requested <= 0) {
            return 20;
        }
        return Math.min(requested, MAX_PAGE_SIZE);
    }

    private static PrincipalType actorType(SecurityContext context) {
        return context.actor().actorType();
    }

    private static NativeInstallationJournal.Key selectionKey(MetadataOwner scope, String code) {
        return new NativeInstallationJournal.Key("AGENT_SKILL_RELEASE", new NativeMetadataOwner((scope.scope() == io.saasforge.metadata.MetadataScope.APP) ? MetadataScope.APP : MetadataScope.TENANT, scope.appId(), scope.tenantId()), code);
    }
    private static Long actorId(SecurityContext context) {
        return context.actor().actorId();
    }

    private static ApplicationException badRequest(String code, String message) {
        return new ApplicationException(ErrorType.BAD_REQUEST, code, message);
    }

    private static ApplicationException notFound(String code, String message) {
        return new ApplicationException(ErrorType.NOT_FOUND, code, message);
    }

    private static ApplicationException conflict(String code, String message) {
        return new ApplicationException(ErrorType.CONFLICT, code, message);
    }

    private static String sha256Hex(String value) {
        ObjectNode root = OBJECT_MAPPER.createObjectNode();
        root.put("value", value);
        return AgentCanonicalJson.sha256Hex(root);
    }
}

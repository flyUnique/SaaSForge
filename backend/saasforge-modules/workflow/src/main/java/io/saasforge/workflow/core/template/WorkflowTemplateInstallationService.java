package io.saasforge.workflow.core.template;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.common.json.JsonValues;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.graph.CompiledWorkflowRelease;
import io.saasforge.workflow.core.graph.WorkflowCompiledPayloadCodec;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.template.WorkflowTemplateTransitionValidator;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Target compilation precedes the short native publication transaction; no author draft is consumed. */
public final class WorkflowTemplateInstallationService {
    public record Content(String flowCode, String flowName, String serviceScope, List<WorkflowNodeTemplate> nodes,
            Map<String, Object> templateConfig, WorkflowGraphDefinition graphDefinition, String description) {
        public Content {
            if (flowCode == null || flowCode.isBlank() || !flowCode.equals(flowCode.trim()) || flowCode.length() > 100
                    || flowName == null || flowName.isBlank() || flowName.length() > 100) throw new IllegalArgumentException("Invalid workflow identity");
            nodes = List.copyOf(nodes); templateConfig = JsonValues.immutableMap(templateConfig, "templateConfig");
            Objects.requireNonNull(graphDefinition);
        }
        public static Content of(WorkflowTemplate value) {
            return new Content(value.flowCode(), value.flowName(), value.serviceScope(), value.nodes(), value.templateConfig(), value.graphDefinition(), value.description());
        }
        WorkflowTemplate snapshot(NativeMetadataOwner owner, Long id, int version, WorkflowTemplateStatus status,
                Map<String, Object> compiled, String hash, java.time.Instant publishedAt, WorkflowTemplateAudit audit) {
            return new WorkflowTemplate(id, owner.appId(), owner.tenantId(), flowCode, flowName, WorkflowFlowMode.GRAPH, version,
                    status, serviceScope, nodes, templateConfig, graphDefinition, compiled, hash, description, publishedAt, audit);
        }
    }
    public record Row(Long id, int version, long counter, WorkflowTemplateStatus status, String authoringDigest,
            String compiledDigest, String contentHash, String publishedAt, String updatedAt) { }
    public record Projection(List<Row> drafts, List<Row> published) {
        public Projection { drafts = List.copyOf(drafts); published = List.copyOf(published); }
    }
    public record State(Long identityId, int latestVersion, List<Row> rows, Projection projection) {
        public State { rows = List.copyOf(rows); Objects.requireNonNull(projection); }
    }
    public record Prepared(NativeMetadataOwner owner, NativeInstallationReference reference, Content content,
            Long entryAppId, Long operationTenantId, Long targetId, int targetVersion, String baselineDigest, CompiledWorkflowRelease compiled) {
        public Prepared { Objects.requireNonNull(owner); Objects.requireNonNull(reference); Objects.requireNonNull(content); Objects.requireNonNull(compiled);
            if (!Objects.equals(owner.appId(), entryAppId) || operationTenantId == null || operationTenantId <= 0 || targetId == null || targetId <= 0 || targetVersion < 1
                    || baselineDigest == null || !baselineDigest.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid workflow preparation"); }
    }
    public record Applied(Prepared preparation, State before, State after, WorkflowTemplate published) { }
    public record Source(WorkflowTemplate template, long rowVersion, Content content) { }
    private final WorkflowTemplateRepository repository;
    private final WorkflowTemplateManagementService management;
    private final MetadataOwnerAuthorizationPort authority;
    private final NativeInstallationJournal journal;
    private final WorkflowCompiledPayloadCodec codec;
    private final WorkflowTemplateTransitionValidator recorder;
    private final io.saasforge.workflow.port.WorkflowInstanceRepository instances;
    private final io.saasforge.workflow.port.WorkflowTemplateLifecycleTransactionGuard lifecycle;
    private final WorkflowTemplateContentHasher hasher;
    private final Clock clock;
    private final org.springframework.transaction.support.TransactionOperations transactions;
    private final ObjectMapper mapper = new tools.jackson.databind.json.JsonMapper();

    public WorkflowTemplateInstallationService(WorkflowTemplateRepository repository, WorkflowTemplateManagementService management,
            MetadataOwnerAuthorizationPort authority, NativeInstallationJournal journal, WorkflowCompiledPayloadCodec codec,
            WorkflowTemplateTransitionValidator recorder, io.saasforge.workflow.port.WorkflowInstanceRepository instances,
            io.saasforge.workflow.port.WorkflowTemplateLifecycleTransactionGuard lifecycle, WorkflowTemplateContentHasher hasher, Clock clock,
            org.springframework.transaction.support.TransactionOperations transactions) {
        this.repository = Objects.requireNonNull(repository); this.management = Objects.requireNonNull(management);
        this.authority = Objects.requireNonNull(authority); this.journal = Objects.requireNonNull(journal); this.codec = Objects.requireNonNull(codec);
        this.recorder = Objects.requireNonNull(recorder); this.hasher = Objects.requireNonNull(hasher); this.clock = Objects.requireNonNull(clock);
        this.instances = Objects.requireNonNull(instances); this.lifecycle = Objects.requireNonNull(lifecycle);
        this.transactions = Objects.requireNonNull(transactions);
    }
    public Content export(SecurityContext original, NativeMetadataOwner owner, String code, int version) {
        requireOwner(original, owner, "workflow:template:edit");
        var value = repository.findExactByVersion(owner.appId(), owner.tenantId(), code, version).orElseThrow(WorkflowTemplateInstallationService::changed);
        return describePublication(original, owner, code, value.id()).content();
    }
    public Source describePublication(SecurityContext original, NativeMetadataOwner owner, String code, Long versionId) {
        requireOwner(original, owner, "workflow:template:edit");
        var stored = repository.findExactHistory(owner.appId(), owner.tenantId(), code, versionId).orElseThrow(WorkflowTemplateInstallationService::changed);
        var value = stored.template();
        if (value.publishedAt() == null || value.status() != WorkflowTemplateStatus.PUBLISHED && value.status() != WorkflowTemplateStatus.ARCHIVED
                || value.contentHash() == null) throw changed();
        var compiled = codec.decodePublished(value.compiledPayload());
        if (!compiled.contentHash().equals(value.contentHash()) || !hasher.authoringDigest(value).equals(
                ((Map<?, ?>) compiled.compiledPayload().get("release")).get("authoringDigest"))) throw changed();
        return new Source(value, stored.rowVersionNo(), Content.of(value));
    }
    public Source describePublicationVersion(SecurityContext original, NativeMetadataOwner owner, String code, int version) {
        requireOwner(original, owner, "workflow:template:edit");
        if (version < 1) throw changed();
        var value = repository.findExactByVersion(owner.appId(), owner.tenantId(), code, version)
                .orElseThrow(WorkflowTemplateInstallationService::changed);
        return describePublication(original, owner, code, value.id());
    }
    public Prepared describePreparation(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference reference, String code) {
        requireOwner(original, owner, "workflow:template:publish");
        var fact = journal.findPreparation(new NativeInstallationJournal.Key("WORKFLOW_TEMPLATE", owner, code), reference).orElseThrow(WorkflowTemplateInstallationService::changed);
        var value = repository.findExactHistory(owner.appId(), owner.tenantId(), code, fact.versionId()).orElseThrow(WorkflowTemplateInstallationService::changed).template();
        if (value.status() == WorkflowTemplateStatus.DRAFT || value.compiledPayload().isEmpty() || value.contentHash() == null) throw changed();
        var compiled = codec.decodePublished(value.compiledPayload());
        if (!compiled.contentHash().equals(value.contentHash())) throw changed();
        return new Prepared(owner, reference, Content.of(value), original.appId(), original.tenantId(), value.id(), value.version(),
                stateDigest(inspect(original, owner, code)), compiled);
    }
    public long preparationCounter(SecurityContext original, Prepared prepared) {
        validate(original, prepared);
        return repository.findExactHistory(prepared.owner().appId(), prepared.owner().tenantId(), prepared.content().flowCode(), prepared.targetId())
                .orElseThrow(WorkflowTemplateInstallationService::changed).rowVersionNo();
    }
    public Prepared prepare(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference reference, Content content,
            io.saasforge.metadata.installation.NativeExecutionFence fence) {
        requireOwner(original, owner, "workflow:template:publish");
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw changed();
        var journalKey = new NativeInstallationJournal.Key("WORKFLOW_TEMPLATE", owner, content.flowCode());
        var target = Objects.requireNonNull(transactions.execute(status -> {
            fence.requireCurrent(true);
            journal.lock(journalKey);
            var existing = journal.findPreparation(journalKey, reference);
            if (existing.isPresent()) {
                var candidate = repository.findExactHistory(owner.appId(), owner.tenantId(), content.flowCode(), existing.get().versionId())
                        .orElseThrow(WorkflowTemplateInstallationService::changed).template();
                if (candidate.status() != WorkflowTemplateStatus.SEALED || !sameSnapshot(Content.of(candidate), content)) throw changed();
                return candidate;
            }
            var before = inspect(original, owner, content.flowCode());
            var candidate = content.snapshot(owner, MybatisPlusIdGenerator.nextId(), Math.addExact(before.latestVersion(), 1), WorkflowTemplateStatus.SEALED, Map.of(), null, null,
                    WorkflowTemplateAudit.created(MetadataMaintenanceActor.from(original), clock.instant()));
            repository.insert(candidate);
            var after = inspect(original, owner, content.flowCode());
            journal.append(original, new NativeInstallationJournal.Fact(journalKey, reference, candidate.id(), NativeInstallationJournal.Action.PREPARE,
                    projectionJson(before.projection()), projectionJson(after.projection()), stateDigest(after)));
            return repository.findExactByVersion(owner.appId(), owner.tenantId(), content.flowCode(), candidate.version()).orElseThrow(WorkflowTemplateInstallationService::changed);
        }));
        var compiled = target.contentHash() == null ? fence.probe(() -> management.compileInstallationContent(original, owner, target)) : codec.decodePublished(target.compiledPayload());
        if (target.contentHash() == null) transactions.executeWithoutResult(status -> {
            fence.requireCurrent(true);
            journal.lock(journalKey);
            requireOwner(original, owner, "workflow:template:publish");
            var locked = repository.findExactByVersionForUpdate(owner.appId(), owner.tenantId(), content.flowCode(), target.version()).orElseThrow(WorkflowTemplateInstallationService::changed);
            if (!sameSnapshot(Content.of(locked.template()), content) || !locked.template().id().equals(target.id())) throw changed();
            if (locked.template().contentHash() == null) {
                if (!repository.compileSealedExact(locked, new WorkflowTemplateCompilationFields(codec.encode(compiled), compiled.contentHash(), clock.instant(),
                        MetadataMaintenanceActor.from(original)))) throw changed();
            } else if (!sameSnapshot(codec.decodePublished(locked.template().compiledPayload()), compiled)) throw changed();
        });
        var baseline = inspect(original, owner, content.flowCode());
        return new Prepared(owner, reference, content, original.appId(), original.tenantId(), target.id(), target.version(), stateDigest(baseline), compiled);
    }
    public void validate(SecurityContext original, Prepared prepared) {
        requirePrepared(original, prepared);
        var preparation = journal.findPreparation(key(prepared), prepared.reference()).orElseThrow(WorkflowTemplateInstallationService::changed);
        if (!preparation.versionId().equals(prepared.targetId())) throw changed();
        var stored = repository.findExactHistory(prepared.owner().appId(), prepared.owner().tenantId(), prepared.content().flowCode(), prepared.targetId()).orElseThrow(WorkflowTemplateInstallationService::changed);
        var value = prepared.content().snapshot(prepared.owner(), prepared.targetId(), prepared.targetVersion(), WorkflowTemplateStatus.SEALED,
                codec.encode(prepared.compiled()), prepared.compiled().contentHash(), null, stored.template().audit());
        if (!sameSnapshot(stored.template(), value)) throw changed();
        var release = codec.decodePublished(codec.encode(prepared.compiled()));
        if (!hasher.authoringDigest(value).equals(release.compiledPayload().get("release") instanceof Map<?, ?> metadata
                ? metadata.get("authoringDigest") : null)) throw changed();
        if (!hasher.releaseHash(hasher.authoringDigest(value), release.compiledPayload()).equals(release.contentHash())) throw changed();
    }
    public State inspect(SecurityContext original, NativeMetadataOwner owner, String code) {
        requireOwner(original, owner, "workflow:template:publish");
        long count = repository.countExactHistory(owner.appId(), owner.tenantId(), code);
        if (count > 10_000) throw changed();
        var rows = new java.util.ArrayList<Row>();
        for (int offset = 0; offset < count; offset += 100) {
            for (var entry : repository.pageExactHistory(owner.appId(), owner.tenantId(), code, offset, 100)) {
                var template = entry.template();
                rows.add(new Row(template.id(), template.version(), entry.rowVersionNo(), template.status(), hasher.revisionDigest(template),
                        hasher.canonicalJsonDigest(template.compiledPayload()), template.contentHash(), string(template.publishedAt()), string(entry.updatedAt())));
            }
        }
        rows.sort(Comparator.comparingInt(Row::version).thenComparing(Row::id));
        if (rows.size() != count) throw changed();
        return new State(rows.isEmpty() ? null : rows.getFirst().id(), rows.isEmpty() ? 0 : rows.getLast().version(), rows,
                new Projection(rows.stream().filter(row -> row.status() == WorkflowTemplateStatus.DRAFT).toList(),
                        rows.stream().filter(row -> row.status() == WorkflowTemplateStatus.PUBLISHED).toList()));
    }
    public State lock(SecurityContext original, Prepared prepared) {
        requirePrepared(original, prepared); requireTransaction(); journal.lock(key(prepared));
        var state = inspect(original, prepared.owner(), prepared.content().flowCode());
        for (var row : state.rows()) repository.findExactByVersionForUpdate(prepared.owner().appId(), prepared.owner().tenantId(),
                prepared.content().flowCode(), row.version()).orElseThrow(WorkflowTemplateInstallationService::changed);
        return inspect(original, prepared.owner(), prepared.content().flowCode());
    }
    public Applied publish(SecurityContext original, Prepared prepared, State expected) {
        validate(original, prepared);
        var before = lock(original, prepared);
        if (!before.equals(expected) || !stateDigest(before).equals(prepared.baselineDigest())) throw changed();
        var id = prepared.targetId();
        var locked = repository.findExactByVersionForUpdate(prepared.owner().appId(), prepared.owner().tenantId(), prepared.content().flowCode(), prepared.targetVersion()).orElseThrow(WorkflowTemplateInstallationService::changed);
        var draft = prepared.content().snapshot(prepared.owner(), id, prepared.targetVersion(), WorkflowTemplateStatus.SEALED,
                codec.encode(prepared.compiled()), prepared.compiled().contentHash(), null, locked.template().audit());
        var fields = new WorkflowTemplatePublicationFields(codec.encode(prepared.compiled()), prepared.compiled().contentHash(), clock.instant(), MetadataMaintenanceActor.from(original));
        if (!sameSnapshot(locked.template(), draft) || !repository.publishSealedExact(locked, fields)) throw changed();
        var published = repository.findExactByVersion(prepared.owner().appId(), prepared.owner().tenantId(), draft.flowCode(), draft.version()).orElseThrow(WorkflowTemplateInstallationService::changed);
        var after = inspect(original, prepared.owner(), draft.flowCode());
        recorder.verifyInstallation(original, requireOwner(original, prepared.owner(), "workflow:template:publish"),
                locked.template(), published, WorkflowTemplateChangeAction.PUBLISHED);
        journal.append(original, new NativeInstallationJournal.Fact(key(prepared), prepared.reference(), id, NativeInstallationJournal.Action.INSTALL,
                projectionJson(before.projection()), projectionJson(after.projection()), stateDigest(after)));
        return new Applied(prepared, before, after, published);
    }
    public void validateRestoration(SecurityContext original, Prepared prepared, Long installedId, State current, Projection desired) {
        requirePrepared(original, prepared);
        var fact = journal.findInstallation(key(prepared), prepared.reference(), installedId).orElseThrow(WorkflowTemplateInstallationService::changed);
        if (!fact.afterStateDigest().equals(stateDigest(current))) throw restorationChanged("complete state");
        if (!fact.afterProjectionJson().equals(projectionJson(current.projection()))) throw restorationChanged("installed projection");
        if (!fact.beforeProjectionJson().equals(projectionJson(desired))) throw restorationChanged("preceding projection");
        if (current.projection().published().isEmpty() || !current.projection().published().getLast().id().equals(installedId))
            throw restorationChanged("selected version");
    }
    public State restore(SecurityContext original, Prepared prepared, Long installedId, State expected, Projection desired) {
        lifecycle.requireReadCommittedTransaction();
        var current = lock(original, prepared);
        if (!current.equals(expected)) throw changed();
        validateRestoration(original, prepared, installedId, current, desired);
        var row = current.rows().stream().filter(value -> value.id().equals(installedId)).findFirst().orElseThrow(WorkflowTemplateInstallationService::changed);
        var locked = repository.findExactByVersionForUpdate(prepared.owner().appId(), prepared.owner().tenantId(), prepared.content().flowCode(), row.version()).orElseThrow(WorkflowTemplateInstallationService::changed);
        boolean active = prepared.owner().tenantId() == null
                ? instances.existsActiveByAppTemplate(prepared.owner().appId(), prepared.content().flowCode(), row.version())
                : instances.existsActiveByTemplate(prepared.owner().appId(), prepared.owner().tenantId(), prepared.content().flowCode(), row.version());
        if (active) throw new ApplicationException(ErrorType.CONFLICT, "WORKFLOW_TEMPLATE_IN_USE", "Active workflow runs pin this published version");
        if (!repository.archiveExact(locked, new WorkflowTemplateModification(MetadataMaintenanceActor.from(original), clock.instant()))) throw changed();
        var archived = repository.findExactByVersion(prepared.owner().appId(), prepared.owner().tenantId(), prepared.content().flowCode(), row.version()).orElseThrow(WorkflowTemplateInstallationService::changed);
        recorder.verifyInstallation(original, requireOwner(original, prepared.owner(), "workflow:template:publish"),
                locked.template(), archived, WorkflowTemplateChangeAction.ARCHIVED);
        var after = inspect(original, prepared.owner(), prepared.content().flowCode());
        if (!desired.equals(after.projection())) throw changed();
        journal.append(original, new NativeInstallationJournal.Fact(key(prepared), prepared.reference(), installedId, NativeInstallationJournal.Action.RESTORE,
                projectionJson(current.projection()), projectionJson(after.projection()), stateDigest(after)));
        return after;
    }
    public String stateDigest(State state) { return hasher.canonicalJsonDigest(mapper.convertValue(state, Object.class)).substring(7); }
    public String contentDigest(Content content) { return hasher.canonicalJsonDigest(mapper.convertValue(content, Object.class)).substring(7); }
    public String projectionJson(Projection projection) { return io.saasforge.common.json.JsonContractSupport.canonicalJson(mapper.valueToTree(projection)); }
    /** Preserve every snapshot field while comparing JSON numbers independently of their JVM representation. */
    private boolean sameSnapshot(Object actual, Object expected) {
        return JsonContractSupport.canonicalJson(mapper.valueToTree(actual))
                .equals(JsonContractSupport.canonicalJson(mapper.valueToTree(expected)));
    }
    private NativeInstallationJournal.Key key(Prepared prepared) { return new NativeInstallationJournal.Key("WORKFLOW_TEMPLATE", prepared.owner(), prepared.content().flowCode()); }
    private void requirePrepared(SecurityContext original, Prepared prepared) {
        if (!Objects.equals(original.appId(), prepared.entryAppId()) || !Objects.equals(original.tenantId(), prepared.operationTenantId())) throw changed();
        requireOwner(original, prepared.owner(), "workflow:template:publish");
    }
    private MetadataOwnerAuthorizationPort.Authorization requireOwner(SecurityContext original, NativeMetadataOwner owner, String permission) {
        if (original == null || original.actor().actorType() != PrincipalType.SYS_USER || owner == null || owner.scope().equals(MetadataScope.GLOBAL)
                || !Objects.equals(original.appId(), owner.appId())) throw changed();
        var allowed = authority.requireAllowed(original, owner, permission);
        if (allowed == null || !allowed.owner().equals(owner)) throw changed();
        return allowed;
    }
    private static String string(java.time.Instant value) { return value == null ? null : value.toString(); }
    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) throw changed();
    }
    private static ApplicationException changed() { return new ApplicationException(ErrorType.CONFLICT, "WORKFLOW_INSTALLATION_CHANGED", "Exact workflow installation state changed"); }
    private static ApplicationException restorationChanged(String boundary) { return new ApplicationException(ErrorType.CONFLICT,
            "WORKFLOW_INSTALLATION_CHANGED", "Workflow restoration conflicts with the genuine " + boundary); }
}

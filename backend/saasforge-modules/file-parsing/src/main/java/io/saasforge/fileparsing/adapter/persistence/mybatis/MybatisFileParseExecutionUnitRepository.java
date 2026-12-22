package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitProfileBinding;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.flow.FileParseUnitFailure;
import io.saasforge.fileparsing.core.flow.FileParseContentFailureEvidence;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/** Request row locks serialize short plan/lease writes with cancellation and generation changes. */
public class MybatisFileParseExecutionUnitRepository implements FileParseExecutionUnitRepository {
    private final FileParseExecutionUnitMapper mapper;
    private final ObjectMapper objectMapper;
    private final ObjectMapper jsonParser = JsonContractSupport.strictMapper();
    private final Supplier<Long> idSupplier;
    private final java.time.Clock clock;
    private final io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner planner;

    public MybatisFileParseExecutionUnitRepository(FileParseExecutionUnitMapper mapper,
            ObjectMapper objectMapper, Supplier<Long> idSupplier, java.time.Clock clock) {
        this(mapper, objectMapper, idSupplier, null, clock);
    }
    public MybatisFileParseExecutionUnitRepository(FileParseExecutionUnitMapper mapper, ObjectMapper objectMapper,
            Supplier<Long> idSupplier, io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner planner, java.time.Clock clock) {
        this.planner = planner;
        this.clock = Objects.requireNonNull(clock);
        this.mapper = Objects.requireNonNull(mapper);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.idSupplier = Objects.requireNonNull(idSupplier);
    }

    @Override @Transactional
    public UnitSupervision suspendForFlow(FileParseUnitSnapshot lease,
            io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef flow) {
        Instant now = clock.instant();
        lockProcessingRequest(lease.scope(),lease.generation());
        if (!lease.scope().tenantId().equals(flow.scope().tenantId()) || !lease.scope().sourceAppId().equals(flow.scope().sourceAppId())
                || !lease.plan().usesFlowHost() || lease.plan().kind() == FileParseUnitKind.STRATEGY || !currentLease(lease,now))
            throw new IllegalStateException("FILE_PARSE_UNIT_FLOW_SUSPENSION_STALE");
        var window = requireFlowWindow(lease,flow.runId(),now);
        Instant next = now.plusSeconds(2);
        if (!next.isBefore(window.deadline())) throw new IllegalStateException("FILE_PARSE_FLOW_DEADLINE_EXCEEDED");
        if (mapper.suspendForFlow(lease.scope(),lease.unitId(),lease.generation(),lease.attempt(),window,next,now) != 1)
            throw new IllegalStateException("FILE_PARSE_UNIT_FLOW_SUSPENSION_STALE");
        return new UnitSupervision(snapshot(Objects.requireNonNull(find(lease.scope(),lease.plan().unitCode())),lease.scope()));
    }

    @Override @Transactional
    public FileParseUnitSnapshot resumeFlow(UnitSupervision supervision,
            io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority authority) {
        var before = supervision.unit(); var proof = before.flowSupervision(); Instant now = clock.instant();
        lockProcessingRequest(before.scope(),before.generation());
        var actual = snapshot(Objects.requireNonNull(find(before.scope(),before.plan().unitCode())),before.scope());
        if (actual.state() != FileParseUnitSnapshot.State.WAITING_NODES || !Objects.equals(actual.flowSupervision(),proof)
                || !before.unitId().equals(actual.unitId()) || before.generation() != actual.generation() || before.attempt() != actual.attempt())
            throw new IllegalStateException("FILE_PARSE_UNIT_FLOW_SUPERVISION_STALE");
        var window = requireFlowWindow(actual,proof.flow().runId(),now);
        if (authority.ownerGeneration()!=proof.generation() || authority.flowGeneration()!=proof.flowGeneration()
                || !authority.parentJobId().equals(proof.parentJobId()) || !authority.childJobId().equals(proof.parentJobId())
                || authority.executionWindowNo()!=proof.executionWindowNo() || !authority.deadline().equals(proof.deadline())
                || !Objects.equals(authority.supervisionGeneration(),proof.generation()) || !Objects.equals(authority.supervisionAttempt(),proof.attempt())
                || !authority.inputDigest().equals(proof.inputDigest()) || !authority.toolDigest().equals(proof.planDigest())
                || !authority.leaseUntil().isAfter(now)
                || !mapper.flowCoordinatorCurrent(before.scope(),proof.parentJobId(),authority.childJobAttempt(),proof.deadline(),now))
            throw new IllegalStateException("FILE_PARSE_UNIT_FLOW_SUPERVISION_STALE");
        if (actual.plan().kind() == FileParseUnitKind.REPAIR) requireParent(actual.scope(),actual.plan(),actual.generation(),now);
        Instant until = now.plusSeconds(600).isBefore(window.deadline()) ? now.plusSeconds(600) : window.deadline();
        if (mapper.resumeFlow(before.scope(),before.unitId(),before.generation(),before.attempt(),window,until,now)!=1)
            throw new IllegalStateException("FILE_PARSE_UNIT_FLOW_SUPERVISION_STALE");
        return snapshot(Objects.requireNonNull(find(before.scope(),before.plan().unitCode())),before.scope());
    }

    private FileParseExecutionUnitMapper.FlowWindow requireFlowWindow(FileParseUnitSnapshot unit,Long flow,Instant now) {
        var window = mapper.flowWindow(unit.scope(),unit.unitId(),flow,now);
        if (window == null || window.ownerGeneration()!=unit.generation() || window.supervisionGeneration()!=unit.generation()
                || window.supervisionAttempt()!=unit.attempt() || !unit.plan().usesFlowHost()
                || !List.of("RUNNING","WAITING","SUCCEEDED","FAILED").contains(window.state()))
            throw new IllegalStateException("FILE_PARSE_UNIT_FLOW_SUPERVISION_STALE");
        return window;
    }

    @Override
    @Transactional
    public List<FileParseUnitSnapshot> freezeBatch(FileParseExecutionScope scope, List<FileParseUnitPlan> plans,
            long generation, Instant now) {
        if (plans == null || plans.isEmpty() || plans.size() > MAXIMUM_FREEZE_BATCH_SIZE
                || plans.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("unit batch requires one to " + MAXIMUM_FREEZE_BATCH_SIZE + " explicit plans");
        }
        List<FileParseUnitPlan> frozen = List.copyOf(plans);
        if (frozen.stream().map(FileParseUnitPlan::unitCode).distinct().count() != frozen.size()) {
            throw new IllegalArgumentException("unit batch requires distinct plan identities");
        }
        // Self-invoked freeze calls share this transaction and its owning request row lock.
        // A later invalid member rolls back every insert performed for the entire selection.
        return frozen.stream().map(plan -> freeze(scope, plan, generation, now)).toList();
    }

    @Override
    @Transactional
    public FileParseUnitSnapshot freeze(FileParseExecutionScope scope, FileParseUnitPlan plan, long generation, Instant now) {
        Objects.requireNonNull(plan);
        Objects.requireNonNull(now);
        FileParseRequestEntity request = lockProcessingRequest(scope, generation);
        if (!mapper.groupExists(scope, plan.groupId()) || (plan.derivedInputBinding() == null ? plan.artifactIds() : plan.derivedInputBinding().sources().stream()
                        .map(io.saasforge.fileparsing.core.flow.FileParseDerivedInputBinding.Source::originalArtifactId).toList()).stream()
                .anyMatch(id -> !mapper.sourceInGroup(scope, plan.groupId(), id))) {
            throw new IllegalArgumentException("unit sources must belong to the exact request and group");
        }
        if (!mapper.publishedProfileExists(scope, plan.profileVersionId(), plan.businessHandlerCode())) {
            throw new IllegalArgumentException("unit Profile must be published in the source App with the exact Handler");
        }
        if (plan.parentUnitCode() != null) requireParent(scope, plan, generation, now);
        JsonNode frozen = configuration(scope, plan);
        String digest = CanonicalJson.sha256Hex(frozen);
        FileParseExecutionUnitEntity existing = find(scope, plan.unitCode());
        if (existing != null) {
            if (!digest.equals(existing.planDigest)) {
                throw new IllegalStateException("a frozen unit plan cannot be changed");
            }
            return snapshot(existing, scope);
        }
        for (FileParseExecutionUnitEntity sibling : mapper.selectList(scoped(scope).eq("group_id", plan.groupId()))) {
            snapshot(sibling, scope);
            if (!plan.profileVersionId().equals(sibling.profileVersionId)
                    || !plan.businessHandlerCode().equals(sibling.businessHandlerCode)) {
                throw new IllegalStateException("all units in one group must bind the same Profile and Handler");
            }
        }
        FileParseExecutionUnitEntity entity = new FileParseExecutionUnitEntity();
        entity.id = FileParseWorkspaceRepositorySupport.requireId(idSupplier.get(), "unitId");
        entity.tenantId = scope.tenantId();
        entity.sourceAppId = scope.sourceAppId();
        entity.requestId = scope.requestId();
        entity.unitCode = plan.unitCode();
        entity.parentUnitCode = plan.parentUnitCode();
        entity.attemptKind = plan.kind().name();
        entity.repairSource = plan.repairSource() == null ? null : canonical(plan.repairSource());
        entity.groupId = plan.groupId();
        entity.profileVersionId = plan.profileVersionId();
        entity.businessHandlerCode = plan.businessHandlerCode();
        entity.processorCode = plan.processorCode();
        entity.processorVersion = plan.processorVersion();
        entity.inputDigest = plan.inputDigest();
        entity.planDigest = digest;
        entity.planSnapshot = CanonicalJson.toCanonicalString(frozen);
        entity.sourceArtifactIds = canonical(plan.artifactIds());
        entity.state = FileParseUnitSnapshot.State.PENDING.name();
        entity.generation = generation;
        entity.attempt = 0;
        entity.createdArtifactIds = "[]";
        entity.retryable = false;
        entity.requestedByType = request.requestedByType;
        entity.requestedById = request.requestedById;
        entity.executedByType = "SYSTEM";
        entity.executionRef = "async-job:" + FileParseWorkspaceRepositorySupport.requireId(request.asyncJobId, "asyncJobId")
                + ":file-parse-unit:" + entity.id;
        entity.createdAt = now;
        entity.updatedAt = now;
        mapper.insert(entity);
        return snapshot(entity, scope);
    }

    @Override
    @Transactional(readOnly = true)
    public List<FileParseUnitSnapshot> findByRequest(FileParseExecutionScope scope) {
        return mapper.selectList(scoped(scope).isNull("parent_unit_code").orderByAsc("group_id", "unit_code", "id"))
                .stream().map(entity -> snapshot(entity, scope)).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<FileParseUnitSnapshot> findById(FileParseExecutionScope scope,Long unitId) {
        FileParseWorkspaceRepositorySupport.requireId(unitId,"unitId");
        return Optional.ofNullable(mapper.selectOne(scoped(scope).eq("id",unitId))).map(row->snapshot(row,scope));
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.Optional<FileParseUnitSnapshot> findByUnitCode(FileParseExecutionScope scope, String unitCode) {
        return java.util.Optional.ofNullable(mapper.selectOne(scoped(scope).eq("unit_code", requireUnitCode(unitCode))))
                .map(row -> snapshot(row, scope));
    }

    @Override
    public List<FileParseUnitSnapshot> pageRoots(FileParseExecutionScope scope,long afterId,int limit) {
        if (afterId<0 || limit<1 || limit>101) throw new IllegalArgumentException("root metadata page invalid");
        return mapper.selectList(scoped(scope).isNull("parent_unit_code").eq("attempt_kind",FileParseUnitKind.ROOT.name())
                .gt("id",afterId).orderByAsc("id").last("LIMIT "+limit)).stream().map(row -> snapshot(row,scope)).toList();
    }

    @Override
    public long countRoots(FileParseExecutionScope scope) {
        return mapper.selectCount(scoped(scope).isNull("parent_unit_code").eq("attempt_kind", FileParseUnitKind.ROOT.name()));
    }

    @Override
    @Transactional(readOnly = true)
    public List<FileParseUnitSnapshot> findArtifactProducers(FileParseExecutionScope scope, String rootCode, Long artifactId) {
        if (artifactId == null || artifactId < 1) throw new IllegalArgumentException("positive artifact required");
        return mapper.selectList(scoped(scope).and(q -> q.eq("unit_code", requireUnitCode(rootCode)).or().eq("parent_unit_code", rootCode))
                .and(q -> q.apply("created_artifact_ids @> cast({0} as jsonb)", canonical(List.of(artifactId)))
                        .or().apply("failure_evidence -> 'evidence' @> cast({0} as jsonb)", canonical(List.of(java.util.Map.of("artifactId", artifactId)))))
                .orderByAsc("id")).stream().map(row -> snapshot(row, scope)).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<FileParseUnitSnapshot> findAttempts(FileParseExecutionScope scope, String parentUnitCode) {
        return mapper.selectList(scoped(scope).eq("parent_unit_code", requireUnitCode(parentUnitCode))
                        .orderByAsc("unit_code", "id"))
                .stream().map(entity -> snapshot(entity, scope)).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<FileParseUnitProfileBinding> findProfileBindings(FileParseExecutionScope scope) {
        return mapper.selectList(scoped(scope).isNull("parent_unit_code").eq("attempt_kind", FileParseUnitKind.ROOT.name())
                        .select("DISTINCT tenant_id", "source_app_id", "request_id", "group_id",
                                "profile_version_id", "business_handler_code")
                        .orderByAsc("group_id", "profile_version_id", "business_handler_code"))
                .stream().map(entity -> new FileParseUnitProfileBinding(
                        new FileParseExecutionScope(entity.tenantId, entity.sourceAppId, entity.requestId),
                        entity.groupId, entity.profileVersionId, entity.businessHandlerCode)).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<FileParseUnitProfileBinding> findProfileBindings(Long tenantId, Long sourceAppId, List<Long> requestIds) {
        Long tenant = FileParseWorkspaceRepositorySupport.requireId(tenantId, "tenantId");
        Long app = FileParseWorkspaceRepositorySupport.requireId(sourceAppId, "sourceAppId");
        List<Long> ids = FileParseWorkspaceRepositorySupport.requireRequestIds(requestIds);
        if (ids.isEmpty()) return List.of();
        return mapper.selectList(new QueryWrapper<FileParseExecutionUnitEntity>()
                        .eq("tenant_id", tenant).eq("source_app_id", app).in("request_id", ids)
                        .isNull("parent_unit_code").eq("attempt_kind", FileParseUnitKind.ROOT.name())
                        .select("DISTINCT tenant_id", "source_app_id", "request_id", "group_id",
                                "profile_version_id", "business_handler_code")
                        .orderByAsc("request_id", "group_id", "profile_version_id", "business_handler_code"))
                .stream().map(entity -> new FileParseUnitProfileBinding(
                        new FileParseExecutionScope(entity.tenantId, entity.sourceAppId, entity.requestId),
                        entity.groupId, entity.profileVersionId, entity.businessHandlerCode)).toList();
    }

    @Override
    @Transactional
    public Optional<FileParseUnitSnapshot> claim(FileParseExecutionScope scope, String unitCode,
            long generation, Instant now, Instant leaseUntil) {
        requireUnitCode(unitCode);
        Objects.requireNonNull(now);
        if (leaseUntil == null || !leaseUntil.isAfter(now)) {
            throw new IllegalArgumentException("unit lease must expire after its claim time");
        }
        lockProcessingRequest(scope, generation);
        FileParseExecutionUnitEntity current = find(scope, unitCode);
        if (current == null) {
            return Optional.empty();
        }
        FileParseUnitSnapshot before = snapshot(current, scope);
        Integer parentAttempt = before.plan().parentUnitCode() == null ? null
                : requireParent(scope, before.plan(), generation, now).attempt();
        if (mapper.claim(scope, unitCode, generation, now, leaseUntil, parentAttempt) != 1) {
            // The request lock and parent fence above remain mandatory for waiting units.
            if (before.state() == FileParseUnitSnapshot.State.WAITING_RESOURCE && before.nextRunAt().isAfter(now)) {
                throw new io.saasforge.fileparsing.application.scheduling.FileParseResourceWait(before.nextRunAt());
            }
            return Optional.empty();
        }
        return Optional.of(snapshot(Objects.requireNonNull(find(scope, unitCode)), scope));
    }

    @Override
    @Transactional
    public boolean complete(FileParseUnitSnapshot lease, JsonNode result, String digest, List<Long> artifactIds, Instant now) {
        Objects.requireNonNull(lease);
        Objects.requireNonNull(now);
        lockProcessingRequest(lease.scope(), lease.generation());
        if (!currentLease(lease, now)) {
            return false;
        }
        if (lease.plan().usesFlowHost()) {
            var flows = mapper.ownedFlows(lease.scope(),lease.unitId(),lease.generation());
            if (flows.size()!=1 || !"SUCCEEDED".equals(requireFlowWindow(lease,flows.getFirst(),now).state()))
                throw new IllegalStateException("FILE_PARSE_UNIT_FLOW_INCOMPLETE");
        }
        if (result == null || !CanonicalJson.sha256Hex(result).equals(digest)) {
            throw new IllegalArgumentException("unit result digest does not match its canonical payload");
        }
        List<Long> outputs = List.copyOf(Objects.requireNonNull(artifactIds));
        if (outputs.stream().distinct().count() != outputs.size() || outputs.stream().anyMatch(id -> id == null
                || id < 1 || !mapper.artifactExists(lease.scope(), id))) {
            throw new IllegalArgumentException("created artifacts must belong to the exact request scope");
        }
        return mapper.complete(lease.scope(), lease.unitId(), lease.plan().unitCode(), lease.generation(),
                lease.attempt(), CanonicalJson.toCanonicalString(result), digest, canonical(outputs), now) == 1;
    }

    @Override
    @Transactional
    public boolean fail(FileParseUnitSnapshot lease, FileParseUnitFailure failure, Instant now) {
        return fail(lease, failure, List.of(), now);
    }

    @Override @Transactional
    public boolean fail(FileParseUnitSnapshot lease, FileParseUnitFailure failure, List<Long> diagnostics, Instant now) {
        Objects.requireNonNull(lease);
        Objects.requireNonNull(now);
        Objects.requireNonNull(failure);
        lockProcessingRequest(lease.scope(), lease.generation());
        if (!currentLease(lease, now)) {
            return false;
        }
        if (failure.evidence() != null) {
            failure.verifyDigest(objectMapper);
            failure.evidence().requireFor(lease, objectMapper);
            failure.evidence().requireRoot(requireParent(lease.scope(), lease.plan(), lease.generation(), now), objectMapper, true);
            if (java.util.stream.Stream.concat(failure.evidence().sources().stream(), failure.evidence().evidence().stream())
                    .anyMatch(reference -> !mapper.artifactExists(lease.scope(), reference.artifactId())))
                throw new IllegalArgumentException("content failure evidence must exist in the exact request scope");
        }
        if (diagnostics == null || diagnostics.size() > 20_000 || diagnostics.stream().distinct().count() != diagnostics.size())
            throw new IllegalArgumentException("invalid diagnostic references");
        var facts = diagnostics.stream().map(id -> FileParseFailedDiagnosticPersistence.capture(mapper, objectMapper, idSupplier.get(), lease, failure, id, now)).toList();
        boolean accepted = mapper.fail(lease.scope(), lease.unitId(), lease.plan().unitCode(), lease.generation(),
                lease.attempt(), failure.errorCode(), failure.retryable(), failure.evidence() == null ? null : "CONTENT",
                failure.evidence() == null ? null : canonical(failure.evidence()), failure.digest(), now) == 1;
        if (accepted) for (var fact : facts) if (mapper.insertDiagnostic(fact) != 1) throw new IllegalStateException("diagnostic association not recorded");
        return accepted;
    }

    @Override public Optional<io.saasforge.fileparsing.core.flow.FileParseFailedDiagnosticEvidence> failedDiagnostic(FileParseExecutionScope scope, Long evidenceId) {
        return Optional.ofNullable(mapper.diagnostic(scope, evidenceId));
    }
    @Override public List<io.saasforge.fileparsing.core.flow.FileParseFailedDiagnosticEvidence> failedDiagnostics(FileParseExecutionScope scope, String root, long after, int limit) {
        if (after < 0 || limit < 1 || limit > 101 || root == null || !root.matches("[A-Za-z0-9_.:-]{1,160}")) throw new IllegalArgumentException("invalid diagnostic history page");
        return mapper.diagnosticHistory(scope, root, after, limit);
    }

    @Override
    @Transactional
    public boolean defer(FileParseUnitSnapshot lease, Instant nextRunAt, Instant now) {
        if (nextRunAt == null || !nextRunAt.isAfter(now)) throw new IllegalArgumentException("resource wait requires a future retry");
        lockProcessingRequest(lease.scope(), lease.generation());
        if (!currentLease(lease, now)) return false;
        if (mapper.selectCount(scoped(lease.scope()).eq("parent_unit_code", lease.plan().unitCode())
                .eq("state", "RUNNING").gt("lease_until", now)) > 0) {
            throw new IllegalStateException("resource wait requires converged children");
        }
        return mapper.defer(lease.scope(), lease.unitId(), lease.generation(), lease.attempt(), nextRunAt, now) == 1;
    }

    private FileParseRequestEntity lockProcessingRequest(FileParseExecutionScope scope, long generation) {
        Objects.requireNonNull(scope);
        if (generation < 0) {
            throw new IllegalArgumentException("request generation must not be negative");
        }
        FileParseRequestEntity request = mapper.lockRequest(scope);
        if (request == null || !"PROCESSING".equals(request.status) || !Objects.equals(request.versionNo, generation)) {
            throw new IllegalStateException("unit request is missing, cancelled, not processing or has a stale generation");
        }
        return request;
    }

    private boolean currentLease(FileParseUnitSnapshot lease, Instant now) {
        FileParseExecutionUnitEntity current = find(lease.scope(), lease.plan().unitCode());
        if (current == null) {
            return false;
        }
        FileParseUnitSnapshot actual = snapshot(current, lease.scope());
        return lease.state() == FileParseUnitSnapshot.State.RUNNING && actual.state() == FileParseUnitSnapshot.State.RUNNING
                && actual.unitId().equals(lease.unitId()) && actual.generation() == lease.generation()
                && actual.attempt() == lease.attempt()
                && actual.leaseUntil() != null && actual.leaseUntil().isAfter(now)
                && lease.leaseUntil() != null && lease.leaseUntil().isAfter(now)
                && Objects.equals(actual.parentAttempt(), lease.parentAttempt())
                && parentLeaseMatches(lease, now)
                && current.planDigest.equals(CanonicalJson.sha256Hex(configuration(lease.scope(), lease.plan())));
    }

    private FileParseUnitSnapshot requireParent(FileParseExecutionScope scope, FileParseUnitPlan plan, long generation, Instant now) {
        var entity = find(scope, plan.parentUnitCode());
        if (entity == null) throw new IllegalStateException("attempt requires its exact root unit");
        var parent = snapshot(entity, scope);
        if (parent.plan().kind() != FileParseUnitKind.ROOT || parent.plan().parentUnitCode() != null
                || !parent.plan().groupId().equals(plan.groupId())
                || !parent.plan().profileVersionId().equals(plan.profileVersionId())
                || !parent.plan().businessHandlerCode().equals(plan.businessHandlerCode())
                || plan.derivedInputBinding() == null && !parent.plan().artifactIds().containsAll(plan.artifactIds())) {
            throw new IllegalStateException("attempt requires its exact same-scope root binding and source subset");
        }
        if (plan.derivedInputBinding() != null) {
            if (plan.derivedInputBinding().sources().stream().anyMatch(source -> source.generation() > generation))
                throw new IllegalArgumentException("derived preparation belongs to a future request generation");
            if (planner == null) throw new IllegalStateException("derived input verifier unavailable");
            planner.verify(parent, plan);
        }
        if (plan.kind() == FileParseUnitKind.STRATEGY) {
            if (parent.state() != FileParseUnitSnapshot.State.RUNNING || parent.generation() != generation
                    || parent.leaseUntil() == null || !parent.leaseUntil().isAfter(now)) {
                throw new IllegalStateException("strategy requires an active root lease in the current generation");
            }
        } else if (plan.kind() == FileParseUnitKind.REPAIR) {
            var source = plan.repairSource();
            if (parent.state() != FileParseUnitSnapshot.State.SUCCEEDED || parent.generation() != source.parentGeneration()
                    || parent.attempt() != source.parentAttempt() || !Objects.equals(parent.resultDigest(), source.parentResultDigest())) {
                throw new IllegalStateException("repair requires the exact successful root generation, attempt and result digest");
            }
        } else {
            throw new IllegalStateException("only explicit strategy and repair attempts may reference a root");
        }
        return parent;
    }

    private boolean parentLeaseMatches(FileParseUnitSnapshot lease, Instant now) {
        if (lease.plan().parentUnitCode() == null) return true;
        try {
            var parent = requireParent(lease.scope(), lease.plan(), lease.generation(), now);
            return Objects.equals(lease.parentAttempt(), parent.attempt());
        } catch (IllegalStateException invalidParent) {
            return false;
        }
    }

    private FileParseExecutionUnitEntity find(FileParseExecutionScope scope, String unitCode) {
        return mapper.selectOne(scoped(scope).eq("unit_code", requireUnitCode(unitCode)));
    }

    private QueryWrapper<FileParseExecutionUnitEntity> scoped(FileParseExecutionScope scope) {
        Objects.requireNonNull(scope);
        return new QueryWrapper<FileParseExecutionUnitEntity>().eq("tenant_id", scope.tenantId())
                .eq("source_app_id", scope.sourceAppId()).eq("request_id", scope.requestId());
    }

    private FileParseUnitSnapshot snapshot(FileParseExecutionUnitEntity entity, FileParseExecutionScope expectedScope) {
        try {
            JsonNode frozen = jsonParser.readTree(entity.planSnapshot);
            FileParseExecutionScope scope = objectMapper.treeToValue(frozen.get("scope"), FileParseExecutionScope.class);
            FileParseUnitPlan plan = objectMapper.readerFor(FileParseUnitPlan.class)
                    .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readValue(frozen.get("plan"));
            if (!expectedScope.equals(scope) || !scope.tenantId().equals(entity.tenantId)
                    || !scope.sourceAppId().equals(entity.sourceAppId) || !scope.requestId().equals(entity.requestId)
                    || !CanonicalJson.sha256Hex(frozen).equals(entity.planDigest)
                    || !plan.unitCode().equals(entity.unitCode) || !Objects.equals(plan.parentUnitCode(), entity.parentUnitCode)
                    || !plan.kind().name().equals(entity.attemptKind)
                    || plan.kind() == FileParseUnitKind.REPAIR && entity.attempt > 0
                            && !Objects.equals(entity.parentAttempt, plan.repairSource().parentAttempt())
                    || !Objects.equals(plan.repairSource() == null ? null : canonical(plan.repairSource()),
                            entity.repairSource == null ? null : CanonicalJson.toCanonicalString(jsonParser.readTree(entity.repairSource)))
                    || !plan.groupId().equals(entity.groupId)
                    || !plan.profileVersionId().equals(entity.profileVersionId)
                    || !plan.businessHandlerCode().equals(entity.businessHandlerCode)
                    || !plan.processorCode().equals(entity.processorCode) || !plan.processorVersion().equals(entity.processorVersion)
                    || !plan.inputDigest().equals(entity.inputDigest)
                    || !canonical(plan.artifactIds()).equals(CanonicalJson.toCanonicalString(jsonParser.readTree(entity.sourceArtifactIds)))) {
                throw new IllegalStateException("frozen unit scope or plan does not match its relational identity");
            }
            JsonNode result = entity.resultPayload == null ? null : jsonParser.readTree(entity.resultPayload);
            if (result != null && !CanonicalJson.sha256Hex(result).equals(entity.resultDigest)) {
                throw new IllegalStateException("stored unit result digest mismatch");
            }
            List<Long> artifacts = objectMapper.readerForListOf(Long.class).readValue(entity.createdArtifactIds);
            FileParseUnitFailure failure = null;
            if (entity.failureKind != null || entity.failureEvidence != null || entity.failureDigest != null) {
                if (!"CONTENT".equals(entity.failureKind) || entity.failureEvidence == null || entity.failureDigest == null)
                    throw new IllegalStateException("stored content failure classification is incomplete");
                FileParseContentFailureEvidence facts = objectMapper.readerFor(FileParseContentFailureEvidence.class).with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                        .readValue(jsonParser.readTree(entity.failureEvidence));
                failure = new FileParseUnitFailure(entity.errorCode, Boolean.TRUE.equals(entity.retryable), facts, entity.failureDigest);
                failure.verifyDigest(objectMapper);
            }
            io.saasforge.fileparsing.core.flow.FileParseUnitFlowSupervision supervision = null;
            if (entity.flowRunId != null) {
                var window = Objects.requireNonNull(mapper.flowSnapshot(scope,entity.id,entity.flowRunId),"unit Flow is unavailable");
                if (!Objects.equals(entity.flowSupervisionGeneration,window.supervisionGeneration())
                        || !Objects.equals(entity.flowSupervisionAttempt,window.supervisionAttempt())
                        || !Objects.equals(entity.flowExecutionWindowNo,window.executionWindowNo()) || !Objects.equals(entity.flowDeadline,window.deadline()))
                    throw new IllegalStateException("stored unit Flow supervision drifted");
                supervision = new io.saasforge.fileparsing.core.flow.FileParseUnitFlowSupervision(
                        new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef(
                                new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(scope.tenantId(),scope.sourceAppId()),window.flowRunId()),
                        window.supervisionGeneration(),window.supervisionAttempt(),window.flowGeneration(),window.parentJobId(),window.executionWindowNo(),window.deadline(),window.inputDigest(),window.planDigest());
            }
            var snapshot = new FileParseUnitSnapshot(entity.id, scope, plan, FileParseUnitSnapshot.State.valueOf(entity.state),
                    entity.generation, entity.attempt, entity.leaseUntil, result, entity.resultDigest, artifacts,
                    entity.errorCode, Boolean.TRUE.equals(entity.retryable), entity.parentAttempt, failure, entity.nextRunAt, supervision);
            if (failure != null) failure.evidence().requireFor(snapshot, objectMapper);
            return snapshot;
        } catch (IllegalStateException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new IllegalStateException("stored unit configuration is invalid", exception);
        }
    }

    private JsonNode configuration(FileParseExecutionScope scope, FileParseUnitPlan plan) {
        return objectMapper.valueToTree(Map.of("scope", scope, "plan", plan));
    }

    private String canonical(Object value) {
        return CanonicalJson.toCanonicalString(objectMapper.valueToTree(value));
    }

    private static String requireUnitCode(String value) {
        if (value == null || !value.matches("[A-Za-z0-9_.:-]{1,160}")) {
            throw new IllegalArgumentException("unit code must be explicit and canonical");
        }
        return value;
    }
}

package io.saasforge.fileparsing.adapter.persistence.mybatis.preprocess;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessContext;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessResult;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit;
import io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository;
import tools.jackson.databind.ObjectMapper;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/** No group/Profile is invented before routing. The request lock also serializes cancellation. */
public class MybatisFileParsePreprocessUnitRepository implements FileParsePreprocessUnitRepository {
    private final FileParsePreprocessMapper mapper;
    private final ObjectMapper json;
    private final Supplier<Long> ids;
    public MybatisFileParsePreprocessUnitRepository(FileParsePreprocessMapper mapper, ObjectMapper json, Supplier<Long> ids) {
        this.mapper = mapper; this.json = json; this.ids = ids;
    }
    @Override @Transactional
    public List<FileParsePreprocessUnit> freezeBatch(FileParsePreprocessContext context, List<FileParsePreprocessPlan> plans, Instant now) {
        plans = List.copyOf(plans);
        if (plans.isEmpty() || plans.size() > 20000 || plans.stream().map(FileParsePreprocessPlan::unitCode).distinct().count() != plans.size())
            throw new IllegalArgumentException("invalid complete preprocessing batch");
        var request = lock(context);
        var first = plans.getFirst();
        String batchCode = first.sourceArtifactId() + ":" + first.recipe().code();
        if (plans.stream().anyMatch(plan -> !plan.sourceArtifactId().equals(first.sourceArtifactId()) || !plan.recipe().code().equals(first.recipe().code())
                || !java.util.Objects.equals(plan.maximumBatchOutputBytes(), first.maximumBatchOutputBytes())))
            throw new IllegalArgumentException("one batch must have one source, recipe code and output byte budget");
        String batchDigest = CanonicalJson.sha256Hex(json.valueToTree(plans));
        var existing = mapper.selectList(scoped(context.scope()).eq("batch_code", batchCode));
        if (!existing.isEmpty() && (existing.size() != plans.size() || existing.stream().anyMatch(row -> !batchDigest.equals(row.batchDigest))))
            throw new IllegalStateException("the complete frozen preprocessing batch cannot change");
        for (var plan : plans) {
            requireSource(context.scope(), plan);
            var current = find(context.scope(), plan.unitCode());
            if (current != null) {
                if (!plan.digest().equals(current.planDigest) || !batchDigest.equals(current.batchDigest))
                    throw new IllegalStateException("frozen preprocessing plan changed");
                continue;
            }
            var row = new FileParsePreprocessUnitEntity();
            row.id = ids.get(); row.tenantId = context.scope().tenantId(); row.sourceAppId = context.scope().sourceAppId(); row.requestId = context.scope().requestId();
            row.sourceArtifactId = plan.sourceArtifactId(); row.stageReceiptId = context.receiptId(); row.pageIndex = plan.pageIndex();
            var operation = plan.recipe().steps().getFirst().operation();
            row.operationKind = operation.code();
            var renderer = plan.recipe().steps().stream().map(io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe.Step::operation)
                    .filter(identity -> identity.code().endsWith(".render")).findFirst().orElse(operation);
            row.rendererCode = renderer.code(); row.rendererVersion = renderer.version(); row.rendererDigest = renderer.digest();
            row.unitCode = plan.unitCode(); row.recipeCode = plan.recipe().code(); row.recipeVersion = plan.recipe().version(); row.recipeDigest = plan.recipe().digest();
            row.batchCode = batchCode; row.batchDigest = batchDigest; row.planDigest = plan.digest(); row.planSnapshot = canonical(plan);
            row.inputDigest = plan.inputDigest(); row.state = "PENDING"; row.generation = context.generation(); row.attempt = 0; row.retryable = false;
            row.requestedByType = (String) request.get("requested_by_type"); row.requestedById = number(request.get("requested_by_id"));
            Long jobId = number(request.get("async_job_id"));
            if (jobId == null || jobId < 1) throw new IllegalStateException("trusted async job source missing");
            row.executionRef = "async-job:" + jobId + ":preprocess-unit:" + row.id; row.createdAt = now;
            mapper.insert(row);
        }
        return plans.stream().map(plan -> snapshot(find(context.scope(), plan.unitCode()))).toList();
    }
    @Override @Transactional
    public Optional<FileParsePreprocessUnit> claim(FileParsePreprocessContext context, String unitCode, Instant now, Instant leaseUntil) {
        if (leaseUntil == null || !leaseUntil.isAfter(now)) throw new IllegalArgumentException("lease must expire in future");
        lock(context);
        var row = find(context.scope(), unitCode);
        if (row == null || row.state.equals("SUCCEEDED") || row.state.equals("CANCELLED")
                || row.state.equals("FAILED") && !row.retryable
                || row.state.equals("WAITING_RESOURCE") && row.nextRunAt != null && row.nextRunAt.isAfter(now)
                || row.state.equals("RUNNING") && row.generation == context.generation() && row.stageReceiptId.equals(context.receiptId()) && row.leaseUntil.isAfter(now)) return Optional.empty();
        requireSource(context.scope(), json.readValue(row.planSnapshot, FileParsePreprocessPlan.class));
        row.state = "RUNNING"; row.generation = context.generation(); row.stageReceiptId = context.receiptId(); row.attempt++;
        row.leaseToken = UUID.randomUUID().toString(); row.leaseUntil = leaseUntil; row.failureKind = null;
        mapper.update(row, updateScope(context.scope()).eq("id", row.id).set("failure_kind", null));
        return Optional.of(snapshot(row));
    }
    @Override @Transactional
    public FileParsePreprocessResult complete(FileParsePreprocessUnit lease, Supplier<FileParsePreprocessResult> publication, Instant now) {
        lock(lease.context());
        var row = current(lease, now);
        if (row == null) throw new IllegalStateException("preprocessing lease is stale");
        requireSource(lease.context().scope(), lease.plan());
        var result = publication.get();
        if (!result.unitId().equals(row.id) || result.generation() != row.generation || result.attempt() != row.attempt || !result.planDigest().equals(row.planDigest))
            throw new IllegalArgumentException("published result does not bind exact preprocessing lease");
        verifyOutput(lease.context().scope(), lease.plan(), result);
        Long maximumBytes = lease.plan().maximumBatchOutputBytes();
        if (maximumBytes != null) {
            var usage = mapper.successfulBatchBytes(lease.context().scope(), row.batchCode);
            if (!number(usage.get("successes")).equals(number(usage.get("artifacts"))))
                throw new IllegalStateException("successful batch output is missing");
            var total = new java.math.BigDecimal(usage.get("total_bytes").toString()).add(java.math.BigDecimal.valueOf(result.artifact().sizeBytes()));
            if (total.compareTo(java.math.BigDecimal.valueOf(maximumBytes)) > 0)
                throw new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure(
                        io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure.Kind.BUDGET, "FILE_PARSE_PREPROCESS_BATCH_BYTE_LIMIT", null);
        }
        row.state = "SUCCEEDED"; row.resultPayload = canonical(result); row.resultDigest = CanonicalJson.sha256Hex(json.valueToTree(result));
        row.outputArtifactId = result.artifact().artifactId(); row.completedAt = now;
        row.leaseToken = null; row.leaseUntil = null; row.safeErrorCode = null; row.nextRunAt = null; row.retryable = false;
        // Explicit NULLs are needed: MyBatis' default non-null strategy must not retain leases.
        int updated = mapper.update(row, updateScope(lease.context().scope()).eq("id", row.id).set("lease_token", null).set("lease_until", null)
                .set("safe_error_code", null).set("failure_kind", null).set("next_run_at", null));
        if (updated != 1) throw new IllegalStateException("preprocessing lease publication was lost");
        mapper.insertOutput(ids.get(), row, result.artifact().checksumSha256());
        return result;
    }
    @Override @Transactional
    public boolean fail(FileParsePreprocessUnit lease, io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure failure, Instant now) {
        lock(lease.context());
        if (current(lease, now) == null) return false;
        return mapper.update(null, updateScope(lease.context().scope()).eq("id", lease.id()).set("state", "FAILED")
                .set("safe_error_code", failure.code()).set("failure_kind", failure.kind().name()).set("retryable", failure.retryable()).set("lease_token", null).set("lease_until", null)) == 1;
    }
    @Override @Transactional
    public boolean defer(FileParsePreprocessUnit lease, String reason, Instant nextRunAt, Instant now) {
        if (nextRunAt == null || !nextRunAt.isAfter(now)) throw new IllegalArgumentException("resource wait requires future retry");
        lock(lease.context());
        if (current(lease, now) == null) return false;
        return mapper.update(null, updateScope(lease.context().scope()).eq("id", lease.id()).set("state", "WAITING_RESOURCE")
                .set("safe_error_code", reason).set("failure_kind", null).set("next_run_at", nextRunAt).set("lease_token", null).set("lease_until", null)) == 1;
    }
    @Override @Transactional(readOnly = true)
    public List<FileParsePreprocessUnit> findByRequest(FileParseExecutionScope scope) {
        return mapper.selectList(scoped(scope).orderByAsc("source_artifact_id", "page_index", "unit_code")).stream().map(this::snapshot).toList();
    }
    @Override @Transactional(readOnly = true)
    public Optional<FileParsePreprocessUnit> findByUnitCode(FileParseExecutionScope scope, String unitCode) {
        return Optional.ofNullable(find(scope, unitCode)).map(this::snapshot);
    }
    @Override @Transactional(readOnly = true)
    public Optional<FileParsePreprocessUnit> findByOutputArtifactId(FileParseExecutionScope scope, Long artifactId) {
        if (artifactId == null || artifactId < 1) throw new IllegalArgumentException("positive artifact required");
        return Optional.ofNullable(mapper.selectOne(scoped(scope).eq("output_artifact_id",artifactId))).map(this::snapshot);
    }
    @Override @Transactional(readOnly = true)
    public List<Output> findOutputs(FileParseExecutionScope scope, Long unitId) {
        if (unitId == null || unitId < 1) throw new IllegalArgumentException("positive unit required");
        return mapper.outputs(scope,unitId);
    }
    private FileParsePreprocessUnitEntity current(FileParsePreprocessUnit lease, Instant now) {
        var row = find(lease.context().scope(), lease.plan().unitCode());
        return row != null && row.state.equals("RUNNING") && row.id.equals(lease.id()) && row.planDigest.equals(lease.plan().digest()) && row.generation == lease.context().generation()
                && row.stageReceiptId.equals(lease.context().receiptId()) && row.attempt == lease.attempt()
                && row.leaseToken.equals(lease.leaseToken()) && row.leaseUntil.isAfter(now) ? row : null;
    }
    private Map<String, Object> lock(FileParsePreprocessContext context) {
        var request = mapper.lockRequest(context.scope());
        if (request == null || !"PROCESSING".equals(request.get("status"))
                || number(request.get("version_no")) != context.generation() || !mapper.receiptCurrent(context))
            throw new IllegalStateException("preprocessing request or actual stage receipt is stale");
        return request;
    }
    private void requireSource(FileParseExecutionScope scope, FileParsePreprocessPlan plan) {
        if (!mapper.artifactMatches(scope, plan.sourceArtifactId(), plan.inputDigest())) throw new IllegalArgumentException("preprocessing source missing or changed");
    }
    private void verifyOutput(FileParseExecutionScope scope, FileParsePreprocessPlan plan, FileParsePreprocessResult result) {
        var artifact = result.artifact();
        if (result.derivedInput() != null && !mapper.inputMatches(scope, result.derivedInput(), canonical(result.derivedInput().safeSummary())))
            throw new IllegalStateException("preprocessing derived input missing or changed");
        if (artifact.artifactRole() != plan.outputRole() || !java.util.Objects.equals(artifact.pageIndex(), plan.pageIndex())
                || !scope.tenantId().equals(artifact.tenantId()) || !scope.sourceAppId().equals(artifact.sourceAppId()) || !scope.requestId().equals(artifact.requestId())
                || !mapper.outputMatches(scope, artifact, canonical(artifact.safeSummary()), artifact.artifactRole().name())
                || !mapper.relationExists(scope, plan.sourceArtifactId(), artifact.artifactId(), plan.relationType().name()))
            throw new IllegalStateException("preprocessing output or provenance missing");
    }
    @Override public void verifyPublishedResult(FileParseExecutionScope scope,FileParsePreprocessPlan plan,FileParsePreprocessResult result,String executionRef) {
        verifyOutput(scope,plan,result);
        if(!mapper.unitOutputMatches(scope,result.unitId(),result.artifact().artifactId(),result.artifact().checksumSha256(),executionRef))
            throw new IllegalStateException("preprocessing output association missing or changed");
    }
    private FileParsePreprocessUnit snapshot(FileParsePreprocessUnitEntity row) {
        var plan = json.readValue(row.planSnapshot, FileParsePreprocessPlan.class);
        if (!plan.digest().equals(row.planDigest)) throw new IllegalStateException("preprocessing plan digest mismatch");
        var scope = new FileParseExecutionScope(row.tenantId, row.sourceAppId, row.requestId);
        var result = row.resultPayload == null ? null : json.readValue(row.resultPayload, FileParsePreprocessResult.class);
        if (result != null) {
            if (!CanonicalJson.sha256Hex(json.valueToTree(result)).equals(row.resultDigest)) throw new IllegalStateException("preprocessing result digest mismatch");
            verifyOutput(scope, plan, result);
            if (!result.artifact().artifactId().equals(row.outputArtifactId)
                    || !mapper.unitOutputMatches(scope, row.id, row.outputArtifactId, result.artifact().checksumSha256(), row.executionRef))
                throw new IllegalStateException("preprocessing output association missing or changed");
        }
        return new FileParsePreprocessUnit(row.id, new FileParsePreprocessContext(scope, row.stageReceiptId, row.generation), plan,
                FileParsePreprocessUnit.State.valueOf(row.state), row.attempt, row.leaseToken, row.leaseUntil, row.executionRef, result, row.safeErrorCode, row.retryable, row.failureKind == null ? null : io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure.Kind.valueOf(row.failureKind), row.nextRunAt);
    }
    private FileParsePreprocessUnitEntity find(FileParseExecutionScope scope, String code) { return mapper.selectOne(scoped(scope).eq("unit_code", code)); }
    private QueryWrapper<FileParsePreprocessUnitEntity> scoped(FileParseExecutionScope scope) {
        return new QueryWrapper<FileParsePreprocessUnitEntity>().eq("tenant_id", scope.tenantId()).eq("source_app_id", scope.sourceAppId()).eq("request_id", scope.requestId());
    }
    private com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<FileParsePreprocessUnitEntity> updateScope(FileParseExecutionScope scope) {
        return new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<FileParsePreprocessUnitEntity>().eq("tenant_id", scope.tenantId()).eq("source_app_id", scope.sourceAppId()).eq("request_id", scope.requestId());
    }
    private String canonical(Object value) { return CanonicalJson.toCanonicalString(json.valueToTree(value)); }
    private static Long number(Object value) { return value == null ? null : ((Number) value).longValue(); }
}

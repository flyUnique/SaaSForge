package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItem;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState;
import io.saasforge.fileparsing.core.workspace.FileParseWorkspaceActorValidator;
import io.saasforge.fileparsing.port.FileParseCandidateItemRepository;
import io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec;

import java.time.Instant;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

public final class MybatisFileParseCandidateItemRepository implements FileParseCandidateItemRepository {

    private final FileParseCandidateItemMapper mapper;
    private final FileParsingEntityConverter converter;
    private final FileParsePayloadJsonCodec payloadJson;

    public MybatisFileParseCandidateItemRepository(
            FileParseCandidateItemMapper mapper,
            FileParsingEntityConverter converter,
            FileParsePayloadJsonCodec payloadJson
    ) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
        this.payloadJson = Objects.requireNonNull(payloadJson, "payloadJson must not be null");
    }

    @Override
    public void save(FileParseCandidateItem item) {
        Objects.requireNonNull(item, "candidate item must not be null");
        FileParseCandidateItemEntity entity = converter.toCandidateItemEntity(item);
        if (item.redactedAt() == null) {
            entity.candidatePayload = payloadJson.encode(item.candidatePayload());
        }
        mapper.insert(entity);
    }

    @Override
    public List<FileParseCandidateItem> findByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
        return mapper.selectList(new QueryWrapper<FileParseCandidateItemEntity>()
                        .eq("tenant_id", FileParseWorkspaceRepositorySupport.requireId(tenantId, "tenantId"))
                        .eq("source_app_id", FileParseWorkspaceRepositorySupport.requireId(sourceAppId, "sourceAppId"))
                        .eq("request_id", FileParseWorkspaceRepositorySupport.requireId(requestId, "requestId"))
                        .orderByAsc("candidate_item_id"))
                .stream().map(this::toCandidateItem).toList();
    }

    @Override
    public List<ReadBinding> findByRequestIds(Long tenantId, Long sourceAppId, List<Long> requestIds) {
        Long tenant = FileParseWorkspaceRepositorySupport.requireId(tenantId, "tenantId");
        Long app = FileParseWorkspaceRepositorySupport.requireId(sourceAppId, "sourceAppId");
        List<Long> ids = FileParseWorkspaceRepositorySupport.requireRequestIds(requestIds);
        if (ids.isEmpty()) return List.of();
        List<ReadBinding> bindings = new ArrayList<>();
        AtomicReference<RuntimeException> invalid = new AtomicReference<>();
        mapper.scanByRequestIds(tenant, app, ids, row -> {
            try {
                bindings.add(ReadBinding.from(toCandidateItem(row.getResultObject())));
            } catch (RuntimeException failure) {
                invalid.set(failure);
                row.stop();
            }
        });
        // Domain validation failures retain their original type, rather than being translated as SQL failures.
        if (invalid.get() != null) throw invalid.get();
        return List.copyOf(bindings);
    }

    @Override
    public StateCounts countStatesByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
        return mapper.countStatesByRequestId(
                FileParseWorkspaceRepositorySupport.requireId(tenantId, "tenantId"),
                FileParseWorkspaceRepositorySupport.requireId(sourceAppId, "sourceAppId"),
                FileParseWorkspaceRepositorySupport.requireId(requestId, "requestId")
        );
    }

    @Override
    public Optional<FileParseCandidateItem> findById(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            Long candidateItemId
    ) {
        return Optional.ofNullable(mapper.selectOne(scopedById(tenantId, sourceAppId, requestId, candidateItemId)))
                .map(this::toCandidateItem);
    }

    @Override
    public Optional<FileParseCandidateItem> findByIdForUpdate(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            Long candidateItemId
    ) {
        return Optional.ofNullable(mapper.selectOne(
                        scopedById(tenantId, sourceAppId, requestId, candidateItemId).last("FOR UPDATE")
                ))
                .map(this::toCandidateItem);
    }

    @Override
    public boolean compareAndSetReviewState(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            Long candidateItemId,
            long expectedVersionNo,
            String expectedCandidateDigest,
            FileParseCandidateItemState nextState,
            String updatedByType,
            Long updatedById,
            String updatedByRef,
            Instant updatedAt,
            Map<String, Object> safeSummary
    ) {
        requireReviewState(nextState);
        requireNonNegative(expectedVersionNo, "expectedVersionNo");
        FileParseWorkspaceActorValidator.requireTrustedActor(updatedByType, updatedById, updatedByRef);
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        return mapper.update(null, new UpdateWrapper<FileParseCandidateItemEntity>()
                .set("state", nextState.name())
                .setSql("safe_summary = cast({0} as jsonb)", converter.toSafeSummaryJson(safeSummary))
                .set("version_no", expectedVersionNo + 1)
                .set("updated_by_type", updatedByType)
                .set("updated_by_id", updatedById)
                .set("updated_by_ref", updatedByRef)
                .set("updated_at", updatedAt)
                .eq("tenant_id", FileParseWorkspaceRepositorySupport.requireId(tenantId, "tenantId"))
                .eq("source_app_id", FileParseWorkspaceRepositorySupport.requireId(sourceAppId, "sourceAppId"))
                .eq("request_id", FileParseWorkspaceRepositorySupport.requireId(requestId, "requestId"))
                .eq("candidate_item_id", FileParseWorkspaceRepositorySupport.requireId(candidateItemId, "candidateItemId"))
                .eq("version_no", expectedVersionNo)
                .eq("candidate_digest", requireText(expectedCandidateDigest, "expectedCandidateDigest"))
                .in("state", FileParseCandidateItemState.READY.name(), FileParseCandidateItemState.FAILED.name())) == 1;
    }

    @Override
    public boolean compareAndSetDeletedState(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            Long candidateItemId,
            long expectedVersionNo,
            String expectedCandidateDigest,
            String updatedByType,
            Long updatedById,
            String updatedByRef,
            Instant updatedAt,
            Map<String, Object> safeSummary
    ) {
        requireNonNegative(expectedVersionNo, "expectedVersionNo");
        FileParseWorkspaceActorValidator.requireTrustedActor(updatedByType, updatedById, updatedByRef);
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        return mapper.update(null, new UpdateWrapper<FileParseCandidateItemEntity>()
                .setSql("state = 'DELETED'")
                .setSql("safe_summary = cast({0} as jsonb)", converter.toSafeSummaryJson(safeSummary))
                .set("version_no", expectedVersionNo + 1)
                .set("updated_by_type", updatedByType)
                .set("updated_by_id", updatedById)
                .set("updated_by_ref", updatedByRef)
                .set("updated_at", updatedAt)
                .eq("tenant_id", FileParseWorkspaceRepositorySupport.requireId(tenantId, "tenantId"))
                .eq("source_app_id", FileParseWorkspaceRepositorySupport.requireId(sourceAppId, "sourceAppId"))
                .eq("request_id", FileParseWorkspaceRepositorySupport.requireId(requestId, "requestId"))
                .eq("candidate_item_id", FileParseWorkspaceRepositorySupport.requireId(candidateItemId, "candidateItemId"))
                .eq("version_no", expectedVersionNo)
                .eq("candidate_digest", requireText(expectedCandidateDigest, "expectedCandidateDigest"))
                .in("state", FileParseCandidateItemState.DRAFT.name(), FileParseCandidateItemState.READY.name(),
                        FileParseCandidateItemState.FAILED.name())) == 1;
    }

    private static QueryWrapper<FileParseCandidateItemEntity> scopedById(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            Long candidateItemId
    ) {
        return new QueryWrapper<FileParseCandidateItemEntity>()
                .eq("tenant_id", FileParseWorkspaceRepositorySupport.requireId(tenantId, "tenantId"))
                .eq("source_app_id", FileParseWorkspaceRepositorySupport.requireId(sourceAppId, "sourceAppId"))
                .eq("request_id", FileParseWorkspaceRepositorySupport.requireId(requestId, "requestId"))
                .eq("candidate_item_id", FileParseWorkspaceRepositorySupport.requireId(candidateItemId, "candidateItemId"));
    }

    private FileParseCandidateItem toCandidateItem(FileParseCandidateItemEntity entity) {
        JsonNode candidatePayload = JsonNodeFactory.instance.objectNode();
        if (entity.redactedAt == null) {
            candidatePayload = payloadJson.decode(entity.candidatePayload);
            if (!Objects.equals(entity.candidateDigest, CanonicalJson.sha256Hex(candidatePayload))) {
                throw new IllegalStateException("file parse candidate payload digest mismatch");
            }
        }
        return converter.toCandidateItem(entity, candidatePayload);
    }

    private static void requireReviewState(FileParseCandidateItemState state) {
        Objects.requireNonNull(state, "nextState must not be null");
        if (state != FileParseCandidateItemState.ACCEPTED && state != FileParseCandidateItemState.REJECTED) {
            throw new IllegalArgumentException("nextState must be ACCEPTED or REJECTED");
        }
    }

    private static void requireNonNegative(long value, String fieldName) {
        if (value < 0) {
            throw new IllegalArgumentException(fieldName + " must not be negative");
        }
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}

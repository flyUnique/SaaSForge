package io.saasforge.agent.adapter.persistence.mybatis.metadata;


import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.core.scope.AgentMetadataNotFoundException;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.payload.AgentPayloadContexts;
import io.saasforge.agent.core.definition.AgentDraft;
import io.saasforge.agent.core.definition.AgentDraftContent;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.metadata.AgentDraftRepository;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisAgentDraftRepository implements AgentDraftRepository {

    private final AgentDraftMapper draftMapper;
    private final AgentDraftCapabilityMapper capabilityMapper;
    private final AgentDraftSkillMapper skillMapper;
    private final AgentPayloadCodec payloadPayloadCodec;
    private final ObjectMapper objectMapper;

    public MybatisAgentDraftRepository(
            AgentDraftMapper draftMapper,
            AgentDraftCapabilityMapper capabilityMapper,
            AgentDraftSkillMapper skillMapper,
            AgentPayloadCodec payloadPayloadCodec,
            ObjectMapper objectMapper
    ) {
        this.draftMapper = Objects.requireNonNull(draftMapper, "draftMapper must not be null");
        this.capabilityMapper = Objects.requireNonNull(capabilityMapper, "capabilityMapper must not be null");
        this.skillMapper = Objects.requireNonNull(skillMapper, "skillMapper must not be null");
        this.payloadPayloadCodec = Objects.requireNonNull(payloadPayloadCodec, "payloadPayloadCodec must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    public Optional<AgentDraft> find(MetadataOwner scope, Long definitionId) {
        MetadataOwner requiredScope = AgentMetadataPersistenceSupport.requireScope(scope);
        AgentDraftEntity entity = draftMapper.selectExact(
                requiredScope.appId(),
                requiredScope.tenantId(),
                AgentMetadataPersistenceSupport.requirePositive(definitionId, "definitionId")
        );
        return Optional.ofNullable(entity).map(this::toDomain);
    }

    @Override
    public Optional<SafeSummary> findSafeSummary(MetadataOwner scope, Long definitionId) {
        MetadataOwner requiredScope = AgentMetadataPersistenceSupport.requireScope(scope);
        AgentDraftEntity entity = draftMapper.selectSafeSummary(
                requiredScope.appId(),
                requiredScope.tenantId(),
                AgentMetadataPersistenceSupport.requirePositive(definitionId, "definitionId")
        );
        return Optional.ofNullable(entity).map(row -> new SafeSummary(
                row.id,
                row.definitionId,
                row.baseReleaseId,
                row.safeSummary,
                row.materializedReleaseId,
                row.materializedDraftVersionNo,
                row.materializedContentHash,
                row.versionNo,
                row.updatedAt
        ));
    }

    @Override
    public long emptyVersion(MetadataOwner scope, Long definitionId) {
        var owner = AgentMetadataPersistenceSupport.requireScope(scope);
        return draftMapper.emptyVersion(owner.appId(), owner.tenantId(),
                AgentMetadataPersistenceSupport.requirePositive(definitionId, "definitionId"));
    }

    @Override
    public void insert(AgentDraft draft) {
        assertActiveTransaction();
        AgentDraft aggregate = Objects.requireNonNull(draft, "draft must not be null");
        lockReleaseInputs(aggregate);
        if (!draftMapper.lockParent(aggregate.scope().appId(), aggregate.scope().tenantId(), aggregate.definitionId())) {
            throw new AgentMetadataNotFoundException("agent definition not found");
        }
        // The draft could have been created and deleted while this first save was waiting for its parent.
        long empty = emptyVersion(aggregate.scope(), aggregate.definitionId());
        if (empty > 0 && aggregate.versionNo() != Math.incrementExact(empty)) {
            throw new ApplicationException(ErrorType.CONFLICT, "AGENT_DRAFT_VERSION_CONFLICT", "agent draft version conflict");
        }
        draftMapper.insert(toEntity(aggregate));
        insertBindings(aggregate);
    }

    @Override
    public boolean updateIfVersionMatches(AgentDraft draft, long expectedVersionNo) {
        assertActiveTransaction();
        AgentDraft aggregate = Objects.requireNonNull(draft, "draft must not be null");
        long expected = AgentMetadataPersistenceSupport.requireNonNegative(expectedVersionNo, "expectedVersionNo");
        lockReleaseInputs(aggregate);
        if (draftMapper.updateIfVersionMatches(toEntity(aggregate), expected) != 1) {
            return false;
        }
        deleteBindings(aggregate.scope(), aggregate.id());
        insertBindings(aggregate);
        return true;
    }

    private void lockReleaseInputs(AgentDraft draft) {
        // Existing drafts may refer to retired versions for editing, never to abandoned ones.
        var owner = draft.scope();
        java.util.stream.Stream.of(draft.baseReleaseId(), draft.materializedReleaseId())
                .filter(Objects::nonNull).distinct().sorted().forEach(id -> {
                    if (!draftMapper.lockRetainedRelease(owner.appId(), owner.tenantId(), draft.definitionId(), id)) {
                        throw new AgentMetadataNotFoundException("agent release not found");
                    }
                });
        var capabilities = draft.content().capabilityBindings().stream()
                .map(binding -> binding.capabilityVersionId()).distinct().sorted().toList();
        if (!capabilities.isEmpty() && !capabilities.equals(
                draftMapper.lockRetainedCapabilities(owner.appId(), owner.tenantId(), capabilities))) {
            throw new AgentMetadataNotFoundException("agent capability version not found");
        }
        var skills = draft.content().skillBindings().stream()
                .map(binding -> binding.skillReleaseId()).distinct().sorted().toList();
        if (!skills.isEmpty() && !skills.equals(draftMapper.lockRetainedSkills(owner.appId(), owner.tenantId(), skills))) {
            throw new AgentMetadataNotFoundException("agent skill release not found");
        }
    }

    @Override
    public AgentDraft lock(MetadataOwner scope, Long definitionId) {
        assertActiveTransaction();
        MetadataOwner requiredScope = AgentMetadataPersistenceSupport.requireScope(scope);
        AgentDraftEntity entity = draftMapper.selectExactForUpdate(
                requiredScope.appId(),
                requiredScope.tenantId(),
                AgentMetadataPersistenceSupport.requirePositive(definitionId, "definitionId")
        );
        if (entity == null) {
            throw new ApplicationException(ErrorType.CONFLICT, "AGENT_DRAFT_VERSION_CONFLICT", "agent draft version conflict");
        }
        return toDomain(entity);
    }

    @Override
    public boolean existsByMaterializedReleaseId(MetadataOwner scope, Long releaseId) {
        MetadataOwner requiredScope = AgentMetadataPersistenceSupport.requireScope(scope);
        return draftMapper.existsByMaterializedReleaseId(
                requiredScope.appId(),
                requiredScope.tenantId(),
                AgentMetadataPersistenceSupport.requirePositive(releaseId, "releaseId")
        );
    }

    private AgentDraftEntity toEntity(AgentDraft draft) {
        JsonNode plaintext = objectMapper.valueToTree(draft.content());
        AgentStoredPayload storedPayload = payloadPayloadCodec.encode(
                AgentPayloadContexts.draftContent(draft.scope(), draft.id()),
                plaintext
        );
        AgentDraftEntity entity = new AgentDraftEntity();
        entity.id = draft.id();
        entity.appId = draft.scope().appId();
        entity.tenantId = draft.scope().tenantId();
        entity.definitionId = draft.definitionId();
        entity.baseReleaseId = draft.baseReleaseId();
        entity.contentPayload = storedPayload.payload();
        entity.contentDigest = storedPayload.digest();
        entity.safeSummary = safeSummary(draft.content()).toString();
        entity.materializedReleaseId = draft.materializedReleaseId();
        entity.materializedDraftVersionNo = draft.materializedDraftVersionNo();
        entity.materializedContentHash = draft.materializedContentHash();
        entity.lastMutationId = draft.lastMutationId();
        entity.lastMutationRequestHash = draft.lastMutationRequestHash();
        entity.createdBy = draft.createdBy();
        entity.updatedBy = draft.updatedBy();
        entity.createdAt = draft.createdAt();
        entity.updatedAt = draft.updatedAt();
        entity.versionNo = draft.versionNo();
        return entity;
    }

    private AgentDraft toDomain(AgentDraftEntity entity) {
        MetadataOwner scope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(entity.appId, entity.tenantId);
        AgentStoredPayload storedPayload = new AgentStoredPayload(entity.contentPayload, entity.contentDigest);
        JsonNode plaintext = payloadPayloadCodec.decode(
                AgentPayloadContexts.draftContent(scope, entity.id),
                storedPayload
        );
        AgentDraftContent content;
        try {
            content = objectMapper.treeToValue(plaintext, AgentDraftContent.class);
        } catch (JacksonException ex) {
            throw new IllegalStateException("agent draft payload is invalid");
        }
        verifyBindings(scope, entity.id, content);
        return AgentDraft.rehydrate(
                entity.id,
                scope,
                entity.definitionId,
                entity.baseReleaseId,
                content,
                entity.materializedReleaseId,
                entity.materializedDraftVersionNo,
                entity.materializedContentHash,
                entity.lastMutationId,
                entity.lastMutationRequestHash,
                entity.createdBy,
                entity.updatedBy,
                entity.createdAt,
                entity.updatedAt,
                entity.versionNo
        );
    }

    private void insertBindings(AgentDraft draft) {
        for (int index = 0; index < draft.content().capabilityBindings().size(); index++) {
            AgentDraftCapabilityEntity row = new AgentDraftCapabilityEntity();
            row.id = MybatisPlusIdGenerator.nextId();
            row.appId = draft.scope().appId();
            row.tenantId = draft.scope().tenantId();
            row.draftId = draft.id();
            row.capabilityVersionId = draft.content().capabilityBindings().get(index).capabilityVersionId();
            row.sortNo = index;
            capabilityMapper.insert(row);
        }
        for (int index = 0; index < draft.content().skillBindings().size(); index++) {
            AgentDraftSkillEntity row = new AgentDraftSkillEntity();
            row.id = MybatisPlusIdGenerator.nextId();
            row.appId = draft.scope().appId();
            row.tenantId = draft.scope().tenantId();
            row.draftId = draft.id();
            row.skillReleaseId = draft.content().skillBindings().get(index).skillReleaseId();
            row.sortNo = index;
            skillMapper.insert(row);
        }
    }

    private void deleteBindings(MetadataOwner scope, Long draftId) {
        capabilityMapper.deleteByDraft(scope.appId(), scope.tenantId(), draftId);
        skillMapper.deleteByDraft(scope.appId(), scope.tenantId(), draftId);
    }

    private void verifyBindings(MetadataOwner scope, Long draftId, AgentDraftContent content) {
        List<Long> storedCapabilities = capabilityMapper.selectByDraft(scope.appId(), scope.tenantId(), draftId)
                .stream()
                .map(row -> row.capabilityVersionId)
                .toList();
        List<Long> contentCapabilities = content.capabilityBindings().stream()
                .map(binding -> binding.capabilityVersionId())
                .toList();
        if (!storedCapabilities.equals(contentCapabilities)) {
            throw new IllegalStateException("agent draft capability bindings do not match stored content");
        }
        List<Long> storedSkills = skillMapper.selectByDraft(scope.appId(), scope.tenantId(), draftId)
                .stream()
                .map(row -> row.skillReleaseId)
                .toList();
        List<Long> contentSkills = content.skillBindings().stream()
                .map(binding -> binding.skillReleaseId())
                .toList();
        if (!storedSkills.equals(contentSkills)) {
            throw new IllegalStateException("agent draft skill bindings do not match stored content");
        }
    }

    private ObjectNode safeSummary(AgentDraftContent content) {
        ObjectNode summary = objectMapper.createObjectNode();
        if (content.modelProfileCode() != null) {
            summary.put("modelProfileCode", content.modelProfileCode());
        }
        summary.put("capabilityCount", content.capabilityBindings().size());
        summary.put("skillCount", content.skillBindings().size());
        summary.put("hasInstruction", !content.systemInstruction().isBlank());
        return summary;
    }

    private static void assertActiveTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("agent draft mutation requires an active transaction");
        }
    }
}

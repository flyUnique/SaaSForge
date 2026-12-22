package io.saasforge.ai.adapter.persistence.mybatis;

import io.saasforge.ai.core.AiManagedModelProfile;
import io.saasforge.ai.core.AiModelProfileRevision;
import io.saasforge.ai.port.AiModelProfileCatalogRepository;
import io.saasforge.metadata.MetadataScope;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisAiModelProfileCatalogRepository implements AiModelProfileCatalogRepository {
    private final AiModelProfileMapper mapper;
    public MybatisAiModelProfileCatalogRepository(AiModelProfileMapper mapper) { this.mapper=Objects.requireNonNull(mapper); }
    @Override public Optional<AiManagedModelProfile> find(Long appId, String code) {
        return Optional.ofNullable(mapper.find(AiManagedModelProfile.requireId(appId,"appId"), AiManagedModelProfile.requireCode(code)))
                .map(AiModelProfileEntity::toDomain);
    }
    @Override public List<AiManagedModelProfile> list(Long appId) {
        return mapper.list(AiManagedModelProfile.requireId(appId,"appId")).stream().map(AiModelProfileEntity::toDomain).toList();
    }
    @Override public List<AiManagedModelProfile> search(Long appId, String search, long offset, int limit) {
        requirePage(offset,limit);
        return mapper.search(AiManagedModelProfile.requireId(appId,"appId"),Objects.requireNonNull(search),offset,limit).stream()
                .map(AiModelProfileEntity::toDomain).toList();
    }
    @Override public long count(Long appId,String search) {
        return mapper.count(AiManagedModelProfile.requireId(appId,"appId"),Objects.requireNonNull(search));
    }
    @Override public long revisionCount(Long appId,String code) {
        return mapper.revisionCount(AiManagedModelProfile.requireId(appId,"appId"),AiManagedModelProfile.requireCode(code));
    }
    @Override public void insert(AiManagedModelProfile profile, AiModelProfileRevision revision) {
        requireCreation(profile, revision, MetadataScope.APP);
        if (mapper.insert(AiModelProfileEntity.from(profile))!=1) throw new IllegalStateException("AI model insert failed");
        append(profile,revision);
    }
    @Override public boolean update(long expectedVersionNo, AiManagedModelProfile profile, AiModelProfileRevision revision) {
        requireTransaction(); validateRevision(profile,revision);
        if (profile.metadataScope() != MetadataScope.APP) throw new IllegalArgumentException("APP model required");
        if (profile.versionNo()!=Math.addExact(expectedVersionNo,1)) throw new IllegalArgumentException("invalid next model version");
        if (mapper.update(expectedVersionNo,AiModelProfileEntity.from(profile))!=1) return false;
        append(profile,revision); return true;
    }
    @Override
    public Optional<AiManagedModelProfile> findGlobalGatewayModel(String gatewayKey, String code) {
        return Optional.ofNullable(mapper.findGlobalGatewayModel(gatewayKey, AiManagedModelProfile.requireCode(code)))
                .map(AiModelProfileEntity::toDomain);
    }

    @Override
    public List<AiManagedModelProfile> listGlobalGatewayModels(String gatewayKey) {
        return mapper.listGlobalGatewayModels(gatewayKey).stream().map(AiModelProfileEntity::toDomain).toList();
    }

    @Override
    public List<AiManagedModelProfile> pageGlobalGatewayModels(String gatewayKey, long offset, int limit) {
        requirePage(offset, limit);
        return mapper.pageGlobalGatewayModels(gatewayKey, offset, limit).stream().map(AiModelProfileEntity::toDomain).toList();
    }

    @Override
    public long countGlobalGatewayModels(String gatewayKey) {
        return mapper.countGlobalGatewayModels(gatewayKey);
    }

    @Override
    public boolean insertGlobalGatewayModelIfAbsent(AiManagedModelProfile model, AiModelProfileRevision revision) {
        requireCreation(model, revision, MetadataScope.GLOBAL);
        if (mapper.insertGlobalGatewayModelIfAbsent(AiModelProfileEntity.from(model)) == 0) {
            // Concurrent inserts can conflict on either unique gateway index. Only an existing model name is a replay.
            if (mapper.globalGatewayModelExists(model.gatewayKey(), model.settings().modelName())) return false;
            throw new DuplicateKeyException("Global AI model identity already exists");
        }
        append(model, revision);
        return true;
    }
    @Override public List<AiModelProfileRevision> revisions(Long appId, String code, long offset, int limit) {
        requirePage(offset,limit);
        return mapper.revisions(AiManagedModelProfile.requireId(appId,"appId"),AiManagedModelProfile.requireCode(code),offset,limit).stream()
                .map(AiModelProfileEntity::toRevision).toList();
    }
    private static void requirePage(long offset,int limit) {
        if(offset<0 || limit<1 || limit>100) throw new IllegalArgumentException("invalid page request");
    }
    private void append(AiManagedModelProfile profile,AiModelProfileRevision revision) {
        if(mapper.appendRevision(AiModelProfileEntity.from(profile),revision)!=1) throw new IllegalStateException("AI model revision insert failed");
    }
    private static void validateRevision(AiManagedModelProfile profile,AiModelProfileRevision revision) {
        if(!profile.equals(revision.profile())) throw new IllegalArgumentException("revision must match profile");
    }
    private static void requireCreation(AiManagedModelProfile profile, AiModelProfileRevision revision, MetadataScope scope) {
        requireTransaction();
        validateRevision(profile, revision);
        if (profile.metadataScope() != scope || profile.versionNo() != 0L || revision.action() != AiModelProfileRevision.Action.CREATE) {
            throw new IllegalArgumentException("invalid model creation");
        }
    }
    private static void requireTransaction() {
        if(!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("AI model write requires owning transaction");
    }
}

package io.saasforge.messaging.adapter.persistence.mybatis.config;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.config.MessagingSubscription;
import io.saasforge.messaging.core.config.MessagingSubscriptionRevision;
import io.saasforge.messaging.core.config.MessagingConfigurationQuery;
import io.saasforge.messaging.core.config.MessagingPage;
import io.saasforge.messaging.port.config.MessagingSubscriptionRepository;
import java.util.Optional;

public final class MybatisPlusMessagingSubscriptionRepository implements MessagingSubscriptionRepository {
    private final MessagingSubscriptionMapper mapper;
    private final MessagingSubscriptionRevisionMapper revisionMapper;
    private final MessagingConfigurationStore<MessagingSubscriptionEntity,MessagingSubscription> heads;
    private final MessagingConfigurationStore<MessagingSubscriptionRevisionEntity,MessagingSubscriptionRevision> revisions;
    public MybatisPlusMessagingSubscriptionRepository(MessagingSubscriptionMapper mapper, MessagingSubscriptionRevisionMapper revisionMapper) {
        this.mapper=mapper; this.revisionMapper=revisionMapper;
        heads=new MessagingConfigurationStore<>(mapper,MessagingConfigurationCodec::domain);
        revisions=new MessagingConfigurationStore<>(revisionMapper,MessagingConfigurationCodec::domain);
    }
    @Override public Optional<MessagingSubscription> find(MetadataOwner owner, Long id) { return heads.find(owner,id,false); }
    @Override public Optional<MessagingSubscription> lock(MetadataOwner owner, Long id) { return heads.find(owner,id,true); }
    @Override public Optional<MessagingSubscription> findByCode(MetadataOwner owner, String code) { return heads.findByCode(owner,code); }
    @Override public void insert(MessagingSubscription value) { mapper.insert(MessagingConfigurationCodec.entity(value)); }
    @Override public boolean update(MessagingSubscription value, long expectedVersion) { return heads.update(value.owner(),MessagingConfigurationCodec.entity(value),expectedVersion); }
    @Override public void insertRevision(MessagingSubscriptionRevision value) { revisionMapper.insert(MessagingConfigurationCodec.entity(value)); }
    @Override public Optional<MessagingSubscriptionRevision> findRevision(MetadataOwner owner, Long id) { return revisions.find(owner,id,false); }
    @Override public MessagingPage<MessagingSubscriptionRevision> revisions(MetadataOwner owner, Long id, int pageNo, int pageSize) { return revisions.revisions(owner,"subscription_id",id,pageNo,pageSize); }
    @Override public MessagingPage<MessagingSubscription> page(MetadataOwner owner, MessagingConfigurationQuery query) { return heads.heads(owner,query); }
    @Override public boolean hasActiveReferences(MetadataOwner owner, Long id) { return find(owner,id).isPresent() && mapper.hasActiveReferences(id); }
}

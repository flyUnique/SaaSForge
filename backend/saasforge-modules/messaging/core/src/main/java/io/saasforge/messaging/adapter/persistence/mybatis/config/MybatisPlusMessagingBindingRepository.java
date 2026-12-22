package io.saasforge.messaging.adapter.persistence.mybatis.config;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.config.MessagingBinding;
import io.saasforge.messaging.core.config.MessagingBindingRevision;
import io.saasforge.messaging.core.config.MessagingConfigurationQuery;
import io.saasforge.messaging.core.config.MessagingPage;
import io.saasforge.messaging.port.config.MessagingBindingRepository;
import java.util.Optional;

public final class MybatisPlusMessagingBindingRepository implements MessagingBindingRepository {
    private final MessagingBindingMapper mapper;
    private final MessagingBindingRevisionMapper revisionMapper;
    private final MessagingConfigurationStore<MessagingBindingEntity,MessagingBinding> heads;
    private final MessagingConfigurationStore<MessagingBindingRevisionEntity,MessagingBindingRevision> revisions;
    private final MessagingConfigurationActionMapper actions;
    public MybatisPlusMessagingBindingRepository(MessagingBindingMapper mapper, MessagingBindingRevisionMapper revisionMapper, MessagingConfigurationActionMapper actions) {
        this.mapper=mapper; this.revisionMapper=revisionMapper;
        heads=new MessagingConfigurationStore<>(mapper,MessagingConfigurationCodec::domain);
        revisions=new MessagingConfigurationStore<>(revisionMapper,MessagingConfigurationCodec::domain);
        this.actions=actions;
    }
    @Override public Optional<MessagingBinding> find(MetadataOwner owner, Long id) { return heads.find(owner,id,false); }
    @Override public Optional<MessagingBinding> lock(MetadataOwner owner, Long id) { return heads.find(owner,id,true); }
    @Override public Optional<MessagingBinding> findByCode(MetadataOwner owner, String code) { return heads.findByCode(owner,code); }
    @Override public void insert(MessagingBinding value) { mapper.insert(MessagingConfigurationCodec.entity(value)); }
    @Override public boolean update(MessagingBinding value, long expectedVersion) { return heads.update(value.owner(),MessagingConfigurationCodec.entity(value),expectedVersion); }
    @Override public void insertRevision(MessagingBindingRevision value) { revisionMapper.insert(MessagingConfigurationCodec.entity(value)); }
    @Override public Optional<MessagingBindingRevision> findRevision(MetadataOwner owner, Long id) { return revisions.find(owner,id,false); }
    @Override public MessagingPage<MessagingBindingRevision> revisions(MetadataOwner owner, Long id, int pageNo, int pageSize) { return revisions.revisions(owner,"binding_id",id,pageNo,pageSize); }
    @Override public MessagingPage<MessagingBinding> page(MetadataOwner owner, MessagingConfigurationQuery query) { return heads.heads(owner,query); }
    @Override public boolean hasActiveReferences(MetadataOwner owner, Long id) { return find(owner,id).isPresent() && mapper.hasActiveReferences(id); }
    @Override public boolean wasActivated(MetadataOwner owner, Long id, Long revision) { return findRevision(owner,revision).filter(value -> value.bindingId().equals(id)).isPresent() && MessagingConfigurationStore.wasActivated(actions,owner,"BINDING",id,revision); }
    @Override public Optional<MessagingBinding> findDefault(MetadataOwner owner, String channel) {
        return Optional.ofNullable(mapper.selectOne(MessagingConfigurationStore.<MessagingBindingEntity>owned(owner).eq("channel_code",channel).eq("default_target",true))).map(MessagingConfigurationCodec::domain);
    }
    @Override public void lockDefaultChannel(MetadataOwner owner, String channel) {
        io.saasforge.messaging.core.config.MessagingConfigValues.owner(owner);
        mapper.lockDefaultChannel("messaging-default|"+owner.scope()+"|"+owner.appId()+"|"+channel);
    }
}

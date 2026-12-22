package io.saasforge.messaging.adapter.persistence.mybatis.config;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.config.MessagingConnection;
import io.saasforge.messaging.core.config.MessagingConnectionRevision;
import io.saasforge.messaging.core.config.MessagingConfigurationQuery;
import io.saasforge.messaging.core.config.MessagingPage;
import io.saasforge.messaging.port.config.MessagingConnectionRepository;
import java.util.Optional;

public final class MybatisPlusMessagingConnectionRepository implements MessagingConnectionRepository {
    private final MessagingConnectionMapper mapper;
    private final MessagingConnectionRevisionMapper revisionMapper;
    private final MessagingConfigurationStore<MessagingConnectionEntity,MessagingConnection> heads;
    private final MessagingConfigurationStore<MessagingConnectionRevisionEntity,MessagingConnectionRevision> revisions;
    private final MessagingConfigurationActionMapper actions;
    public MybatisPlusMessagingConnectionRepository(MessagingConnectionMapper mapper, MessagingConnectionRevisionMapper revisionMapper, MessagingConfigurationActionMapper actions) {
        this.mapper=mapper; this.revisionMapper=revisionMapper;
        heads=new MessagingConfigurationStore<>(mapper,MessagingConfigurationCodec::domain);
        revisions=new MessagingConfigurationStore<>(revisionMapper,MessagingConfigurationCodec::domain);
        this.actions=actions;
    }
    @Override public Optional<MessagingConnection> find(MetadataOwner owner, Long id) { return heads.find(owner,id,false); }
    @Override public Optional<MessagingConnection> lock(MetadataOwner owner, Long id) { return heads.find(owner,id,true); }
    @Override public Optional<MessagingConnection> findByCode(MetadataOwner owner, String code) { return heads.findByCode(owner,code); }
    @Override public void insert(MessagingConnection value) { mapper.insert(MessagingConfigurationCodec.entity(value)); }
    @Override public boolean update(MessagingConnection value, long expectedVersion) { return heads.update(value.owner(),MessagingConfigurationCodec.entity(value),expectedVersion); }
    @Override public void insertRevision(MessagingConnectionRevision value) { revisionMapper.insert(MessagingConfigurationCodec.entity(value)); }
    @Override public Optional<MessagingConnectionRevision> findRevision(MetadataOwner owner, Long id) { return revisions.find(owner,id,false); }
    @Override public MessagingPage<MessagingConnectionRevision> revisions(MetadataOwner owner, Long id, int pageNo, int pageSize) { return revisions.revisions(owner,"connection_id",id,pageNo,pageSize); }
    @Override public MessagingPage<MessagingConnection> page(MetadataOwner owner, MessagingConfigurationQuery query) { return heads.heads(owner,query); }
    @Override public boolean hasActiveReferences(MetadataOwner owner, Long id) { return find(owner,id).isPresent() && mapper.hasActiveReferences(id); }
    @Override public boolean wasActivated(MetadataOwner owner, Long id, Long revision) { return findRevision(owner,revision).filter(value -> value.connectionId().equals(id)).isPresent() && MessagingConfigurationStore.wasActivated(actions,owner,"CONNECTION",id,revision); }
}

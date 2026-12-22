package io.saasforge.messaging.port.config;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.config.MessagingConnection;
import io.saasforge.messaging.core.config.MessagingConnectionRevision;
import io.saasforge.messaging.core.config.MessagingConfigurationQuery;
import io.saasforge.messaging.core.config.MessagingPage;
import java.util.Optional;

public interface MessagingConnectionRepository {
    Optional<MessagingConnection> find(MetadataOwner owner, Long id);
    Optional<MessagingConnection> lock(MetadataOwner owner, Long id);
    Optional<MessagingConnection> findByCode(MetadataOwner owner, String code);
    void insert(MessagingConnection connection);
    boolean update(MessagingConnection connection, long expectedVersion);
    void insertRevision(MessagingConnectionRevision revision);
    Optional<MessagingConnectionRevision> findRevision(MetadataOwner owner, Long revisionId);
    MessagingPage<MessagingConnectionRevision> revisions(MetadataOwner owner, Long connectionId, int pageNo, int pageSize);
    MessagingPage<MessagingConnection> page(MetadataOwner owner, MessagingConfigurationQuery query);
    boolean hasActiveReferences(MetadataOwner owner, Long connectionId);
    boolean wasActivated(MetadataOwner owner, Long connectionId, Long revisionId);
}

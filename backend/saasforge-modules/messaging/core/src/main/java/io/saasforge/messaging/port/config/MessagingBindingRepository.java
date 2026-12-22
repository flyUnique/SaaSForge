package io.saasforge.messaging.port.config;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.config.MessagingBinding;
import io.saasforge.messaging.core.config.MessagingBindingRevision;
import io.saasforge.messaging.core.config.MessagingConfigurationQuery;
import io.saasforge.messaging.core.config.MessagingPage;
import java.util.Optional;

public interface MessagingBindingRepository {
    Optional<MessagingBinding> find(MetadataOwner owner, Long id);
    Optional<MessagingBinding> lock(MetadataOwner owner, Long id);
    Optional<MessagingBinding> findByCode(MetadataOwner owner, String code);
    /** Configured identity, including a disabled default; callers separately check availability. */
    Optional<MessagingBinding> findDefault(MetadataOwner owner, String channelCode);
    void lockDefaultChannel(MetadataOwner owner, String channelCode);
    void insert(MessagingBinding binding);
    boolean update(MessagingBinding binding, long expectedVersion);
    void insertRevision(MessagingBindingRevision revision);
    Optional<MessagingBindingRevision> findRevision(MetadataOwner owner, Long revisionId);
    MessagingPage<MessagingBindingRevision> revisions(MetadataOwner owner, Long bindingId, int pageNo, int pageSize);
    MessagingPage<MessagingBinding> page(MetadataOwner owner, MessagingConfigurationQuery query);
    boolean hasActiveReferences(MetadataOwner owner, Long bindingId);
    boolean wasActivated(MetadataOwner owner, Long bindingId, Long revisionId);
}

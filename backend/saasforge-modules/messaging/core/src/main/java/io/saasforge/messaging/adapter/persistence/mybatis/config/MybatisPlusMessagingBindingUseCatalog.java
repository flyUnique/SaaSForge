package io.saasforge.messaging.adapter.persistence.mybatis.config;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.config.MessagingPage;
import io.saasforge.messaging.core.config.service.MessagingConfigurationAccess;
import io.saasforge.messaging.port.config.MessagingBindingUseCatalog;
import io.saasforge.messaging.port.config.MessagingBindingRepository;
import io.saasforge.security.SecurityContext;
import java.util.Objects;
import java.util.Optional;

public final class MybatisPlusMessagingBindingUseCatalog implements MessagingBindingUseCatalog {
    private final MessagingBindingUseMapper mapper;
    private final MessagingBindingRepository bindings;
    public MybatisPlusMessagingBindingUseCatalog(MessagingBindingUseMapper mapper, MessagingBindingRepository bindings) {
        this.mapper = Objects.requireNonNull(mapper); this.bindings = Objects.requireNonNull(bindings);
    }
    @Override public MessagingPage<Target> page(SecurityContext context, String channel, String keyword, int pageNo, int pageSize) {
        MessagingConfigurationAccess.require(context, MetadataOwner.app(context.appId()), "binding", "use");
        if (pageNo < 1 || pageSize < 1 || pageSize > 100) throw new IllegalArgumentException("invalid page");
        return new MessagingPage<>(mapper.page(context.appId(), channel, keyword, (long) (pageNo - 1) * pageSize, pageSize),
                mapper.count(context.appId(), channel, keyword), pageNo, pageSize);
    }
    @Override public Optional<Target> find(SecurityContext context, String channel, String code) {
        MessagingConfigurationAccess.require(context, MetadataOwner.app(context.appId()), "binding", "use");
        return Optional.ofNullable(mapper.find(context.appId(), channel, code));
    }
    @Override public Optional<Target> defaultTarget(Long appId, String channel) {
        MetadataOwner.app(appId);
        return Optional.ofNullable(mapper.defaultTarget(appId, channel));
    }
    @Override public DefaultSelection defaultSelection(Long appId, String channel) {
        var root = bindings.findDefault(MetadataOwner.app(appId), channel);
        if (root.isEmpty()) return new DefaultSelection(DefaultState.UNCONFIGURED, null, null);
        var configured = root.orElseThrow();
        var usable = mapper.find(appId, channel, configured.code());
        return new DefaultSelection(usable == null ? DefaultState.UNAVAILABLE : DefaultState.AVAILABLE, configured.code(), usable);
    }
    @Override public DefaultSelection lockDefaultSelection(Long appId, String channel) {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()
                || org.springframework.transaction.support.TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("default target admission requires its owning write transaction");
        }
        bindings.lockDefaultChannel(MetadataOwner.app(appId), channel);
        return defaultSelection(appId, channel);
    }
}

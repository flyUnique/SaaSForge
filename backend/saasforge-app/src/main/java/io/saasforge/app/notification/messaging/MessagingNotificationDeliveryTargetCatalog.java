package io.saasforge.app.notification.messaging;

import io.saasforge.error.ErrorType;
import io.saasforge.messaging.core.MessagePublishCommand;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.MessageTargetSelector;
import io.saasforge.messaging.core.MessagingTargetResolver;
import io.saasforge.messaging.port.config.MessagingBindingUseCatalog;
import io.saasforge.messaging.port.config.MessagingBindingUseCatalog.DefaultState;
import io.saasforge.notification.application.NotificationException;
import io.saasforge.notification.domain.NotificationMqTargetCode;
import io.saasforge.notification.port.NotificationDeliveryTargetCatalog;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class MessagingNotificationDeliveryTargetCatalog implements NotificationDeliveryTargetCatalog {
    private final MessagingBindingUseCatalog catalog;
    private final MessagingTargetResolver targets;
    public MessagingNotificationDeliveryTargetCatalog(MessagingBindingUseCatalog catalog, MessagingTargetResolver targets) {
        this.catalog = Objects.requireNonNull(catalog); this.targets = Objects.requireNonNull(targets);
    }
    @Override public Options options(SecurityContext context, String keyword, int pageNo, int pageSize) {
        return options(context, keyword, pageNo, pageSize, null);
    }
    @Override public Options options(SecurityContext context, String keyword, int pageNo, int pageSize, String selectedCode) {
        requireManage(context);
        selectedCode = NotificationMqTargetCode.optional(selectedCode);
        if (pageNo < 1 || pageSize < 1 || pageSize > 100) throw new IllegalArgumentException("invalid page");
        var defaults = Objects.requireNonNull(catalog.defaultSelection(context.appId(), "async-job"), "default lookup unavailable");
        String mode = selectedCode != null || defaults.state() != DefaultState.UNCONFIGURED ? "MQ" : "THREAD";
        boolean canSelect = context.hasPermission("messaging:binding:use");
        var defaultTarget = defaults.target() == null ? null : target(defaults.target());
        if (!canSelect) return new Options(mode, false, defaults.state() == DefaultState.AVAILABLE, defaults.state().name(), defaultTarget,
                List.of(), 0, pageNo, pageSize, null);
        var page = catalog.page(context, "async-job", keyword, pageNo, pageSize);
        return new Options(mode, true, defaults.state() == DefaultState.AVAILABLE, defaults.state().name(), defaultTarget,
                page.items().stream().map(MessagingNotificationDeliveryTargetCatalog::target).toList(), page.total(), pageNo, pageSize,
                selectedCode == null ? null : catalog.find(context, "async-job", selectedCode).map(MessagingNotificationDeliveryTargetCatalog::target).orElse(null));
    }
    @Override public void requireSelection(SecurityContext context, String code) { requireSelection(context, code, false); }
    @Override public void lockSelection(SecurityContext context, String code) { requireSelection(context, code, true); }
    private void requireSelection(SecurityContext context, String code, boolean lock) {
        Objects.requireNonNull(context, "trusted notification context required");
        code = NotificationMqTargetCode.optional(code);
        if (code == null) {
            var defaults = lock ? catalog.lockDefaultSelection(context.appId(), "async-job") : catalog.defaultSelection(context.appId(), "async-job");
            if (Objects.requireNonNull(defaults, "default lookup unavailable").state() == DefaultState.UNAVAILABLE) {
                throw new NotificationException(ErrorType.BUSINESS, "NOTIFICATION_MQ_DEFAULT_UNAVAILABLE", "应用默认 MQ 目标不可用，请恢复、改选或明确取消默认。");
            }
            return;
        }
        requireManage(context);
        var selector = MessageTargetSelector.named(code, context);
        var command = new MessagePublishCommand(ExecutionScope.APP, "async-job", "notification:configuration", context.tenantId(), context.appId(), context.traceId(), Map.of(), "{}", selector);
        if (lock && (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()
                || org.springframework.transaction.support.TransactionSynchronizationManager.isCurrentTransactionReadOnly())) {
            throw new IllegalStateException("notification publication target requires its owning write transaction");
        }
        var target = lock ? targets.resolve(command, selector) : targets.inspectNamed(command, code, context);
        if (target.channel().publishMode() != MessagePublishMode.RELIABLE_OUTBOX) throw new IllegalArgumentException("NOTIFICATION_MQ_RELIABLE_TARGET_REQUIRED");
    }
    private static Target target(MessagingBindingUseCatalog.Target value) { return new Target(value.code(), value.name(), value.brokerType(), value.destinationLabel()); }
    private static void requireManage(SecurityContext context) {
        if (context == null || context.actor().actorType() != PrincipalType.SYS_USER || context.authMethod() != AuthenticationMethod.BEARER
                || !context.hasPermission("notification:message:manage")) throw new IllegalArgumentException("NOTIFICATION_TARGET_FORBIDDEN");
    }
}

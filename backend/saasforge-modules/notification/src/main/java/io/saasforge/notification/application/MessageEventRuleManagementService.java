package io.saasforge.notification.application;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadatarelease.core.publication.MetadataPublicationHead;
import io.saasforge.notification.domain.MessageEventRule;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.Objects;

/** Captures editable content and its CAS token within the same application transaction. */
@Transactional
public class MessageEventRuleManagementService {
    private final NotificationApplicationService notifications;
    private final MessageEventRulePublicationCoordinator publications;
    public record View(MessageEventRule rule, MetadataPublicationHead publication) {
        public View {
            Objects.requireNonNull(rule, "rule");
            Objects.requireNonNull(publication, "publication");
        }
    }
    public record Page(List<View> items, long total) {
        public Page { items = List.copyOf(items); }
    }
    public MessageEventRuleManagementService(NotificationApplicationService notifications, MessageEventRulePublicationCoordinator publications) {
        this.notifications = notifications;
        this.publications = publications;
    }
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page list(ListMessageEventRulesQuery query) {
        var page = notifications.listEventRules(query);
        var heads = publications.heads(query.context(), page.items());
        return new Page(page.items().stream().map(rule -> new View(rule, heads.get(rule.id()))).toList(), page.total());
    }
    public View create(CreateMessageEventRuleCommand command) {
        return view(command.context(), notifications.createEventRule(command));
    }
    public View update(UpdateMessageEventRuleCommand command) {
        return view(command.context(), notifications.updateEventRule(command));
    }
    public View enable(EnableMessageEventRuleCommand command) {
        return view(command.context(), notifications.enableEventRule(command));
    }
    public View disable(DisableMessageEventRuleCommand command) {
        return view(command.context(), notifications.disableEventRule(command));
    }
    public View publish(SecurityContext context, MetadataScope ownerScope, Long ruleId, Long revisionId, String expectedContentRevision) {
        return view(context, notifications.publishEventRule(context, ruleId, io.saasforge.notification.application.NotificationMetadataOwners.owner(ownerScope, context).tenantId(), revisionId, expectedContentRevision));
    }
    private View view(SecurityContext context, MessageEventRule rule) {
        return new View(rule, publications.head(context, rule));
    }
}

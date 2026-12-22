package io.saasforge.notification.port;

import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.publication.MetadataInstallationSelection;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationHead;
import io.saasforge.notification.domain.MessageEventRule;
import io.saasforge.notification.domain.MessageEventRuleStatus;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageTemplatePublicationState.Projection;
import java.time.Instant;
import java.util.Optional;

/** Notification-owned exact code locks and immutable runtime status facts; content history remains shared. */
public interface MessageInstallationRepository {
    void lockRuleCode(NativeMetadataOwner owner, String ruleCode);
    void recordRuleSelection(MetadataInstallationSelection selection, MessageEventRule before, MessageEventRule after);
    Optional<RuleRestoration> ruleRestoration(NativeMetadataOwner owner, Long ruleId, MetadataPublicationHead current,
            NativeInstallationReference preparation);

    void lockTemplateCode(NativeMetadataOwner owner, String templateCode);
    void recordTemplatePublication(TemplatePublication fact, MessageTemplate published);
    Optional<TemplatePublication> templatePublication(NativeMetadataOwner owner, String code, Long publishedId, NativeInstallationReference preparation);

    record TemplatePublication(NativeMetadataOwner owner, NativeInstallationReference preparation, Long publishedId,
            String beforeStateDigest, Projection previousSelection, Long actorId, Long entryAppId, Long entryTenantId, Instant at) {
        public TemplatePublication {
            if (owner == null || preparation == null || publishedId == null || publishedId <= 0 || beforeStateDigest == null
                    || !beforeStateDigest.matches("[0-9a-f]{64}") || previousSelection == null || actorId == null || actorId <= 0
                    || !java.util.Objects.equals(owner.appId(), entryAppId) || entryTenantId == null || entryTenantId <= 0 || at == null)
                throw new IllegalArgumentException("Invalid native template installation fact");
        }
    }

    record RuleRestoration(boolean rootExisted, MessageEventRuleStatus previousStatus, Long previousRevisionId, Long authoredDraftRevisionId) {
        public RuleRestoration {
            if (rootExisted != (previousStatus != null) || previousRevisionId != null && previousRevisionId <= 0
                    || authoredDraftRevisionId != null && authoredDraftRevisionId <= 0
                    || !rootExisted && (previousRevisionId != null || authoredDraftRevisionId != null))
                throw new IllegalArgumentException("Invalid previous rule selection");
        }
    }
}

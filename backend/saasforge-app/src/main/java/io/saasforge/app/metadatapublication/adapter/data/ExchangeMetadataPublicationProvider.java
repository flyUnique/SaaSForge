package io.saasforge.app.metadatapublication.adapter.data;

import io.saasforge.dataexchange.application.common.ExchangeApprovalService;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.port.MetadataVersionProvider;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Action;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Capability;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationProvider;
import io.saasforge.security.SecurityContext;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/** Online submission and review are separate native transitions, including native privileged-review policy. */
public final class ExchangeMetadataPublicationProvider implements MetadataPublicationProvider {
    private final ExchangeResourceType type;
    private final MetadataVersionProvider history;
    private final ExchangeApprovalService approvals;
    private final MetadataSnapshotCodec codec = new MetadataSnapshotCodec(MetadataSnapshotCodec.MAXIMUM_PROJECTION_BYTES);

    public ExchangeMetadataPublicationProvider(ExchangeResourceType type, MetadataVersionProvider history,
                                                ExchangeApprovalService approvals) {
        this.type = Objects.requireNonNull(type, "type");
        this.history = Objects.requireNonNull(history, "history");
        this.approvals = Objects.requireNonNull(approvals, "approvals");
    }

    @Override public String resourceType() { return "EXCHANGE_" + type.name(); }

    @Override
    public List<Capability> actions(SecurityContext context, MetadataRevision revision) {
        DataPublicationSupport.requireIdentity(context, revision, resourceType(), Set.of(MetadataScope.APP, MetadataScope.TENANT));
        String sharedReason = null;
        if (revision.identity().scope() == MetadataScope.APP && !context.isSuperAdmin()) {
            sharedReason = "App 共享数据交换配置仅允许超级管理员维护";
        }
        if (revision.snapshot() == null || !"ONLINE".equals(codec.jsonValue(revision.snapshot().canonicalJson()).path("source").asText())) {
            sharedReason = "代码注册版本由代码发布流程维护";
        }
        String prefix = "data-exchange:" + type.name().toLowerCase(Locale.ROOT).replace('_', '-') + ":";
        return List.of(capability(context, revision, Action.SUBMIT, "提交审核", prefix + "submit", "DRAFT", sharedReason),
                capability(context, revision, Action.APPROVE, "审批发布", prefix + "approve", "PENDING_REVIEW", sharedReason));
    }

    private static Capability capability(SecurityContext context, MetadataRevision revision, Action action,
                                         String label, String permission, String lifecycle, String sharedReason) {
        String reason = sharedReason;
        if (reason == null && !context.hasPermission(permission)) reason = "缺少" + label + "权限";
        if (reason == null && !lifecycle.equals(revision.lifecycle())) {
            reason = action == Action.SUBMIT ? "只有草稿版本可以提交审核" : "只有待审核版本可以审批发布，审批人须满足原生审核规则";
        }
        return new Capability(action, label, reason == null, reason);
    }

    @Override
    public Long execute(SecurityContext context, MetadataRevision expected, Action action, String reason) {
        DataPublicationSupport.requireAction(actions(context, expected), action);
        var current = DataPublicationSupport.refresh(history, context, expected);
        DataPublicationSupport.requireAction(actions(context, current), action);
        String digest = DataPublicationSupport.exchangeDigest(current);
        return (action == Action.SUBMIT
                ? approvals.submitExact(context, type, current.id(), digest)
                : approvals.approveExact(context, type, current.id(), digest)).versionId();
    }
}

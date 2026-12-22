package io.saasforge.app.metadatapublication.adapter.data;

import io.saasforge.bi.application.chart.BiChartApplicationService;
import io.saasforge.bi.application.common.BiAccessPolicy;
import io.saasforge.bi.application.common.BiPermissionCodes;
import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.dashboard.BiDashboardApplicationService;
import io.saasforge.bi.application.dataset.BiDatasetApplicationService;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDashboardRepository;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.semantic.BiSemanticApplicationService;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.port.MetadataVersionProvider;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Action;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Capability;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationProvider;
import io.saasforge.security.SecurityContext;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;

/** Calls native BI publication with the exact draft CAS and its independently read parent CAS. */
public final class BiMetadataPublicationProvider implements MetadataPublicationProvider {
    private final String type;
    private final String permission;
    private final MetadataVersionProvider history;
    private final BiFunction<SecurityContext, MetadataRevision, Long> publisher;
    private final BiAccessPolicy access = new BiAccessPolicy();

    private BiMetadataPublicationProvider(String type, String permission, MetadataVersionProvider history,
                                          BiFunction<SecurityContext, MetadataRevision, Long> publisher) {
        this.type = type;
        this.permission = permission;
        this.history = Objects.requireNonNull(history, "history");
        this.publisher = Objects.requireNonNull(publisher, "publisher");
    }

    public static BiMetadataPublicationProvider dataset(MetadataVersionProvider history,
            BiDatasetApplicationService service, BiDatasetRepository repository) {
        return new BiMetadataPublicationProvider("BI_DATASET", BiPermissionCodes.DATASET_PUBLISH, history, (context, revision) -> {
            var parent = repository.find(context.appId(), DataPublicationSupport.resourceId(revision))
                    .orElseThrow(DataPublicationSupport::changed);
            return service.publish(context, revision.id(), DataPublicationSupport.rowVersion(revision), parent.versionNo()).versionId();
        });
    }

    public static BiMetadataPublicationProvider dimension(MetadataVersionProvider history,
            BiSemanticApplicationService service, BiSemanticRepository repository) {
        return new BiMetadataPublicationProvider("BI_DIMENSION", BiPermissionCodes.SEMANTIC_PUBLISH, history, (context, revision) -> {
            var parent = repository.findDimension(context.appId(), DataPublicationSupport.resourceId(revision))
                    .orElseThrow(DataPublicationSupport::changed);
            return service.publishDimension(context, revision.id(), DataPublicationSupport.rowVersion(revision), parent.versionNo()).versionId();
        });
    }

    public static BiMetadataPublicationProvider metric(MetadataVersionProvider history,
            BiSemanticApplicationService service, BiSemanticRepository repository) {
        return new BiMetadataPublicationProvider("BI_METRIC", BiPermissionCodes.SEMANTIC_PUBLISH, history, (context, revision) -> {
            var parent = repository.findMetric(context.appId(), DataPublicationSupport.resourceId(revision))
                    .orElseThrow(DataPublicationSupport::changed);
            return service.publishMetric(context, revision.id(), DataPublicationSupport.rowVersion(revision), parent.versionNo()).versionId();
        });
    }

    public static BiMetadataPublicationProvider chart(MetadataVersionProvider history,
            BiChartApplicationService service, BiChartRepository repository) {
        return new BiMetadataPublicationProvider("BI_CHART", BiPermissionCodes.CHART_PUBLISH, history, (context, revision) -> {
            var parent = repository.find(context.appId(), DataPublicationSupport.resourceId(revision))
                    .orElseThrow(DataPublicationSupport::changed);
            return service.publish(context, new BiChartApplicationService.PublishCommand(revision.id(),
                    DataPublicationSupport.rowVersion(revision), parent.versionNo())).versionId();
        });
    }

    public static BiMetadataPublicationProvider dashboard(MetadataVersionProvider history,
            BiDashboardApplicationService service, BiDashboardRepository repository) {
        return new BiMetadataPublicationProvider("BI_DASHBOARD", BiPermissionCodes.DASHBOARD_PUBLISH, history, (context, revision) -> {
            var parent = repository.find(context.appId(), DataPublicationSupport.resourceId(revision))
                    .orElseThrow(DataPublicationSupport::changed);
            return service.publish(context, new BiDashboardApplicationService.PublishCommand(revision.id(),
                    DataPublicationSupport.rowVersion(revision), parent.versionNo())).versionId();
        });
    }

    @Override public String resourceType() { return type; }

    @Override
    public List<Capability> actions(SecurityContext context, MetadataRevision revision) {
        DataPublicationSupport.requireIdentity(context, revision, type, Set.of(MetadataScope.APP));
        String reason = null;
        try {
            access.requireControlPlane(context, permission);
            if ("BI_DASHBOARD".equals(type)) {
                access.requireControlPlane(context, BiPermissionCodes.DASHBOARD_READ);
                if (!"ADMIN".equals(context.tenantContext().tenantType())) reason = "看板发布需要管理租户上下文";
            }
        } catch (BiRuntimeException denied) {
            reason = "缺少该资源的发布权限";
        }
        if (reason == null && !"DRAFT".equals(revision.lifecycle())) reason = "只有草稿版本可以发布";
        return List.of(new Capability(Action.PUBLISH, "发布", reason == null, reason));
    }

    @Override
    public Long execute(SecurityContext context, MetadataRevision expected, Action action, String reason) {
        DataPublicationSupport.requireAction(actions(context, expected), action);
        var current = DataPublicationSupport.refresh(history, context, expected);
        DataPublicationSupport.requireAction(actions(context, current), action);
        return publisher.apply(context, current);
    }
}

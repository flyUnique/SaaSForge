package io.saasforge.app.metadatapublication.adapter.data;

import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.port.MetadataVersionProvider;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Action;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Capability;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationProvider;
import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.common.ReportingPermissionCodes;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.definition.ReportDefinitionApplicationService;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.security.SecurityContext;

import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class ReportMetadataPublicationProvider implements MetadataPublicationProvider {
    private final MetadataVersionProvider history;
    private final ReportDefinitionApplicationService service;
    private final ReportDefinitionRepository definitions;
    private final ReportAccessPolicy access = new ReportAccessPolicy();

    public ReportMetadataPublicationProvider(MetadataVersionProvider history,
            ReportDefinitionApplicationService service, ReportDefinitionRepository definitions) {
        this.history = Objects.requireNonNull(history, "history");
        this.service = Objects.requireNonNull(service, "service");
        this.definitions = Objects.requireNonNull(definitions, "definitions");
    }

    @Override public String resourceType() { return "REPORT"; }

    @Override
    public List<Capability> actions(SecurityContext context, MetadataRevision revision) {
        DataPublicationSupport.requireIdentity(context, revision, resourceType(), Set.of(MetadataScope.APP));
        String reason = null;
        try {
            access.requireDefinitionManagement(context, ReportingPermissionCodes.DEFINITION_PUBLISH);
        } catch (ReportingRuntimeException denied) {
            reason = "缺少报表发布权限";
        }
        if (reason == null && !"DRAFT".equals(revision.lifecycle())) reason = "只有当前草稿可以发布，请先在报表设计器完成校验";
        return List.of(new Capability(Action.PUBLISH, "发布", reason == null, reason));
    }

    @Override
    public Long execute(SecurityContext context, MetadataRevision expected, Action action, String reason) {
        DataPublicationSupport.requireAction(actions(context, expected), action);
        var current = DataPublicationSupport.refresh(history, context, expected);
        DataPublicationSupport.requireAction(actions(context, current), action);
        var definition = definitions.findByCode(context.appId(), expected.identity().resourceKey())
                .orElseThrow(DataPublicationSupport::changed);
        return service.publishExact(context, definition.id(), current.id(), DataPublicationSupport.rowVersion(current)).id();
    }
}

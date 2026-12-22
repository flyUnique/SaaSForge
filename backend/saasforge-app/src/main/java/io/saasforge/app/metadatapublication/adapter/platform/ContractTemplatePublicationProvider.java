package io.saasforge.app.metadatapublication.adapter.platform;

import io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport;
import io.saasforge.contract.application.ContractTemplateApplicationService;
import io.saasforge.contract.application.command.ContractTemplateVersionActionCommand;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Action;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Capability;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationProvider;
import io.saasforge.security.SecurityContext;
import java.util.List;
import java.util.Set;

public final class ContractTemplatePublicationProvider implements MetadataPublicationProvider {
    private final ContractTemplateApplicationService service;
    public ContractTemplatePublicationProvider(ContractTemplateApplicationService service) { this.service = service; }
    @Override public String resourceType() { return "CONTRACT_TEMPLATE"; }
    @Override public List<Capability> actions(SecurityContext context, MetadataRevision revision) {
        PlatformPublicationSupport.identity(context, revision, resourceType(), Set.of(MetadataScope.APP));
        boolean permitted = PlatformPublicationSupport.permission(context, "contract:template:manage");
        return List.of(PlatformPublicationSupport.capability(Action.PUBLISH, "发布", permitted, "VALIDATED".equals(revision.lifecycle()), "请先在合同模板中完成预览与校验"),
                PlatformPublicationSupport.capability(Action.ACTIVATE, "恢复生效", permitted, "RETIRED".equals(revision.lifecycle()), "仅已退役的历史版本可恢复生效"));
    }
    @Override public Long execute(SecurityContext context, MetadataRevision expected, Action action, String reason) {
        PlatformPublicationSupport.requireAction(actions(context, expected), action);
        var command = new ContractTemplateVersionActionCommand(expected.id(), PlatformPublicationSupport.rowVersion(expected), reason);
        var templateId = NativeMetadataProviderSupport.resourceId(expected.identity());
        return action == Action.ACTIVATE ? service.restoreHistoricalVersion(context, templateId, command).id()
                : service.publish(context, templateId, command).id();
    }
}

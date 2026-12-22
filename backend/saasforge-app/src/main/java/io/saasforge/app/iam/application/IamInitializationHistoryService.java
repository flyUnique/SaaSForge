package io.saasforge.app.iam.application;

import io.saasforge.app.metadatachange.adapter.iam.IamInitializationTemplateMetadataVersionProvider;
import io.saasforge.iam.application.IamInitializationTargetAccess;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRepository;
import io.saasforge.metadatachange.core.MetadataComparison;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataRevisionDetail;
import io.saasforge.metadatachange.core.MetadataRevisionPage;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import static io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport.notFound;

@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class IamInitializationHistoryService {
    private final IamTenantAppInitializationRepository repository;
    private final IamInitializationTemplateMetadataVersionProvider provider;
    private final MetadataSnapshotCodec codec;
    public IamInitializationHistoryService(IamTenantAppInitializationRepository repository,
            IamInitializationTemplateMetadataVersionProvider provider, MetadataSnapshotCodec codec) {
        this.repository = repository; this.provider = provider;
        this.codec = codec.withMaximumBytes(provider.maximumSnapshotBytes());
    }
    public MetadataRevisionPage list(SecurityContext context, Long templateId, int pageNo, int pageSize) {
        var identity = identity(context, templateId);
        var page = provider.listForTargetApp(context, identity, pageNo, pageSize);
        var head = pageNo == 1 ? page : provider.listForTargetApp(context, identity, 1, 1);
        return new MetadataRevisionPage(page.items(), page.total(), head.items().isEmpty() ? null : head.items().getFirst().id());
    }
    public MetadataRevisionDetail get(SecurityContext context, Long templateId, Long revisionId) {
        var identity = identity(context, templateId);
        var revision = provider.getForTargetApp(context, identity, revisionId);
        var head = provider.listForTargetApp(context, identity, 1, 1);
        return new MetadataRevisionDetail(revision, head.items().isEmpty() ? null : head.items().getFirst().id());
    }
    public MetadataComparison compare(SecurityContext context, Long templateId, Long leftId, Long rightId) {
        var identity = identity(context, templateId);
        var left = provider.getForTargetApp(context, identity, leftId);
        var right = provider.getForTargetApp(context, identity, rightId);
        return new MetadataComparison(leftId, rightId, left.snapshot().schemaVersion() == right.snapshot().schemaVersion(),
                codec.differences(left.snapshot().canonicalJson(), right.snapshot().canonicalJson()));
    }
    private MetadataIdentity identity(SecurityContext context, Long templateId) {
        var parent = repository.findTemplateById(templateId).orElseThrow(() -> notFound());
        IamInitializationTargetAccess.require(context, parent.appId(), "read");
        return new MetadataIdentity(MetadataScope.APP, parent.appId(), provider.resourceType(), parent.templateId().toString());
    }
}

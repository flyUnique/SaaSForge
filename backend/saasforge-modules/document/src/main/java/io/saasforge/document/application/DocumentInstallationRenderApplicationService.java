package io.saasforge.document.application;

import io.saasforge.document.application.DocumentTemplateInstallationService.Prepared;
import io.saasforge.document.domain.DocumentTemplateContent;
import io.saasforge.document.domain.DocumentTemplateMappingStatus;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.document.port.DocumentInstallationSourcePort;
import io.saasforge.document.port.DocumentTemplateInstallationRepository;
import io.saasforge.security.SecurityContext;
import java.util.Map;
import java.util.Objects;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Explicit prepared-document rendering. It never publishes candidates or broadens runtime queries. */
public final class DocumentInstallationRenderApplicationService {
    private final DocumentTemplateInstallationService installations;
    private final DocumentTemplateInstallationRepository revisions;
    private final DocumentInstallationSourcePort sources;
    private final DocumentRenderApplicationService renderer;
    public DocumentInstallationRenderApplicationService(DocumentTemplateInstallationService installations, DocumentTemplateInstallationRepository revisions,
            DocumentInstallationSourcePort sources, DocumentRenderApplicationService renderer) {
        this.installations = Objects.requireNonNull(installations); this.revisions = Objects.requireNonNull(revisions);
        this.sources = Objects.requireNonNull(sources); this.renderer = Objects.requireNonNull(renderer);
    }
    public GeneratedDocument render(SecurityContext original, Prepared prepared, Long mappingId, Map<String, Object> businessData, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Prepared document rendering requires no transaction");
        var content = installations.preparedContent(original, prepared);
        var revision = revisions.revision(prepared.owner().appId(), prepared.templateId(), prepared.revisionId()).orElseThrow(DocumentInstallationRenderApplicationService::invalid);
        var bytes = fence.probe(() -> sources.load(original, prepared.owner(), revision, content));
        var rendered = fence.probe(() -> renderContent(content, mappingId, businessData, bytes));
        if (!content.equals(installations.preparedContent(original, prepared))) throw invalid();
        return rendered;
    }
    public GeneratedDocument renderPublished(SecurityContext original, NativeMetadataOwner owner, Long templateId, Long revisionId,
            Long mappingId, Map<String, Object> businessData, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Published document rendering requires no transaction");
        var source = installations.describePublicationById(original, owner, templateId, revisionId);
        var bytes = fence.probe(() -> sources.load(original, owner, source.revision(), source.content()));
        var rendered = fence.probe(() -> renderContent(source.content(), mappingId, businessData, bytes));
        if (!source.equals(installations.describePublicationById(original, owner, templateId, revisionId))) throw invalid();
        return rendered;
    }
    private GeneratedDocument renderContent(DocumentTemplateContent content, Long mappingId, Map<String, Object> businessData, byte[] bytes) {
        if (mappingId == null || mappingId <= 0) throw invalid();
        var mapping = content.mappings().stream().filter(value -> value.id().equals(mappingId) && value.status() == DocumentTemplateMappingStatus.ACTIVE)
                .findFirst().orElseThrow(DocumentInstallationRenderApplicationService::invalid);
        return renderer.renderResolvedWithSource(content.template(), mapping, businessData, bytes);
    }
    private static IllegalStateException invalid() { return new IllegalStateException("DOCUMENT_PREPARED_RENDER_UNAVAILABLE"); }
}

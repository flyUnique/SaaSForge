package io.saasforge.contract.adapter.document;

import io.saasforge.contract.port.ContractDocumentRenderPort;
import io.saasforge.contract.port.FormalContractSourceProof;
import io.saasforge.document.application.DocumentTemplateFiles;
import io.saasforge.document.domain.DocumentTemplateFileLimits;
import io.saasforge.document.domain.DocumentTemplateSourceType;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.file.application.ReadOwnedInternalFileCommand;
import io.saasforge.document.application.DocumentPublishedContentReader;
import io.saasforge.document.application.DocumentRenderApplicationService;
import io.saasforge.document.domain.DocumentTemplateContent;
import io.saasforge.document.application.GeneratedDocument;
import io.saasforge.document.domain.DocumentTemplateMappingView;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.domain.DocumentTemplateMappingStatus;

import java.util.Objects;
import java.util.Set;

public final class DocumentModuleContractRenderPort implements ContractDocumentRenderPort {

    private final DocumentPublishedContentReader published;
    private final DocumentRenderApplicationService renderService;
    private final FileApplicationService files;

    public DocumentModuleContractRenderPort(
            DocumentPublishedContentReader published,
            DocumentRenderApplicationService renderService
    ) {
        this(published, renderService, null);
    }

    public DocumentModuleContractRenderPort(DocumentPublishedContentReader published,
            DocumentRenderApplicationService renderService, FileApplicationService files) {
        this.published = Objects.requireNonNull(published, "published");
        this.renderService = Objects.requireNonNull(renderService, "renderService");
        this.files = files;
    }

    @Override
    public void validateReference(Long appId, Long documentTemplateId, Long documentRevisionId, Long documentMappingId) {
        DocumentTemplateContent content = exact(appId, documentTemplateId, documentRevisionId);
        if (content.template().status() != DocumentTemplateStatus.ACTIVE) {
            throw new IllegalArgumentException("pinned document template is not active");
        }
        if (mapping(content, documentMappingId).status() != DocumentTemplateMappingStatus.ACTIVE) {
            throw new IllegalArgumentException("pinned document mapping is not active");
        }
    }

    @Override
    public RenderedContractDocument render(ContractRenderRequest request) {
        Objects.requireNonNull(request, "request");
        DocumentTemplateContent content = exact(request.appId(), request.documentTemplateId(), request.documentRevisionId());
        var template = content.template();
        var mapping = mapping(content, request.documentMappingId());
        GeneratedDocument generated;
        if (request.formalOwner() != null && files != null && files.usesScopedStorageDispatch()
                && template.source().type() == DocumentTemplateSourceType.FILE_ASSET) {
            var proof = new FormalContractSourceProof(request.formalOwner(), request.documentRevisionId(),
                    mapping.id(), template);
            generated = renderService.renderResolvedWithSource(template, mapping, request.businessData(), loadOwnedSource(proof));
        } else {
            generated = renderService.renderResolved(template, mapping, request.businessData());
        }
        return new RenderedContractDocument(generated.filename(), generated.contentType(), generated.content());
    }

    private byte[] loadOwnedSource(FormalContractSourceProof proof) {
        var owner = proof.owner();
        var template = proof.template();
        var source = template.source();
        var context = new InternalFileExecutionContext(owner.app(), proof.reference(), proof);
        var binding = new ExpectedFileBinding(DocumentTemplateFiles.BIZ_TYPE, template.id().toString(),
                DocumentTemplateFiles.BIZ_ROLE_SOURCE_FILE);
        return files.readOwnedInternalFile(new ReadOwnedInternalFileCommand(context, owner.tenantId(),
                source.fileTenantId(), source.fileCode(), binding, Set.of(template.contentType()), FormalContractSourceProof.PURPOSE),
                DocumentTemplateFileLimits.MAXIMUM_SOURCE_BYTES).bytes();
    }

    private DocumentTemplateContent exact(Long appId, Long templateId, Long revisionId) {
        DocumentTemplateContent content = published.exactPublished(appId, templateId, revisionId)
                .orElseThrow(() -> new IllegalArgumentException("pinned document revision not found"));
        if (!content.template().appId().equals(appId) || !content.template().id().equals(templateId)) {
            throw new IllegalArgumentException("pinned document revision ownership mismatch");
        }
        return content;
    }

    private DocumentTemplateMappingView mapping(DocumentTemplateContent content, Long mappingId) {
        return content.mappings().stream().filter(row -> row.id().equals(mappingId)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("document mapping not found in pinned revision"));
    }
}

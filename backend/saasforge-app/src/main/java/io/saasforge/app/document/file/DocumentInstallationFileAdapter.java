package io.saasforge.app.document.file;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatarelease.adapter.file.ReleaseAttachmentFileMutationGuard;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.document.application.DocumentTemplateContentCodec;
import io.saasforge.document.application.DocumentTemplateFiles;
import io.saasforge.document.domain.DocumentTemplateContent;
import io.saasforge.document.domain.DocumentTemplateFileLimits;
import io.saasforge.document.domain.DocumentTemplateIdentity;
import io.saasforge.document.domain.DocumentTemplateMappingStatus;
import io.saasforge.document.domain.DocumentTemplateRevision;
import io.saasforge.document.domain.DocumentTemplateSourceType;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.port.DocumentInstallationPublicationFiles;
import io.saasforge.document.port.DocumentInstallationValidator;
import io.saasforge.document.port.DocumentTemplateInstallationRepository;
import io.saasforge.document.port.DocumentTemplateRenderer;
import io.saasforge.document.port.DocumentTemplateRevisionRepository;
import io.saasforge.document.port.DocumentTemplateVariableExtractor;
import io.saasforge.file.application.BindOwnedMetadataFileCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.application.FileAccessMetadata;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.ReadOwnedFileContentCommand;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.model.AttachmentTransfer;
import io.saasforge.metadatarelease.core.model.TargetFileReference;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.ReleaseAttachmentRepository;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Genuine native revision/material/file relationships; no source storage locations or cloned caller context. */
public final class DocumentInstallationFileAdapter implements DocumentInstallationValidator, DocumentInstallationPublicationFiles,
        io.saasforge.document.port.DocumentInstallationSourcePort {
    public static final String SOURCE_LOGICAL_KEY = "source-file";
    public static final String SOURCE_PURPOSE = "DOCUMENT_TEMPLATE_SOURCE_FILE";
    private record MaterialFile(TargetFileReference file, AttachmentTransfer transfer) { }
    private final DocumentTemplateInstallationRepository nativeRows;
    private final DocumentTemplateRevisionRepository publications;
    private final InstallationMaterialRepository materials;
    private final ReleaseAttachmentRepository transfers;
    private final FileApplicationService files;
    private final MetadataOwnerAuthorizationPort owners;
    private final DocumentTemplateContentCodec codec;
    private final NativeInstallationJournal journal;
    private final Supplier<List<DocumentTemplateRenderer>> renderers;
    private final Supplier<List<DocumentTemplateVariableExtractor>> extractors;
    private final ObjectMapper json = JsonContractSupport.strictCopy(new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build());

    public DocumentInstallationFileAdapter(DocumentTemplateInstallationRepository nativeRows, DocumentTemplateRevisionRepository publications,
            InstallationMaterialRepository materials, ReleaseAttachmentRepository transfers, FileApplicationService files, MetadataOwnerAuthorizationPort owners,
            DocumentTemplateContentCodec codec, NativeInstallationJournal journal, Supplier<List<DocumentTemplateRenderer>> renderers,
            Supplier<List<DocumentTemplateVariableExtractor>> extractors) {
        this.nativeRows=Objects.requireNonNull(nativeRows);this.publications=Objects.requireNonNull(publications);this.materials=Objects.requireNonNull(materials);
        this.transfers=Objects.requireNonNull(transfers);this.files=Objects.requireNonNull(files);this.owners=Objects.requireNonNull(owners);this.codec=Objects.requireNonNull(codec);
        this.journal=Objects.requireNonNull(journal);this.renderers=Objects.requireNonNull(renderers);this.extractors=Objects.requireNonNull(extractors);
    }
    @Override public Validation validate(SecurityContext original, NativeMetadataOwner owner, DocumentTemplateRevision revision, DocumentTemplateContent content,
            io.saasforge.metadata.installation.NativeExecutionFence fence) {
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Document file/render validation requires no transaction");
        requireRevision(original,owner,revision,content);
        var renderer=renderers.get().stream().filter(value -> value.templateType()==content.template().templateType()).toList();
        var extractor=extractors.get().stream().filter(value -> value.supports(content.template().templateType())).toList();
        if(renderer.size()!=1||extractor.size()!=1)throw new IllegalStateException("DOCUMENT_TARGET_RENDER_CAPABILITY_UNAVAILABLE");
        byte[] bytes=fence.probe(() -> load(original,owner,revision,content));
        var variables=fence.probe(() -> Set.copyOf(extractor.getFirst().extract(bytes)));
        for(var mapping:content.mappings())if(mapping.status()==DocumentTemplateMappingStatus.ACTIVE)
            for(var field:mapping.definition().fields())if(!variables.contains(field.targetField()))throw new IllegalStateException("DOCUMENT_MAPPING_TARGET_UNAVAILABLE");
        var rendered=fence.probe(() -> Objects.requireNonNull(renderer.getFirst().render(content.template(),bytes,Map.of())));
        if(rendered.length==0)throw new IllegalStateException("DOCUMENT_TARGET_RENDER_EMPTY");
        requireRevision(original,owner,revision,content);
        return new Validation(revision.digest(),codec.digest(bytes),codec.digest(rendered));
    }
    @Override public byte[] load(SecurityContext original, NativeMetadataOwner owner, DocumentTemplateRevision revision, DocumentTemplateContent content) {
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Document source reading requires no transaction");
        requireRevision(original,owner,revision,content);var command=sourceCommand(original,owner,revision,content);
        byte[] bytes;
        try(var stream=files.openOwnedContentForAccessBounded(command,DocumentTemplateFileLimits.MAXIMUM_SOURCE_BYTES)) {bytes=stream.readAllBytes();}
        catch(java.io.IOException failure){throw new IllegalStateException("DOCUMENT_TARGET_FILE_READ_FAILED",failure);}
        if(!codec.digest(bytes).equals(content.template().checksumSha256()))throw denied();
        requireRevision(original,owner,revision,content);return bytes;
    }
    @Override public void requireAvailable(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference reference,
            DocumentTemplateRevision revision, DocumentTemplateContent content) {
        writeTransaction();requireRevision(original,owner,revision,content);
        var command=sourceCommand(original,owner,revision,content);
        if(!isPublished(revision)) {
            var candidate=nativeRows.candidateByRevision(owner.appId(),revision.templateId(),revision.id()).orElseThrow(DocumentInstallationFileAdapter::denied);
            if(!candidate.reference().equals(reference))throw denied();
        }
        verifyMetadata(files.describeOwnedContentAccessForUpdate(command),content);
    }
    @Override public void bindPublished(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference reference,
            DocumentTemplateRevision revision, DocumentTemplateContent content) {
        writeTransaction();requireRevision(original,owner,revision,content);requirePublication(original,owner,reference,revision,content);
        var material=materialFile(original,owner,reference,revision,content);var file=material.file();var descriptor=file.descriptor();
        files.bindOwnedMetadataFile(new BindOwnedMetadataFileCommand(original,owner,reference,DocumentTemplateFiles.BIZ_TYPE,
                revision.id(),revision.templateId(),DocumentTemplateFiles.BIZ_ROLE_SOURCE_FILE,file.tenantId(),file.fileId(),file.fileCode(),
                descriptor.filename(),descriptor.contentType(),descriptor.sizeBytes(),descriptor.checksumSha256(),materialBinding(material)));
    }
    private ReadOwnedFileContentCommand sourceCommand(SecurityContext original,NativeMetadataOwner owner,DocumentTemplateRevision revision,DocumentTemplateContent content) {
        var source=content.template().source();ExpectedFileBinding binding;
        if(isPublished(revision))binding=new ExpectedFileBinding(DocumentTemplateFiles.BIZ_TYPE,revision.templateId().toString(),DocumentTemplateFiles.BIZ_ROLE_SOURCE_FILE);
        else {
            var candidate=nativeRows.candidateByRevision(owner.appId(),revision.templateId(),revision.id()).orElseThrow(DocumentInstallationFileAdapter::denied);
            binding=materialBinding(materialFile(original,owner,candidate.reference(),revision,content));
        }
        return new ReadOwnedFileContentCommand(original,source.fileTenantId(),source.fileCode(),FileAccessAction.DOWNLOAD,binding,Set.of(content.template().contentType()));
    }
    private MaterialFile materialFile(SecurityContext original,NativeMetadataOwner owner,NativeInstallationReference reference,DocumentTemplateRevision revision,DocumentTemplateContent content) {
        requireOwner(original,owner);
        var candidate=nativeRows.candidateByRevision(owner.appId(),revision.templateId(),revision.id()).orElseThrow(DocumentInstallationFileAdapter::denied);
        var identity=new DocumentTemplateIdentity(content.template().templateCode(),content.template().templateVersion());
        if(!candidate.reference().equals(reference)||!candidate.resourceCode().equals(identity.resourceCode())||!candidate.operationTenantId().equals(original.tenantId()))throw denied();
        var scope=new InstallationMaterialRepository.Scope(original.appId(),original.tenantId(),reference.installationId(),reference.planRevision());
        var material=materials.findByNativeReference(scope,reference).orElseThrow(DocumentInstallationFileAdapter::denied);
        try {
            var portable=json.readValue(material.artifact().payloadJson(),io.saasforge.document.domain.DocumentTemplatePortableContent.class);
            if(!portable.equals(io.saasforge.document.domain.DocumentTemplatePortableContent.from(content)))throw denied();
        } catch(tools.jackson.core.JacksonException invalid) {throw denied();}
        if(!material.owner().equals(owner)||!material.nativeReference().equals(reference)||!InstallationMaterialRepository.Scope.of(material).equals(scope)
                ||!material.artifact().ref().key().resourceType().equals("DOCUMENT_TEMPLATE")||!material.artifact().ref().key().resourceCode().equals(identity.resourceCode())
                ||material.files().size()!=1||!material.files().containsKey(SOURCE_LOGICAL_KEY))throw denied();
        var file=material.files().get(SOURCE_LOGICAL_KEY);var descriptor=file.descriptor();
        if(!file.sourceAppId().equals(owner.appId())||!file.tenantId().equals(content.template().source().fileTenantId())||!file.fileCode().equals(content.template().source().fileCode())
                ||!SOURCE_PURPOSE.equals(descriptor.purpose())||!SOURCE_LOGICAL_KEY.equals(descriptor.logicalKey())||!descriptor.contentType().equals(content.template().contentType())
                ||!descriptor.checksumSha256().equals(content.template().checksumSha256())||descriptor.sizeBytes()>DocumentTemplateFileLimits.MAXIMUM_SOURCE_BYTES)throw denied();
        var key=new AttachmentTransfer.Key(original.appId(),reference.installationId(),material.artifact().ref().portableDigest(),SOURCE_LOGICAL_KEY,AttachmentTransfer.Purpose.MATERIALIZED,owner);
        var transfer=transfers.find(key,TransactionSynchronizationManager.isActualTransactionActive()&&!TransactionSynchronizationManager.isCurrentTransactionReadOnly()).orElseThrow(DocumentInstallationFileAdapter::denied);
        if(!transfer.key().equals(key)||transfer.state()!=AttachmentTransfer.State.AVAILABLE||!file.equals(transfer.file())||!file.tenantId().equals(transfer.storageTenantId()))throw denied();
        return new MaterialFile(file,transfer);
    }
    private void requirePublication(SecurityContext original,NativeMetadataOwner owner,NativeInstallationReference reference,DocumentTemplateRevision revision,DocumentTemplateContent content) {
        if(!isPublished(revision))throw denied();
        var identity=new DocumentTemplateIdentity(content.template().templateCode(),content.template().templateVersion());
        var state=nativeRows.inspect(owner.appId(),identity,false);
        if(!revision.templateId().equals(state.templateId())||!revision.id().equals(state.publishedRevisionId())
                ||state.publications().stream().noneMatch(value -> value.revisionId().equals(revision.id())&&value.actorId().equals(original.actor().actorId())))throw denied();
        var fact=journal.findInstallation(new NativeInstallationJournal.Key("DOCUMENT_TEMPLATE",owner,identity.resourceCode()),reference,revision.id()).orElseThrow(DocumentInstallationFileAdapter::denied);
        var digest=codec.digest(JsonContractSupport.canonicalJson(json.valueToTree(state)));
        if(!fact.afterStateDigest().equals(digest))throw denied();
    }
    private boolean isPublished(DocumentTemplateRevision revision) {
        return publications.findPublishedRevision(revision.appId(),revision.templateId(),revision.id()).filter(revision::equals).isPresent();
    }
    private void requireRevision(SecurityContext original,NativeMetadataOwner owner,DocumentTemplateRevision revision,DocumentTemplateContent content) {
        requireOwner(original,owner);
        if(!owner.appId().equals(revision.appId())||!revision.equals(nativeRows.revision(owner.appId(),revision.templateId(),revision.id()).orElseThrow(DocumentInstallationFileAdapter::denied))
                ||!codec.digest(revision.snapshotJson()).equals(revision.digest())||!codec.decode(revision.snapshotJson()).equals(content)
                ||!revision.templateId().equals(content.template().id())||!owner.appId().equals(content.template().appId())
                ||content.template().source().type()!=DocumentTemplateSourceType.FILE_ASSET
                ||content.template().status()!=DocumentTemplateStatus.ACTIVE&&content.template().status()!=DocumentTemplateStatus.RETIRED)throw denied();
    }
    private void requireOwner(SecurityContext original,NativeMetadataOwner owner) {
        if(original==null||owner==null||!owner.scope().equals(MetadataScope.APP)||!owner.appId().equals(original.appId())||original.actor().actorType()!=PrincipalType.SYS_USER
                ||original.authMethod()!=AuthenticationMethod.BEARER||original.sessionId()==null||original.sessionId()<=0)throw denied();
        var allowed=owners.requireAllowed(original,owner,DocumentTemplateFiles.MANAGE_PERMISSION);if(allowed==null||!allowed.owner().equals(owner))throw denied();
    }
    private static ExpectedFileBinding materialBinding(MaterialFile material) {
        return new ExpectedFileBinding(ReleaseAttachmentFileMutationGuard.BIZ_TYPE,material.transfer().id().toString(),ReleaseAttachmentFileMutationGuard.ROLE);
    }
    private static void verifyMetadata(FileAccessMetadata metadata,DocumentTemplateContent content) {
        if(metadata==null||!metadata.fileCode().equals(content.template().source().fileCode())||!metadata.contentType().equals(content.template().contentType())
                ||metadata.sizeBytes()==null||metadata.sizeBytes()>DocumentTemplateFileLimits.MAXIMUM_SOURCE_BYTES||!metadata.checksumSha256().equals(content.template().checksumSha256()))throw denied();
    }
    private static void writeTransaction(){if(!TransactionSynchronizationManager.isActualTransactionActive()||TransactionSynchronizationManager.isCurrentTransactionReadOnly())throw denied();}
    private static FileAccessDeniedException denied(){return new FileAccessDeniedException("Exact native document source material or publication unavailable");}
}

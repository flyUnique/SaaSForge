package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.app.document.file.DocumentInstallationFileAdapter;
import io.saasforge.document.adapter.docx.DocxTextDocumentTemplateRenderer;
import io.saasforge.document.adapter.docx.PoiDocxTextTemplateRenderAdapter;
import io.saasforge.document.adapter.docx.PoiDocxTextTemplateVariableExtractor;
import io.saasforge.document.application.DocumentTemplateContentCodec;
import io.saasforge.document.domain.DocumentTemplate;
import io.saasforge.document.domain.DocumentTemplateContent;
import io.saasforge.document.domain.DocumentTemplateIdentity;
import io.saasforge.document.domain.DocumentTemplateRevision;
import io.saasforge.document.domain.DocumentTemplateSource;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.document.port.DocumentTemplateInstallationRepository;
import io.saasforge.document.port.DocumentTemplateRevisionRepository;
import io.saasforge.file.application.FileAccessMetadata;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.ReadOwnedFileContentCommand;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.ReleaseAttachmentRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Real DOCX renderer, isolated native/file port doubles; not target installation or RBAC acceptance. */
class DocumentInstallationFileAdapterTest {
    private static final io.saasforge.metadata.installation.NativeExecutionFence TEST_EXECUTION_FENCE = org.mockito.Mockito.mock(io.saasforge.metadata.installation.NativeExecutionFence.class, org.mockito.Mockito.CALLS_REAL_METHODS);
    @ParameterizedTest @ValueSource(longs={2,83})
    void rendersPinnedNativeSourceWithOriginalCallerAndRejectsScopeOrChecksumChanges(long app) throws Exception {
        byte[] bytes;
        try(var doc=new XWPFDocument();var output=new ByteArrayOutputStream()) {
            doc.createParagraph().createRun().setText("Hello ${name}");doc.write(output);bytes=output.toByteArray();
        }
        var codec=new DocumentTemplateContentCodec(new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build());
        var template=new DocumentTemplate(501L,app,"shared","v1","Doc",DocumentTemplateType.DOCX_TEXT,DocumentTemplateSource.fileAsset(970754L,"DOC"),
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",codec.digest(bytes),DocumentTemplateStatus.RETIRED,Map.of(),1L, io.saasforge.document.domain.DocumentTemplateAudit.created(new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH));
        var content=DocumentTemplateContent.from(template,List.of());var snapshot=codec.encode(content);
        var revision=new DocumentTemplateRevision(502L,app,501L,1,snapshot,codec.digest(snapshot),"SYS_USER",1L,null,Instant.parse("2026-10-05T00:00:00Z"));
        var nativeRows=mock(DocumentTemplateInstallationRepository.class);var published=mock(DocumentTemplateRevisionRepository.class);
        when(nativeRows.revision(app,501L,502L)).thenReturn(Optional.of(revision));
        when(published.findPublishedRevision(app,501L,502L)).thenReturn(Optional.of(revision));
        var files=mock(FileApplicationService.class);var authority=mock(MetadataOwnerAuthorizationPort.class);
        when(authority.requireAllowed(any(),any(),anyString())).thenAnswer(call -> new MetadataOwnerAuthorizationPort.Authorization(call.getArgument(1),null,true));
        when(files.openOwnedContentForAccessBounded(any(),eq(16*1024*1024))).thenAnswer(call -> new ByteArrayInputStream(bytes));
        when(files.describeOwnedContentAccessForUpdate(any())).thenReturn(new FileAccessMetadata("DOC",601L,"source.docx",template.contentType(),(long)bytes.length,template.checksumSha256()));
        var adapter=new DocumentInstallationFileAdapter(nativeRows,published,mock(InstallationMaterialRepository.class),mock(ReleaseAttachmentRepository.class),files,authority,codec,mock(io.saasforge.metadata.installation.NativeInstallationJournal.class),
                () -> List.of(new DocxTextDocumentTemplateRenderer(new PoiDocxTextTemplateRenderAdapter())), () -> List.of(new PoiDocxTextTemplateVariableExtractor()));
        var original=caller(app);var owner=new NativeMetadataOwner(MetadataScope.APP,app,null);
        var proof=adapter.validate(original,owner,revision,content,TEST_EXECUTION_FENCE);
        assertThat(proof.inputDigest()).isEqualTo(revision.digest());assertThat(proof.sourceDigest()).isEqualTo(template.checksumSha256());assertThat(proof.previewDigest()).matches("[0-9a-f]{64}");
        verify(files).openOwnedContentForAccessBounded(org.mockito.ArgumentMatchers.argThat(command -> command.context()==original && command.ownerTenantId().equals(970754L)
                && command.expectedBinding().bizId().equals("501") && command.expectedBinding().bizRole().equals("SOURCE_FILE")),eq(16*1024*1024));
        assertThatThrownBy(() -> adapter.validate(caller(app+1),owner,revision,content,TEST_EXECUTION_FENCE)).isInstanceOf(RuntimeException.class);
        when(files.openOwnedContentForAccessBounded(any(),eq(16*1024*1024))).thenReturn(new ByteArrayInputStream(new byte[]{1,2,3}));
        assertThatThrownBy(() -> adapter.validate(original,owner,revision,content,TEST_EXECUTION_FENCE)).isInstanceOf(RuntimeException.class);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            adapter.requireAvailable(original,owner,new NativeInstallationReference(701L,1,"a".repeat(64)),revision,content);
        } finally {TransactionSynchronizationManager.setActualTransactionActive(false);}
    }
    private static SecurityContext caller(long app) {
        return new SecurityContext(new TenantContext(9L,"test","TEST","Test",1L),new AppContext(app,"app-"+app,"App",1L),
                new SecurityActor(PrincipalType.SYS_USER,1L,"Admin","INTERNAL"),Set.of(),Set.of("document:template:manage"),List.of(),"doc-file").withSessionId(77L);
    }
}

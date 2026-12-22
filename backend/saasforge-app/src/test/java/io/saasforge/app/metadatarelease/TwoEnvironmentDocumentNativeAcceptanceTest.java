package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.app.metadatarelease.adapter.DocumentPortableArtifactExporter;
import io.saasforge.document.application.DocumentInstallationRenderApplicationService;
import io.saasforge.document.application.DocumentPublishedContentReader;
import io.saasforge.document.application.DocumentRenderApplicationService;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.document.application.DocumentTemplateManagementApplicationService;
import io.saasforge.document.application.DocumentTemplateManagementApplicationService.SaveDocumentTemplateCommand;
import io.saasforge.document.application.DocumentTemplateManagementApplicationService.SaveDocumentTemplateMappingCommand;
import io.saasforge.document.application.DocumentTemplateManagementApplicationService.TemplateFileUpload;
import io.saasforge.document.application.DocumentTemplateMappingResolver;
import io.saasforge.document.application.DocumentTemplatePublicationService;
import io.saasforge.document.application.GenerateDocumentCommand;
import io.saasforge.document.domain.DocumentFieldMappingRule;
import io.saasforge.document.domain.DocumentFieldMappingType;
import io.saasforge.document.domain.DocumentTemplate;
import io.saasforge.document.domain.DocumentTemplateContent;
import io.saasforge.document.domain.DocumentTemplateIdentity;
import io.saasforge.document.domain.DocumentTemplateMapping;
import io.saasforge.document.domain.DocumentTemplateMappingDefinition;
import io.saasforge.document.domain.DocumentTemplateMappingStatus;
import io.saasforge.document.domain.DocumentTemplateRevision;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.document.domain.DocumentValueTransform;
import io.saasforge.document.port.DocumentTemplateMappingRepository;
import io.saasforge.document.port.DocumentTemplateRepository;
import io.saasforge.document.port.DocumentTemplateRevisionRepository;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Receipt;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.security.PrincipalType;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Ordinary source authoring, HTTP file transfer and the destination's native DOCX renderer. */
@Testcontainers
class TwoEnvironmentDocumentNativeAcceptanceTest {
    @Container static final PostgreSQLContainer SOURCE = new PostgreSQLContainer("postgres:16-alpine");
    @Container static final PostgreSQLContainer TARGET = new PostgreSQLContainer("postgres:16-alpine");

    private static final DocumentTemplateIdentity IDENTITY = new DocumentTemplateIdentity("NATIVE_DOCUMENT", "v1");
    private static final String MAPPING_CODE = "customer";
    private static final Map<String, Object> CUSTOMER = Map.of("customer", Map.of("name", " Target customer "));
    private static final DocumentTemplateMappingDefinition MAPPING = new DocumentTemplateMappingDefinition(List.of(
            new DocumentFieldMappingRule("customerName", "customer.name", DocumentFieldMappingType.TEXT, true, null,
                    List.of(DocumentValueTransform.TRIM), null, null, false)));

    @Test
    void sameAppScopedIdentityMapsRendersAndRestoresAcrossIndependentEnvironments() throws IOException {
        try (var fixture = new TwoEnvironmentMetadataReleaseFixture(SOURCE, TARGET)) {
            var sources = List.of(
                    createPublishedSource(fixture, fixture.source.appId, fixture.target.appId, "App one"),
                    createPublishedSource(fixture, fixture.source.otherAppId, fixture.target.otherAppId, "App two"));
            var installed = new ArrayList<Installed>();
            for (var source : sources) {
                var access = fixture.source.access(source.sourceApp(), 1L);
                var request = new ExportRequest(new ArtifactKey("DOCUMENT_TEMPLATE", "APP", access.appCode(), null,
                        IDENTITY.resourceCode()), source.revision().id(), "document");
                var promotion = fixture.promote(List.of(request), "document-native:" + source.sourceApp(),
                        source.sourceApp(), source.targetApp());
                var installationId = fixture.bindAll(promotion, source.sourceApp(), source.targetApp());
                assertThat(fixture.target.prepare(installationId, source.targetApp())).isEqualTo(InstallationState.READY);
                var receipt = fixture.target.apply(installationId, "document-native-apply:" + source.sourceApp(), source.targetApp());
                assertThat(receipt.items()).hasSize(1);
                var version = receipt.items().getFirst().nativeVersion();
                assertThat(version.key().owner()).isEqualTo(new NativeMetadataOwner(MetadataScope.APP, source.targetApp(), null));
                var content = fixture.target.bean(DocumentPublishedContentReader.class)
                        .findByKey(source.targetApp(), IDENTITY.templateCode(), IDENTITY.templateVersion()).orElseThrow();
                assertThat(content.template().id()).isEqualTo(version.resourceId()).isNotEqualTo(source.template().id());
                assertThat(content.template().appId()).isEqualTo(source.targetApp());
                assertThat(content.template().source().fileCode()).isNotEqualTo(source.template().source().fileCode());
                assertThat(content.template().checksumSha256()).isEqualTo(source.template().checksumSha256());
                assertThat(content.template().source().fileTenantId()).isEqualTo(1L);
                var mapping = content.mappings().stream().filter(value -> value.mappingCode().equals(MAPPING_CODE)).findFirst().orElseThrow();
                assertThat(mapping.id()).isNotEqualTo(source.customerMapping().id());
                assertThat(mapping.appId()).isEqualTo(source.targetApp());
                assertThat(mapping.templateId()).isEqualTo(version.resourceId());
                assertThat(mapping.definition()).isEqualTo(MAPPING);
                // Installed mappings are immutable revision content; they do not invent mutable authoring rows.
                assertThat(fixture.target.bean(DocumentTemplateMappingRepository.class)
                        .findByAppIdAndTemplateId(source.targetApp(), version.resourceId())).isEmpty();
                var row = fixture.target.bean(DocumentTemplateRepository.class)
                        .findById(source.targetApp(), version.resourceId()).orElseThrow();
                assertThat(row.audit().createdBy().type()).isEqualTo(PrincipalType.SYS_USER);
                assertThat(row.createdBy()).isEqualTo(1L);
                assertThat(row.updatedBy()).isEqualTo(1L);
                assertThat(fixture.target.bean(DocumentPublishedContentReader.class)
                        .findPublished(source.targetApp(), version.resourceId())).get()
                        .satisfies(selected -> assertThat(selected.revisionId()).isEqualTo(version.versionId()));
                installed.add(new Installed(source, receipt, content, version.versionId(), mapping.id()));
            }

            // Both same-code selections coexist before either is withdrawn.
            for (var selection : installed) {
                assertDestinationRenders(fixture, selection);
                long wrongApp = selection.source().targetApp() == fixture.target.appId
                        ? fixture.target.otherAppId : fixture.target.appId;
                assertThat(fixture.target.bean(DocumentPublishedContentReader.class)
                        .find(wrongApp, selection.content().template().id())).isEmpty();
                assertThat(fixture.target.bean(DocumentPublishedContentReader.class)
                        .exactPublished(wrongApp, selection.content().template().id(), selection.revisionId())).isEmpty();
                assertSourceUnchanged(fixture, selection.source());
            }
            assertAppOnlyMetadataContract(fixture, sources.getFirst());

            restoreAndAssertWithdrawn(fixture, installed.getFirst());
            assertDestinationRenders(fixture, installed.getLast());
            restoreAndAssertWithdrawn(fixture, installed.getLast());
            for (var source : sources) assertSourceUnchanged(fixture, source);
        }
    }

    static Source createPublishedSource(TwoEnvironmentMetadataReleaseFixture fixture, long sourceApp,
            long targetApp, String label) throws IOException {
        // The fixture's promotion initiator has explicitly registered tenant 1 in each selected App.
        var caller = fixture.source.caller(sourceApp, 1L);
        byte[] bytes = templateBytes(label);
        var management = fixture.source.bean(DocumentTemplateManagementApplicationService.class);
        var created = management.create(caller, new SaveDocumentTemplateCommand(null, IDENTITY.templateCode(),
                IDENTITY.templateVersion(), label, DocumentTemplateType.DOCX_TEXT, DocumentTemplateStatus.ACTIVE, Map.of()),
                new TemplateFileUpload("template.docx", DocumentTemplateManagementApplicationService.DOCX_CONTENT_TYPE,
                        (long) bytes.length, new ByteArrayInputStream(bytes)));
        management.createMapping(caller, created.template().id(), new SaveDocumentTemplateMappingCommand(null,
                MAPPING_CODE, label + " mapping", DocumentTemplateMappingStatus.ACTIVE, MAPPING));
        var publications = fixture.source.bean(DocumentTemplatePublicationService.class);
        var draftId = publications.head(sourceApp, created.template().id()).draftRevisionId();
        var revision = fixture.source.bean(DocumentTemplateRevisionRepository.class)
                .find(sourceApp, created.template().id(), draftId).orElseThrow();
        var publishedRevision = publications.publish(caller, created.template().id(), draftId, revision.digest());
        var template = fixture.source.bean(DocumentTemplateRepository.class).findById(sourceApp, created.template().id()).orElseThrow();
        var mappings = fixture.source.bean(DocumentTemplateMappingRepository.class)
                .findByAppIdAndTemplateId(sourceApp, template.id());
        var customerMapping = mappings.stream().filter(value -> value.mappingCode().equals(MAPPING_CODE)).findFirst().orElseThrow();
        var published = fixture.source.bean(DocumentPublishedContentReader.class).findPublished(sourceApp, template.id()).orElseThrow();
        assertThat(published.revisionId()).isEqualTo(publishedRevision.id());
        assertThat(published.content().mappings()).hasSize(2);
        assertThat(template.createdBy()).isEqualTo(caller.actor().actorId());
        assertThat(customerMapping.createdBy()).isEqualTo(caller.actor().actorId());
        return new Source(sourceApp, targetApp, label, template, mappings, customerMapping, publishedRevision, published);
    }

    private static void assertDestinationRenders(TwoEnvironmentMetadataReleaseFixture fixture, Installed installed) throws IOException {
        long app = installed.source().targetApp();
        var selection = fixture.target.bean(DocumentTemplateMappingResolver.class)
                .resolve(app, IDENTITY.templateCode(), IDENTITY.templateVersion(), MAPPING_CODE);
        assertThat(selection.template()).isEqualTo(installed.content().template());
        assertThat(selection.mapping().id()).isEqualTo(installed.mappingId());
        assertThat(selection.mapping().definition()).isEqualTo(MAPPING);
        var generated = fixture.target.bean(DocumentRenderApplicationService.class).render(new GenerateDocumentCommand(app,
                IDENTITY.templateCode(), IDENTITY.templateVersion(), MAPPING_CODE, Map.of(), CUSTOMER, Set.of()));
        assertThat(generated.contentType()).isEqualTo(DocumentTemplateManagementApplicationService.DOCX_CONTENT_TYPE);
        assertRenderedText(generated.content(), installed.source().label());
        var exact = fixture.target.bean(DocumentInstallationRenderApplicationService.class).renderPublished(
                fixture.target.caller(app, 1L), new NativeMetadataOwner(MetadataScope.APP, app, null), installed.content().template().id(),
                installed.revisionId(), installed.mappingId(), CUSTOMER,
                fixture.target.bean(io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort.class)
                        .admit(fixture.target.access(app,1L),io.saasforge.metadatarelease.core.application.MetadataApplicationPermissions.READ).requireExecutionFence());
        assertRenderedText(exact.content(), installed.source().label());
    }

    private static void restoreAndAssertWithdrawn(TwoEnvironmentMetadataReleaseFixture fixture, Installed installed) {
        long app = installed.source().targetApp();
        var service = fixture.target.bean(DocumentTemplateInstallationService.class);
        var owner = new NativeMetadataOwner(MetadataScope.APP, app, null);
        var before = service.inspect(fixture.target.caller(app, 1L), owner, IDENTITY);
        fixture.target.restore(installed.receipt(), "document-native-restore:" + installed.source().sourceApp(), app);
        var after = service.inspect(fixture.target.caller(app, 1L), owner, IDENTITY);
        assertThat(after.publishedRevisionId()).isNull();
        assertThat(after.authorJson()).isEqualTo(before.authorJson());
        assertThat(after.mappingsJson()).isEqualTo(before.mappingsJson());
        assertThat(after.revisions()).isEqualTo(before.revisions());
        assertThat(after.publications()).isEqualTo(before.publications());
        assertThat(after.rowVersionNo()).isEqualTo(before.rowVersionNo() + 1);
        assertThat(after.updatedBy().type()).isEqualTo(PrincipalType.SYS_USER);
        assertThat(after.updatedBy().id()).isEqualTo(1L);
        var reader = fixture.target.bean(DocumentPublishedContentReader.class);
        assertThat(reader.findByKey(app, IDENTITY.templateCode(), IDENTITY.templateVersion())).isEmpty();
        // Publication history remains readable by its exact native revision after current selection is withdrawn.
        assertThat(reader.exactPublished(app, installed.content().template().id(), installed.revisionId()))
                .contains(installed.content());
        assertThatThrownBy(() -> fixture.target.bean(DocumentTemplateMappingResolver.class)
                .resolve(app, IDENTITY.templateCode(), IDENTITY.templateVersion(), MAPPING_CODE))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Published document template not found");
        assertThatThrownBy(() -> fixture.target.bean(DocumentRenderApplicationService.class).render(new GenerateDocumentCommand(app,
                IDENTITY.templateCode(), IDENTITY.templateVersion(), MAPPING_CODE, Map.of(), CUSTOMER, Set.of())))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Published document template not found");
        assertSourceUnchanged(fixture, installed.source());
    }

    private static void assertSourceUnchanged(TwoEnvironmentMetadataReleaseFixture fixture, Source source) {
        assertThat(fixture.source.bean(DocumentTemplateRepository.class).findById(source.sourceApp(), source.template().id()))
                .contains(source.template());
        assertThat(fixture.source.bean(DocumentTemplateMappingRepository.class)
                .findByAppIdAndTemplateId(source.sourceApp(), source.template().id())).containsExactlyElementsOf(source.mappings());
        assertThat(fixture.source.bean(DocumentTemplateRevisionRepository.class)
                .find(source.sourceApp(), source.template().id(), source.revision().id())).contains(source.revision());
        assertThat(fixture.source.bean(DocumentPublishedContentReader.class).findPublished(source.sourceApp(), source.template().id()))
                .contains(source.published());
    }

    private static void assertAppOnlyMetadataContract(TwoEnvironmentMetadataReleaseFixture fixture, Source source) {
        var access = fixture.source.access(source.sourceApp(), fixture.source.tenantA);
        assertThatThrownBy(() -> fixture.source.bean(DocumentPortableArtifactExporter.class).export(access,
                new ExportRequest(new ArtifactKey("DOCUMENT_TEMPLATE", "TENANT", access.appCode(),
                        access.securityContext().tenantContext().tenantCode(), IDENTITY.resourceCode()), source.revision().id(), "document")))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("DOCUMENT_RELEASE_SOURCE_CHANGED");
        assertThatThrownBy(() -> fixture.target.bean(DocumentTemplateInstallationService.class).inspect(
                fixture.target.caller(source.targetApp(), fixture.target.tenantA),
                new NativeMetadataOwner(MetadataScope.TENANT, source.targetApp(), fixture.target.tenantA), IDENTITY))
                .isInstanceOf(IllegalStateException.class).hasMessage("DOCUMENT_INSTALLATION_CONFLICT");
    }

    private static byte[] templateBytes(String label) throws IOException {
        try (var document = new XWPFDocument(); var output = new ByteArrayOutputStream()) {
            document.createParagraph().createRun().setText(label + ": ${customerName}");
            document.write(output);
            return output.toByteArray();
        }
    }

    private static void assertRenderedText(byte[] bytes, String label) throws IOException {
        try (var document = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            assertThat(document.getParagraphs().stream().map(XWPFParagraph::getText).toList())
                    .containsExactly(label + ": Target customer");
        }
    }

    record Source(long sourceApp, long targetApp, String label, DocumentTemplate template,
            List<DocumentTemplateMapping> mappings, DocumentTemplateMapping customerMapping, DocumentTemplateRevision revision,
            DocumentPublishedContentReader.Published published) { }

    private record Installed(Source source, Receipt receipt, DocumentTemplateContent content, Long revisionId, Long mappingId) { }
}

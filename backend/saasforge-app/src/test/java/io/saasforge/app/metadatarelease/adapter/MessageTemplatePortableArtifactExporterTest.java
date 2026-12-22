package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileAccessMetadata;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.OwnedFileContentSource;
import io.saasforge.file.application.ReadOwnedFileContentCommand;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.notification.application.MessageTemplateInstallationService;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageTemplateDefinition;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MessageTemplatePortableArtifactExporterTest {
    private final MessageTemplateInstallationService templates = mock(MessageTemplateInstallationService.class);
    private final FileApplicationService files = mock(FileApplicationService.class);
    private final IamAuthenticationService authentication = mock(IamAuthenticationService.class);
    private final MessageTemplatePortableArtifactExporter exporter = new MessageTemplatePortableArtifactExporter(
            templates, files, authentication, new PortableArtifactJson());

    @ParameterizedTest
    @ValueSource(longs = {11L, 22L})
    void tenantTemplateExportRejectsAnotherTenantsPhysicalFile(long appId) {
        var fixture = fixture(appId, 7L, 8L);

        assertThatThrownBy(() -> exporter.export(fixture.access(), fixture.request()))
                .hasMessage("MESSAGE_TEMPLATE_RELEASE_SOURCE_CHANGED");
    }

    @ParameterizedTest
    @ValueSource(longs = {11L, 22L})
    void tenantTemplateSourceResolutionRechecksPhysicalOwnerAfterExport(long appId) {
        var fixture = fixture(appId, 7L, 7L);
        var artifact = exporter.export(fixture.access(), fixture.request());
        when(files.describeOwnedContentSource(any(), eq("FILE_GUIDE"), eq(binding())))
                .thenReturn(ownedSource(fixture.access(), 7L), ownedSource(fixture.access(), 8L));

        assertThatThrownBy(() -> exporter.resolveSource(fixture.access(), artifact.ref(),
                artifact.attachments().getFirst().logicalKey())).hasMessage("MESSAGE_TEMPLATE_RELEASE_SOURCE_CHANGED");
    }

    @ParameterizedTest
    @ValueSource(longs = {11L, 22L})
    void appSharedTemplateCanExportAndResolveAnotherPhysicalOwner(long appId) {
        var fixture = fixture(appId, null, 8L);
        var artifact = exporter.export(fixture.access(), fixture.request());

        var selected = exporter.resolveSource(fixture.access(), artifact.ref(), artifact.attachments().getFirst().logicalKey());

        assertThat(selected.ownerTenantId()).isEqualTo(8L);
        assertThat(selected.fileCode()).isEqualTo("FILE_GUIDE");
        assertThat(selected.binding()).isEqualTo(binding());
        assertThat(fixture.access().operationTenantId()).isEqualTo(7L);
    }

    @ParameterizedTest
    @ValueSource(longs = {11L, 22L})
    void tenantTemplateCanExportAndResolveItsOwnPhysicalFile(long appId) {
        var fixture = fixture(appId, 7L, 7L);
        var artifact = exporter.export(fixture.access(), fixture.request());

        var selected = exporter.resolveSource(fixture.access(), artifact.ref(), artifact.attachments().getFirst().logicalKey());

        assertThat(selected.ownerTenantId()).isEqualTo(7L);
        assertThat(selected.fileCode()).isEqualTo("FILE_GUIDE");
    }

    private Fixture fixture(long appId, Long ownerTenantId, Long physicalTenantId) {
        var tenant = new TenantContext(7L, "tenant-seven", "PLATFORM", "Tenant Seven", 0L);
        var context = new SecurityContext(tenant, new AppContext(appId, "app-" + appId, "App", 0L),
                new SecurityActor(PrincipalType.SYS_USER, 41L, "User", "INTERNAL"), Set.of(), Set.of(), List.of(), "export-template");
        var access = new ReleaseAccess(appId, context.appCode(), tenant.tenantId(),
                new ReleaseActor(PrincipalType.SYS_USER, 41L, null), context);
        when(authentication.availableTenants(41L, appId)).thenReturn(List.of(tenant));
        var at = Instant.parse("2026-10-23T00:00:00Z");
        var template = MessageTemplate.draft(2001L, appId, ownerTenantId, "guide", "Guide", MessageChannel.EMAIL,
                MessageType.TRANSACTIONAL, "en", 1, "Guide", "Guide", null, "{}",
                "{\"email\":{\"attachments\":[{\"source\":\"STATIC_FILE\",\"fileCode\":\"FILE_GUIDE\"}]}}", 41L, at).publish(41L, at);
        var source = new MessageTemplateInstallationService.Source(template, MessageTemplateDefinition.of(template));
        when(templates.export(eq(context), any(), eq("guide"), eq(2001L))).thenReturn(source);
        when(templates.exportBusinessVersion(eq(context), any(), eq("guide"), eq(1))).thenReturn(source);
        when(files.describeOwnedContentSource(eq(context), eq("FILE_GUIDE"), eq(binding())))
                .thenReturn(ownedSource(access, physicalTenantId));
        var key = new ArtifactKey("MESSAGE_TEMPLATE", ownerTenantId == null ? "APP" : "TENANT", context.appCode(),
                ownerTenantId == null ? null : tenant.tenantCode(), "guide");
        return new Fixture(access, new ExportRequest(key, 2001L, "source"));
    }

    private static OwnedFileContentSource ownedSource(ReleaseAccess access, Long physicalTenantId) {
        return new OwnedFileContentSource(new ReadOwnedFileContentCommand(access.securityContext(), physicalTenantId,
                "FILE_GUIDE", FileAccessAction.DOWNLOAD, binding(), Set.of("application/pdf")),
                new FileAccessMetadata("FILE_GUIDE", 9101L, "guide.pdf", "application/pdf", 4L, "a".repeat(64)));
    }

    private static ExpectedFileBinding binding() {
        return new ExpectedFileBinding("message_template", "2001", "email_attachment");
    }

    private record Fixture(ReleaseAccess access, ExportRequest request) { }
}

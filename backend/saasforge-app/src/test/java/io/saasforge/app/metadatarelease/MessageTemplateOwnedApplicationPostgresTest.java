package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.notification.application.MessageTemplateInstallationService;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.MessageTemplateDefinition;
import io.saasforge.notification.domain.MessageTemplateStatus;
import io.saasforge.notification.domain.MessageType;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MessageTemplateOwnedApplicationPostgresTest extends MetadataApplicationPostgresFixture {
    @Autowired MessageTemplateInstallationService templates;
    @Autowired io.saasforge.file.application.FileApplicationService files;
    @Autowired io.saasforge.file.port.FileRepository fileRepository;
    @Autowired io.saasforge.notification.port.NotificationRepository notifications;
    @Autowired io.saasforge.iam.application.IamAuthenticationService authentication;
    @Autowired io.saasforge.notification.port.NotificationProviderBindingCatalog providerCatalog;
    @Autowired io.saasforge.notification.port.NotificationTemplateReferenceCatalog referenceCatalog;
    @Autowired io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort ownedAuthorization;
    @Autowired io.saasforge.metadatarelease.core.EnvironmentBindingService environmentBindings;

    @ParameterizedTest @ValueSource(longs = {1, 2})
    void ordinaryTemplateAttachmentUploadUsesCallerScopeWithoutTemplateAuthorization(long app) {
        var original = context(app);
        var draft = io.saasforge.notification.domain.MessageTemplate.draft(IdWorker.getId(), app, null, "author-file-" + IdWorker.getId(), "Author files",
                MessageChannel.EMAIL, MessageType.OPERATIONS, MessageContentFormat.PLAIN_TEXT, "zh-CN", 1, "Subject", "Body", null, "{}", "{}", 1L, java.time.Instant.now());
        transactions.executeWithoutResult(status -> notifications.saveTemplate(draft));
        org.mockito.Mockito.when(storage.createPresignedUpload(org.mockito.ArgumentMatchers.any())).thenAnswer(call -> {
            var request = (io.saasforge.file.port.PresignedUploadRequest) call.getArgument(0);
            return new io.saasforge.file.port.PresignedUploadResponse(java.net.URI.create("https://test.invalid/upload"), "PUT", java.util.Map.of(), request.expiresAt());
        });
        var command = new io.saasforge.file.application.CreatePresignedFileUploadCommand(original, "author.pdf", "application/pdf", 3L, "a".repeat(64),
                "notification_email_attachment", "message_template", draft.id().toString(), "email_attachment", io.saasforge.file.domain.FileVisibility.INTERNAL,
                io.saasforge.file.domain.FileSensitivityLevel.INTERNAL, "author-file-" + IdWorker.getId());
        var upload = transactions.execute(status -> files.createPresignedUpload(command));
        var asset = fileRepository.findAssetByCode(original.tenantId(), upload.fileCode()).orElseThrow();
        assertThat(asset.tenantId()).isEqualTo(original.tenantId());
        assertThat(asset.createdById()).isEqualTo(original.actor().actorId());
        assertThat(asset.createdByType()).isEqualTo(io.saasforge.file.domain.FileActorType.SYS_USER);
        var originalBindings = fileRepository.findActiveBindingsByFileId(original.tenantId(), app, asset.fileId());
        assertThat(originalBindings).singleElement().satisfies(binding -> {
            assertThat(binding.tenantId()).isEqualTo(original.tenantId());
            assertThat(binding.bizType()).isEqualTo("message_template");
            assertThat(binding.bizId()).isEqualTo(draft.id().toString());
            assertThat(binding.bizRole()).isEqualTo("email_attachment");
            assertThat(binding.sourceAppId()).isEqualTo(app);
        });
        var otherCaller = context(app == 1 ? 2 : 1);
        var otherUpload = transactions.execute(status -> files.createPresignedUpload(new io.saasforge.file.application.CreatePresignedFileUploadCommand(
                otherCaller, "foreign.pdf", "application/pdf", 3L, "b".repeat(64), "notification_email_attachment", "message_template", draft.id().toString(), "email_attachment",
                io.saasforge.file.domain.FileVisibility.INTERNAL, io.saasforge.file.domain.FileSensitivityLevel.INTERNAL, "foreign-" + IdWorker.getId())));
        var otherAsset = files.getByCode(otherCaller, otherUpload.fileCode());
        assertThat(otherAsset.fileId()).isNotEqualTo(asset.fileId());
        assertThat(otherAsset.tenantId()).isEqualTo(otherCaller.tenantId());
        assertThat(fileRepository.findActiveBindingsByFileId(otherCaller.tenantId(), otherCaller.appId(), otherAsset.fileId()))
                .singleElement().satisfies(binding -> {
                    assertThat(binding.tenantId()).isEqualTo(otherCaller.tenantId());
                    assertThat(binding.sourceAppId()).isEqualTo(otherCaller.appId());
                    assertThat(binding.bizType()).isEqualTo("message_template");
                    assertThat(binding.bizId()).isEqualTo(draft.id().toString());
                    assertThat(binding.bizRole()).isEqualTo("email_attachment");
                });
        assertThatThrownBy(() -> files.getByCode(original, otherUpload.fileCode()))
                .isInstanceOf(io.saasforge.file.application.FileAccessDeniedException.class);
        assertThatThrownBy(() -> files.getByCode(otherCaller, upload.fileCode()))
                .isInstanceOf(io.saasforge.file.application.FileAccessDeniedException.class);
        transactions.executeWithoutResult(status -> notifications.saveTemplate(draft.publish(1L, draft.createdAt())));
        var publishedUpload = transactions.execute(status -> files.createPresignedUpload(new io.saasforge.file.application.CreatePresignedFileUploadCommand(
                original, command.filename(), command.contentType(), command.sizeBytes(), command.checksumSha256(), command.filePurpose(),
                command.bizType(), command.bizId(), command.bizRole(), command.visibility(), command.sensitivityLevel(), "published-file-" + IdWorker.getId())));
        var publishedAsset = files.getByCode(original, publishedUpload.fileCode());
        assertThat(publishedAsset.fileId()).isNotEqualTo(asset.fileId());
        assertThat(publishedAsset.tenantId()).isEqualTo(original.tenantId());
        assertThat(fileRepository.findActiveBindingsByFileId(original.tenantId(), app, publishedAsset.fileId())).singleElement().satisfies(binding -> {
            assertThat(binding.sourceAppId()).isEqualTo(app);
            assertThat(binding.bizId()).isEqualTo(draft.id().toString());
            assertThat(binding.bizRole()).isEqualTo("email_attachment");
        });
        assertThat(files.getByCode(original, upload.fileCode())).isEqualTo(asset);
        assertThat(fileRepository.findActiveBindingsByFileId(original.tenantId(), app, asset.fileId())).isEqualTo(originalBindings);
    }

    @ParameterizedTest @ValueSource(longs = {1, 2})
    void completeTemplateContributorUsesRealBindingMaterialPublicationHeadAndQualifiedRevert(long app) {
        var access = access(app); var owner = new NativeMetadataOwner(MetadataScope.APP, app, null);
        var code = "portable-notice-" + IdWorker.getId();
        var definition = new MessageTemplateDefinition(code, "Complete portable notice", List.of(MessageChannel.INBOX), MessageType.OPERATIONS,
                MessageContentFormat.PLAIN_TEXT, "zh-CN", "Subject", "Full authored body", null, "{}", "{}");
        var json = new io.saasforge.metadatarelease.core.json.PortableArtifactJson();
        var portable = new io.saasforge.notification.application.release.MessageTemplatePortableContent().export(definition).content();
        var key = new io.saasforge.metadatarelease.core.model.ArtifactKey("MESSAGE_TEMPLATE", "APP", access.appCode(), null, code);
        String origin = "template-contributor-source";
        var requirements = io.saasforge.app.metadatarelease.adapter.MessageTemplateReleaseContracts.requirements(key, origin, "1", definition, portable);
        var capabilities = List.of(io.saasforge.app.metadatarelease.adapter.MessageTemplateReleaseContracts.renderer());
        String payload = json.canonicalJson(portable);
        String digest = json.artifactDigest(key, origin, "1", 1, payload, List.of(), requirements, capabilities, List.of());
        var source = new io.saasforge.metadatarelease.core.model.ArtifactRef(key, origin, "1", digest);
        var artifact = new io.saasforge.metadatarelease.core.model.PortableArtifact(source, 1, payload, List.of(), requirements, capabilities, List.of());
        var roots = List.of(source); var artifacts = List.of(artifact); String bundleKey = "template-contributor-" + IdWorker.getId();
        var bundle = new io.saasforge.metadatarelease.core.model.ReleaseBundle(2, bundleKey, roots, artifacts,
                json.digestValue(java.util.Map.of("schemaVersion", 2, "originBundleKey", bundleKey, "roots", roots, "artifacts", artifacts)));
        var receipt = transactions.execute(status -> receptions.receive(access, receptions.resolveOrigin(access, origin), bundle, bundleKey, "native contributor verification"));
        var target = providerCatalog.candidates(access.securityContext(), owner, MessageChannel.INBOX, 0, 20, "").items().getFirst();
        var value = new io.saasforge.metadatarelease.core.model.BindingValue.CodeReference(
                io.saasforge.metadatarelease.core.model.BindingValue.Kind.MESSAGE_PROVIDER, target.owner(), target.code(), target.version());
        var bound = environmentBindings.bind(access, receipt.installationId(), requirements.getFirst().logicalKey(), value, 0).binding();
        jdbc.update("update metadata_release_installation set state='INSTALLING',plan_revision=1,version_no=version_no+1 where app_id=? and id=?", app, receipt.installationId());
        var material = io.saasforge.metadatarelease.core.model.InstallationMaterial.create(IdWorker.getId(), app, access.operationTenantId(), receipt.installationId(), 1,
                artifact, owner, java.util.Map.of(), java.util.Map.of(bound.logicalKey(), bound), java.util.Map.of(), access.actor(), access.actor(), java.time.Instant.now());
        transactions.executeWithoutResult(status -> installationMaterials.create(material, io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL));
        var exporter = new io.saasforge.app.metadatarelease.adapter.MessageTemplatePortableArtifactExporter(templates, files, authentication, json);
        var contributor = new io.saasforge.app.metadatarelease.adapter.MessageTemplateMetadataContributor(templates, exporter, installationMaterials,
                providerCatalog, referenceCatalog, ownedAuthorization, json, new tools.jackson.databind.json.JsonMapper(), java.time.Clock.systemUTC());
        var prepared = contributor.prepare(new io.saasforge.metadatarelease.core.model.InstallScope(access, receipt.installationId(), 1),
                new io.saasforge.metadatarelease.core.model.InstallInput(material, java.util.Optional.empty()));
        assertThat(prepared.state(java.time.Instant.now())).isEqualTo(io.saasforge.metadatarelease.core.model.PreparationState.READY);
        transactions.executeWithoutResult(status -> installationMaterials.recordPreparation(prepared, access.actor(), java.time.Instant.now()));
        org.mockito.Mockito.clearInvocations(storage);
        var plan = contributor.preview(access, receipt.installationId(), prepared, java.util.Map.of());
        assertThat(plan.action()).isEqualTo(io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action.PUBLISH);
        var applied = transactions.execute(status -> {
            var locked = contributor.lockHead(access, plan);
            return contributor.apply(access, receipt.installationId(), plan, locked, java.util.Map.of());
        });
        assertThat(applied.nativeVersion().resourceId()).isEqualTo(applied.nativeVersion().versionId());
        var finalView = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView(
                io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.APPLY,
                java.util.Map.of(source, plan), java.util.Map.of(), java.util.Map.of(source, applied.nativeVersion()), java.util.Map.of(plan.key(), applied.after()));
        assertThat(contributor.validateFinalState(access, finalView).valid()).isTrue();
        var reusedPlan = contributor.preview(access, receipt.installationId(), prepared, java.util.Map.of());
        assertThat(reusedPlan.action()).isEqualTo(io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action.REUSE);
        var reused = transactions.execute(status -> contributor.apply(access, receipt.installationId(), reusedPlan,
                contributor.lockHead(access, reusedPlan), java.util.Map.of()));
        assertThat(reused.nativeVersion()).isEqualTo(applied.nativeVersion());
        assertThat(reused.before()).isEqualTo(reused.after());
        var revert = contributor.previewRevert(access, applied, applied.after(), java.util.Map.of(), java.util.Map.of());
        var restored = transactions.execute(status -> contributor.revert(access, receipt.installationId(), revert,
                contributor.lockRevertHead(access, revert), java.util.Map.of()));
        assertThat(restored.after()).isInstanceOf(io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead.class);
        assertThat(((io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead) restored.after()).resourceId())
                .isEqualTo(applied.nativeVersion().resourceId());
        assertThat(templates.export(access.securityContext(), owner, code, applied.nativeVersion().versionId()).template().status())
                .isEqualTo(MessageTemplateStatus.ARCHIVED);
        var revertView = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView(
                io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.REVERT, java.util.Map.of(),
                java.util.Map.of(source, revert), java.util.Map.of(source, restored.nativeVersion()), java.util.Map.of(plan.key(), restored.after()));
        assertThat(contributor.validateFinalState(access, revertView).valid()).isTrue();
        org.mockito.Mockito.verifyNoInteractions(storage);
    }

    @ParameterizedTest @ValueSource(longs = {1, 2})
    void nativeStaticSourceUsesExactAppRoleAndPhysicalOwnerWithBindingConsistencyAtEndOfStream(long app) throws Exception {
        registerFileTenant(app, 970753L);
        registerFileTenant(app, 970754L);
        for (var owner : List.of(new NativeMetadataOwner(MetadataScope.APP, app, null), new NativeMetadataOwner(MetadataScope.TENANT, app, 970753L))) {
            var caller = context(app);
            var fileCode = "native-source-" + IdWorker.getId();
            var bytes = new byte[] {1, 2, 3, 4};
            var checksum = io.saasforge.common.crypto.Sha256Digests.bytes(bytes);
            var definition = new MessageTemplateDefinition("static-template-" + IdWorker.getId(), "静态附件模板",
                    List.of(MessageChannel.EMAIL), MessageType.OPERATIONS, MessageContentFormat.PLAIN_TEXT, "zh-CN",
                    "主题", "完整内容", null, "{}",
                    "{\"email\":{\"attachments\":[{\"source\":\"STATIC_FILE\",\"fileCode\":\"" + fileCode + "\"}]}}");
            var author = io.saasforge.notification.domain.MessageTemplate.draft(IdWorker.getId(), app, owner.tenantId(), definition.templateCode(),
                    definition.templateName(), definition.channels(), definition.messageType(), definition.contentFormat(), definition.languageTag(), 1,
                    definition.subjectTemplate(), definition.bodyTemplate(), definition.providerTemplateId(), definition.variablesSchema(), definition.configPayload(),
                    1L, java.time.Instant.now());
            var published = author.publish(1L, java.time.Instant.now());
            transactions.executeWithoutResult(status -> { notifications.saveTemplate(author); notifications.saveTemplate(published); });
            Long physicalOwnerTenantId = owner.tenantId() == null ? 970754L : owner.tenantId();
            var asset = io.saasforge.file.domain.FileAsset.availableDirect(IdWorker.getId(), physicalOwnerTenantId, fileCode, "guide.pdf", "application/pdf", "pdf",
                    4L, checksum, "TEST", "native-test", "native-object-" + fileCode, "native-test-" + IdWorker.getId(),
                    io.saasforge.file.domain.FileSensitivityLevel.RESTRICTED, io.saasforge.file.domain.FileActorType.SYS_USER, 1L,
                    java.time.Instant.now());
            var binding = new io.saasforge.file.domain.FileBinding(IdWorker.getId(), asset.tenantId(), app, asset.fileId(), "message_template",
                    published.id().toString(), "email_attachment", io.saasforge.file.domain.FileVisibility.INTERNAL, 0,
                    io.saasforge.file.domain.FileActorType.SYS_USER, 1L, java.time.Instant.now(), null, null, null, null, null);
            transactions.executeWithoutResult(status -> { fileRepository.saveAsset(asset); fileRepository.saveBinding(binding); });
            var exporter = new io.saasforge.app.metadatarelease.adapter.MessageTemplatePortableArtifactExporter(templates, files, authentication,
                    new io.saasforge.metadatarelease.core.json.PortableArtifactJson());
            var releaseKey = new io.saasforge.metadatarelease.core.model.ArtifactKey("MESSAGE_TEMPLATE", owner.scope().name(), caller.appCode(),
                    owner.tenantId() == null ? null : "metadata-tenant-970753", definition.templateCode());
            var portable = exporter.export(access(app), new io.saasforge.metadatarelease.core.model.ExportRequest(releaseKey, published.id(), "message-source"));
            assertThat(portable.payloadJson()).doesNotContain(fileCode, published.id().toString(), asset.tenantId().toString());
            assertThat(portable.attachments()).hasSize(1);
            assertThat(exporter.exportDependency(access(app), portable.ref())).isEqualTo(portable);
            var selectedFile = exporter.resolveSource(access(app), portable.ref(), portable.attachments().getFirst().logicalKey());
            assertThat(selectedFile.ownerTenantId()).isEqualTo(asset.tenantId());
            var portableFiles = new io.saasforge.app.metadatarelease.adapter.file.ReleaseFileContentAdapter(files, List.of(exporter));
            assertThat(portableFiles.describeSource(access(app), portable.ref(), selectedFile.descriptor().logicalKey())).isEqualTo(selectedFile.descriptor());
            assertThat(notifications.findTemplateIdentity(app, published.id()).orElseThrow().owner()).isEqualTo(owner);
            assertThat(notifications.findTemplateIdentity(app == 1 ? 2L : 1L, published.id())).isEmpty();
            var expected = new io.saasforge.file.application.ExpectedFileBinding("message_template", published.id().toString(), "email_attachment");
            var resolved = files.resolveOwnedContentAccess(caller, fileCode, expected, java.util.Set.of("application/pdf"));
            assertThat(resolved.command().context()).isSameAs(caller);
            assertThat(resolved.command().ownerTenantId()).isEqualTo(asset.tenantId());
            assertThat(resolved.metadata().checksumSha256()).isEqualTo(checksum);
            if (owner.scope() == MetadataScope.TENANT) {
                transactions.executeWithoutResult(status -> {
                    jdbc.update("update file_asset set tenant_id=? where id=?", 970754L, asset.fileId());
                    jdbc.update("update file_binding set tenant_id=? where id=?", 970754L, binding.bindingId());
                });
                try {
                    assertThat(files.resolveOwnedContentAccess(caller, fileCode, expected, java.util.Set.of("application/pdf"))
                            .command().ownerTenantId()).isEqualTo(970754L);
                    assertThatThrownBy(() -> exporter.export(access(app),
                            new io.saasforge.metadatarelease.core.model.ExportRequest(releaseKey, published.id(), "message-source")))
                            .isInstanceOf(IllegalArgumentException.class).hasMessage("MESSAGE_TEMPLATE_RELEASE_SOURCE_CHANGED");
                    assertThatThrownBy(() -> exporter.resolveSource(access(app), portable.ref(), selectedFile.descriptor().logicalKey()))
                            .isInstanceOf(IllegalArgumentException.class).hasMessage("MESSAGE_TEMPLATE_RELEASE_SOURCE_CHANGED");
                } finally {
                    transactions.executeWithoutResult(status -> {
                        jdbc.update("update file_asset set tenant_id=? where id=?", asset.tenantId(), asset.fileId());
                        jdbc.update("update file_binding set tenant_id=? where id=?", asset.tenantId(), binding.bindingId());
                    });
                }
            }
            org.mockito.Mockito.when(storage.openObjectBounded(org.mockito.ArgumentMatchers.eq(asset.objectKey()), org.mockito.ArgumentMatchers.anyInt()))
                    .thenAnswer(call -> new java.io.ByteArrayInputStream(bytes));
            try (var input = portableFiles.openSource(access(app), portable.ref(), selectedFile.descriptor(), 16)) {
                assertThat(input.readAllBytes()).containsExactly(bytes);
            }
            try (var input = files.openOwnedContentForAccessBounded(resolved.command(), 16)) {
                assertThat(input.readAllBytes()).containsExactly(bytes);
            }
            var administratorRoles = jdbc.queryForList("select id from sys_role where tenant_id=1 and role_code='SUPER_ADMIN' and status='ACTIVE'", Long.class);
            assertThat(administratorRoles).isNotEmpty();
            for (var roleId : administratorRoles) {
                var readPermission = jdbc.queryForObject("select id from sys_permission where permission_code='notification:message:read'", Long.class);
                jdbc.update("insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at) values(?,1,?,?,now()) on conflict do nothing",
                        IdWorker.getId(), roleId, readPermission);
            }
            try (var input = files.openOwnedContentForAccessBounded(resolved.command(), 16)) {
                assertThat(input.read()).isEqualTo(1);
                jdbc.update("update sys_role set role_code='MESSAGE_READER' where tenant_id=1 and role_code='SUPER_ADMIN'");
                try {
                    assertThat(templates.export(caller, owner, definition.templateCode(), published.id()).template().id()).isEqualTo(published.id());
                    assertThat(input.readAllBytes()).containsExactly((byte) 2, (byte) 3, (byte) 4);
                } finally {
                    for (var roleId : administratorRoles) jdbc.update("update sys_role set role_code='SUPER_ADMIN' where id=?", roleId);
                }
            }
            assertThatThrownBy(() -> files.resolveOwnedContentAccess(context(app == 1 ? 2 : 1), fileCode, expected, java.util.Set.of("application/pdf")))
                    .isInstanceOf(io.saasforge.file.application.FileAccessDeniedException.class);
            assertThatThrownBy(() -> files.resolveOwnedContentAccess(caller, fileCode,
                    new io.saasforge.file.application.ExpectedFileBinding("message_template", published.id().toString(), "email_inline_image"),
                    java.util.Set.of("application/pdf"))).isInstanceOf(io.saasforge.file.application.FileAccessDeniedException.class);
            try (var input = files.openOwnedContentForAccessBounded(resolved.command(), 16)) {
                assertThat(input.read()).isEqualTo(1);
                fileRepository.saveBinding(binding.unbind(io.saasforge.file.domain.FileActorType.SYS_USER, 1L, null, java.time.Instant.now()));
                assertThatThrownBy(input::readAllBytes).isInstanceOf(io.saasforge.file.application.FileAccessDeniedException.class);
            }
            assertThatThrownBy(() -> files.describeOwnedContentAccess(resolved.command())).isInstanceOf(io.saasforge.file.application.FileAccessDeniedException.class);
        }
    }

    @Autowired io.saasforge.metadatarelease.port.ReleasePromotionRepository receptions;
    @Autowired io.saasforge.metadatarelease.core.ReleaseAttachmentService attachments;
    @Autowired io.saasforge.notification.port.MessageInstallationRepository templatePublications;
    @Autowired io.saasforge.metadatarelease.port.ReleaseAttachmentRepository attachmentsRepository;

    @ParameterizedTest @ValueSource(longs = {1, 2})
    void staticTargetPublishesExactMaterialAndNativeBindingAtomicallyAcrossOwners(long app) throws Exception {
        registerFileTenant(app, 970753L);
        var objects = new java.util.HashMap<String, byte[]>();
        org.mockito.Mockito.doAnswer(call -> {
            var request = call.getArgument(0, io.saasforge.file.port.PutObjectRequest.class);
            try (var input = request.inputStream()) { objects.put(request.objectKey(), input.readAllBytes()); }
            return null;
        }).when(storage).putObject(org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.when(storage.openObjectBounded(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyInt()))
                .thenAnswer(call -> new java.io.ByteArrayInputStream(objects.get(call.getArgument(0, String.class))));
        for (var owner : List.of(new NativeMetadataOwner(MetadataScope.APP, app, null), new NativeMetadataOwner(MetadataScope.TENANT, app, 970753L))) {
            var original = context(app); var access = access(app); var bytes = new byte[] {1, 2, 3, 4};
            var descriptor = new io.saasforge.metadatarelease.core.model.PortableAttachment("guide", "EMAIL_ATTACHMENT", "guide.pdf", "application/pdf",
                    bytes.length, io.saasforge.common.crypto.Sha256Digests.bytes(bytes));
            var codec = new io.saasforge.metadatarelease.core.json.PortableArtifactJson();
            var code = "material-template-" + IdWorker.getId();
            var key = new io.saasforge.metadatarelease.core.model.ArtifactKey("MESSAGE_TEMPLATE", owner.scope().name(), original.appCode(),
                    owner.tenantId() == null ? null : "metadata-tenant-970753", code);
            String payload = "{}"; var descriptors = List.of(descriptor);
            var digest = codec.artifactDigest(key, "message-file-source", "1", 1, payload, List.of(), List.of(), List.of(), descriptors);
            var artifact = new io.saasforge.metadatarelease.core.model.PortableArtifact(
                    new io.saasforge.metadatarelease.core.model.ArtifactRef(key, "message-file-source", "1", digest), 1, payload,
                    List.of(), List.of(), List.of(), descriptors);
            var roots = List.of(artifact.ref()); var bundleKey = "message-file-bundle-" + IdWorker.getId();
            var bundle = new io.saasforge.metadatarelease.core.model.ReleaseBundle(2, bundleKey, roots, List.of(artifact),
                    codec.digestValue(java.util.Map.of("schemaVersion", 2, "originBundleKey", bundleKey, "roots", roots, "artifacts", List.of(artifact))));
            // Native integration fixture: actual reception repository, without admitting the unfinished type to the runtime registry.
            var receipt = transactions.execute(status -> receptions.receive(access, receptions.resolveOrigin(access, "message-file-source"), bundle, bundleKey, "native-test"));
            attachments.receive(access, receipt.installationId(), digest, "guide", new java.io.ByteArrayInputStream(bytes));
            var target = attachments.materialize(access, receipt.installationId(), digest, "guide", owner);
            jdbc.update("update metadata_release_installation set state='INSTALLING',plan_revision=1,version_no=version_no+1 where app_id=? and id=?", app, receipt.installationId());
            var material = io.saasforge.metadatarelease.core.model.InstallationMaterial.create(IdWorker.getId(), app, original.tenantId(), receipt.installationId(), 1,
                    artifact, owner, java.util.Map.of(), java.util.Map.of(), java.util.Map.of("guide", target), access.actor(), access.actor(), java.time.Instant.now());
            transactions.executeWithoutResult(status -> installationMaterials.create(material,
                    io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL));
            var definition = new MessageTemplateDefinition(code, "Installed guide", List.of(MessageChannel.EMAIL), MessageType.OPERATIONS,
                    MessageContentFormat.PLAIN_TEXT, "zh-CN", "Subject", "Body", null, "{}",
                    "{\"email\":{\"attachments\":[{\"source\":\"STATIC_FILE\",\"fileCode\":\"" + target.fileCode() + "\"}]}}");
            var materialScope = io.saasforge.metadatarelease.port.InstallationMaterialRepository.Scope.of(material);
            assertThat(installationMaterials.findByNativeReference(materialScope, material.nativeReference())).contains(material);
            assertThat(installationMaterials.findByNativeReference(new io.saasforge.metadatarelease.port.InstallationMaterialRepository.Scope(
                    app == 1 ? 2L : 1L, original.tenantId(), receipt.installationId(), 1), material.nativeReference())).isEmpty();
            assertThat(installationMaterials.findByNativeReference(new io.saasforge.metadatarelease.port.InstallationMaterialRepository.Scope(
                    app, 970753L, receipt.installationId(), 1), material.nativeReference())).isEmpty();
            org.mockito.Mockito.clearInvocations(storage);
            var prepared = templates.prepare(original, owner, material.nativeReference(), definition);
            var before = templates.inspect(original, prepared);
            var applied = transactions.execute(status -> templates.publish(original, prepared, before));
            org.mockito.Mockito.verifyNoInteractions(storage);
            var bound = fileRepository.findOwnedMetadataBindings(app, target.fileCode(), "message_template", applied.published().id().toString(), "email_attachment");
            assertThat(bound).hasSize(1);
            assertThat(bound.getFirst().tenantId()).isEqualTo(target.tenantId());
            assertThat(bound.getFirst().boundById()).isEqualTo(1L);
            var source = files.resolveOwnedContentAccess(original, target.fileCode(), new io.saasforge.file.application.ExpectedFileBinding(
                    "message_template", applied.published().id().toString(), "email_attachment"), java.util.Set.of("application/pdf"));
            assertThat(source.command().context()).isSameAs(original);
            try (var input = files.openOwnedContentForAccessBounded(source.command(), 16)) { assertThat(input.readAllBytes()).containsExactly(bytes); }
            var restored = transactions.execute(status -> templates.restore(original, applied, applied.after()));
            assertThat(restored.projection()).isEqualTo(before.projection());
            assertThat(files.resolveOwnedContentAccess(original, target.fileCode(), source.command().expectedBinding(), java.util.Set.of("application/pdf")))
                    .isNotNull();
            var retained = templates.inspect(original, prepared);
            var privateBinding = fileRepository.findBindingsByFileId(target.tenantId(), app, target.fileId()).stream()
                    .filter(value -> value.matchesRole(io.saasforge.app.metadatarelease.adapter.file.ReleaseAttachmentFileMutationGuard.BIZ_TYPE,
                            attachmentsRepository.find(new io.saasforge.metadatarelease.core.model.AttachmentTransfer.Key(app, receipt.installationId(), digest, "guide",
                                    io.saasforge.metadatarelease.core.model.AttachmentTransfer.Purpose.MATERIALIZED, owner), false).orElseThrow().id().toString(),
                            io.saasforge.app.metadatarelease.adapter.file.ReleaseAttachmentFileMutationGuard.ROLE)).findFirst().orElseThrow();
            transactions.executeWithoutResult(status -> fileRepository.saveBinding(privateBinding.unbind(io.saasforge.file.domain.FileActorType.SYS_USER,
                    1L, null, java.time.Instant.now())));
            assertThatThrownBy(() -> transactions.execute(status -> templates.publish(original, prepared, retained))).isInstanceOf(RuntimeException.class);
            assertThat(templates.inspect(original, prepared)).isEqualTo(retained);
        }
    }

    @ParameterizedTest @ValueSource(longs = {1, 2})
    void nativeRepositoryCannotCommitStaticInstallationWithoutExactMaterialAndRoleBinding(long app) {
        var original = context(app); var owner = new NativeMetadataOwner(MetadataScope.APP, app, null);
        for (var configuration : List.of(
                "{\"email\":{\"attachments\":[{\"source\":\"STATIC_FILE\",\"fileCode\":\"UNBOUND\"}]}}",
                "{\"email\":{\"attachments\":[{\"source\":\"static_file\",\"fileCode\":\"UNBOUND\"}]}}",
                "{\"email\":{\"signature\":{\"mode\":\"template_custom\",\"contentTemplate\":\"Signature\",\"inlineImages\":[{\"cid\":\"logo\",\"fileCode\":\"UNBOUND\"}]}}}")) {
        var definition = new MessageTemplateDefinition("unbound-template-" + IdWorker.getId(), "Invalid installation", List.of(MessageChannel.EMAIL),
                MessageType.OPERATIONS, MessageContentFormat.PLAIN_TEXT, "zh-CN", "Subject", "Body", null, "{}",
                configuration);
        var published = io.saasforge.notification.domain.MessageTemplate.installedPublication(IdWorker.getId(), app, null, 1, definition,
                1L, java.time.Instant.now());
        var before = new io.saasforge.notification.domain.MessageTemplatePublicationState(null, null, List.of(),
                new io.saasforge.notification.domain.MessageTemplatePublicationState.Projection(List.of(), java.util.Map.of()));
        var fact = new io.saasforge.notification.port.MessageInstallationRepository.TemplatePublication(owner,
                new NativeInstallationReference(IdWorker.getId(), 1, "e".repeat(64)), published.id(), templates.stateDigest(before), before.projection(),
                1L, app, original.tenantId(), published.publishedAt());
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            notifications.insertInstalledTemplatePublication(published); templatePublications.recordTemplatePublication(fact, published);
        })).isInstanceOf(RuntimeException.class);
        assertThat(notifications.findTemplateIdentity(app, published.id())).isEmpty();
        }
    }

    private void registerFileTenant(long app, long tenantId) {
        jdbc.update("insert into sys_tenant(id,tenant_code,tenant_name,tenant_type,status,isolation_mode,created_at,updated_at)"
                + " values(?,?,'Metadata Tenant','ORGANIZATION','ACTIVE','SHARED_SCHEMA',now(),now()) on conflict do nothing", tenantId, "metadata-tenant-" + tenantId);
        jdbc.update("insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at) values(?,1,?,'ACTIVE',now(),now()) on conflict do nothing",
                tenantId + 1_000_000L, tenantId);
        jdbc.update("insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)"
                + " values(?,?,?,'ACTIVE',now(),now(),now()) on conflict do nothing", tenantId + app * 2_000_000L, tenantId, app);
        long roleId = tenantId + 10_000_000L;
        jdbc.update("insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at)"
                + " values(?,?,'MESSAGE_SOURCE_EDITOR','Message Editor','INTERNAL','ACTIVE',now(),now()) on conflict do nothing", roleId, tenantId);
        jdbc.update("insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values(?,?,1,?,now()) on conflict do nothing",
                tenantId + 11_000_000L, tenantId, roleId);
        for (var permission : java.util.List.of("notification:message:read", "notification:message:manage")) {
            var id = jdbc.queryForObject("select id from sys_permission where permission_code=?", Long.class, permission);
            jdbc.update("insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at) values(?,?,?,?,now()) on conflict do nothing",
                    IdWorker.getId(), tenantId, roleId, id);
        }
    }

    @ParameterizedTest @ValueSource(longs = {1, 2})
    void actualTemplateAssemblyUsesFreshIamForPreparationPublicationSourceAndRestoration(long app) {
        var caller = context(app);
        var owner = new NativeMetadataOwner(MetadataScope.APP, app, null);
        var definition = new MessageTemplateDefinition("app-template-" + IdWorker.getId(), "完整模板",
                List.of(MessageChannel.INBOX, MessageChannel.EMAIL), MessageType.OPERATIONS, MessageContentFormat.PLAIN_TEXT, "zh-CN",
                "主题", "完整内容", null, "{}", "{}");
        var prepared = templates.prepare(caller, owner, new NativeInstallationReference(IdWorker.getId(), 1, "e".repeat(64)), definition);
        var before = templates.inspect(caller, prepared);
        assertThat(before.latest()).isNull();
        assertThat(before.identityId()).isNull();
        var applied = transactions.execute(status -> templates.publish(caller, prepared, before));
        assertThat(applied.after().identityId()).isEqualTo(applied.published().id());
        assertThat(applied.published().createdBy()).isEqualTo(1L);
        assertThat(applied.published().publishedBy()).isEqualTo(1L);
        assertThat(templates.export(caller, owner, definition.templateCode(), applied.published().id()).definition()).isEqualTo(prepared.definition());
        assertThatThrownBy(() -> templates.inspect(context(app == 1 ? 2 : 1), prepared)).isInstanceOf(RuntimeException.class);
        jdbc.update("update sys_user set status='DISABLED',updated_by_type='SYSTEM',updated_by_id=null,updated_execution_reference='test:MessageTemplateOwnedApplicationPostgresTest',updated_at=now(),version_no=version_no+1 where id=1 and status<>'DISABLED'");
        try {
            assertThatThrownBy(() -> templates.export(caller, owner, definition.templateCode(), applied.published().id())).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> transactions.execute(status -> templates.restore(caller, applied, applied.after()))).isInstanceOf(RuntimeException.class);
        } finally { jdbc.update("update sys_user set status='ACTIVE',updated_by_type='SYSTEM',updated_by_id=null,updated_execution_reference='test:MessageTemplateOwnedApplicationPostgresTest',updated_at=now(),version_no=version_no+1 where id=1 and status<>'ACTIVE'"); }
        var restored = transactions.execute(status -> templates.restore(caller, applied, applied.after()));
        assertThat(restored.projection()).isEqualTo(before.projection());
        assertThat(restored.identityId()).isEqualTo(applied.published().id());
        var secondPrepared = templates.prepare(caller, owner, new NativeInstallationReference(IdWorker.getId(), 1, "f".repeat(64)), definition);
        var second = transactions.execute(status -> templates.publish(caller, secondPrepared, restored));
        assertThat(second.published().id()).isNotEqualTo(applied.published().id());
        assertThat(second.after().identityId()).isEqualTo(applied.published().id());
        assertThat(second.after().latest().id()).isEqualTo(second.published().id());
        var secondRestored = transactions.execute(status -> templates.restore(caller, second, second.after()));
        assertThat(secondRestored.identityId()).isEqualTo(applied.published().id());
        assertThat(secondRestored.projection()).isEqualTo(before.projection());
        assertThat(templates.export(caller, owner, definition.templateCode(), applied.published().id()).template().status()).isEqualTo(MessageTemplateStatus.ARCHIVED);
        assertThat(jdbc.queryForObject("select entry_tenant_id from message_template_installation_publication where template_id=?", Long.class, applied.published().id())).isEqualTo(1L);
    }
}

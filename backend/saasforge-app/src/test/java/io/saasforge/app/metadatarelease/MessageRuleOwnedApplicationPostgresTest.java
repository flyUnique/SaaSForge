package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import io.saasforge.app.metadatarelease.adapter.MessageTemplateMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.MessageTemplatePortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.MessageTemplateReleaseContracts;
import io.saasforge.app.metadatarelease.adapter.MessageRuleMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.MessageRulePortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.MessageRuleReleaseContent;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.CapabilityRequirement;
import io.saasforge.metadatarelease.core.model.ReleaseBundle;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstallInput;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.port.MetadataContributor;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation;
import io.saasforge.notification.application.release.MessageRulePortableContent;
import io.saasforge.notification.application.release.MessageRuleCapabilityCatalog;
import io.saasforge.notification.application.release.MessageTemplatePortableContent;
import io.saasforge.notification.domain.MessageTemplateDefinition;
import java.util.Map;
import java.util.Optional;

import io.saasforge.event.catalog.EventCatalog;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatachange.application.OwnedMetadataChangeService;
import io.saasforge.notification.adapter.metadata.MessageEventRuleMetadataSchema.Content;
import io.saasforge.notification.application.MessageEventRuleInstallationService;
import io.saasforge.notification.application.MessageRuleTemplateLookup;
import io.saasforge.notification.application.TemplateBinding;
import io.saasforge.notification.application.TemplateBindingJsonCodec;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.MessageEventRuleStatus;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.port.NotificationRepository;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Full application assembly with real IAM and native PostgreSQL publication/restoration. */
class MessageRuleOwnedApplicationPostgresTest extends MetadataApplicationPostgresFixture {
    @Autowired MessageEventRuleInstallationService rules;
    @Autowired OwnedMetadataChangeService ownedHistory;
    @Autowired EventCatalog events;
    @Autowired NotificationRepository notifications;
    @Autowired io.saasforge.notification.application.MessageTemplateInstallationService templates;
    @Autowired io.saasforge.iam.application.IamAuthenticationService authentication;
    @Autowired io.saasforge.file.application.FileApplicationService files;
    @Autowired io.saasforge.event.action.ActionCatalog actions;
    @Autowired io.saasforge.notification.application.recipient.MessageRecipientStrategyCatalog recipients;
    @Autowired io.saasforge.notification.application.templateroute.MessageTemplateRouteStrategyCatalog routes;
    @Autowired io.saasforge.notification.application.context.NotificationContextEnricherCatalog enrichers;
    @Autowired io.saasforge.notification.application.recipient.bizref.BizReferenceRecipientLookupCatalog lookups;
    @Autowired io.saasforge.metadatarelease.port.ReleasePromotionRepository receptions;
    @Autowired io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort ownedAuthorization;

    @ParameterizedTest @ValueSource(longs = {1, 2})
    void completeRuleContributorPublishesRealHistoryReusesItAndRestoresTrueWithdrawal(long app) {
        var access = access(app); var owner = new NativeMetadataOwner(MetadataScope.APP, app, null);
        var event = events.notificationDefinitions().getFirst(); var code = "portable-rule-" + IdWorker.getId();
        var content = new Content(code, "Complete portable rule", MessageTriggerKey.event(event.eventType(), event.schemaVersion()),
                321, "{}", "[]", "[]", "[]", "{\"rateLimitSeconds\":17}", "{}", null, null, null);
        var json = new io.saasforge.metadatarelease.core.json.PortableArtifactJson();
        var codec = new io.saasforge.notification.application.release.MessageRulePortableContent(List.of());
        var capabilityCatalog = new io.saasforge.notification.application.release.MessageRuleCapabilityCatalog(events, actions, recipients, routes, enrichers, lookups, List.of());
        var portable = codec.export(content).content(); var capabilities = capabilityCatalog.require(content.triggerKey(), portable);
        var key = new io.saasforge.metadatarelease.core.model.ArtifactKey("MESSAGE_EVENT_RULE", "APP", access.appCode(), null, code);
        String payload = json.canonicalJson(new io.saasforge.app.metadatarelease.adapter.MessageRuleReleaseContent(portable, true, java.util.Map.of()));
        String origin = "rule-contributor-source";
        var digest = json.artifactDigest(key, origin, "1", 1, payload, List.of(), List.of(), capabilities, List.of());
        var source = new io.saasforge.metadatarelease.core.model.ArtifactRef(key, origin, "1", digest);
        var artifact = new io.saasforge.metadatarelease.core.model.PortableArtifact(source, 1, payload, List.of(), List.of(), capabilities, List.of());
        var roots = List.of(source); var artifacts = List.of(artifact); String bundleKey = "rule-contributor-" + IdWorker.getId();
        var bundle = new io.saasforge.metadatarelease.core.model.ReleaseBundle(2, bundleKey, roots, artifacts,
                json.digestValue(java.util.Map.of("schemaVersion", 2, "originBundleKey", bundleKey, "roots", roots, "artifacts", artifacts)));
        var receipt = transactions.execute(status -> receptions.receive(access, receptions.resolveOrigin(access, origin), bundle, bundleKey, "native rule verification"));
        jdbc.update("update metadata_release_installation set state='INSTALLING',plan_revision=1,version_no=version_no+1 where app_id=? and id=?", app, receipt.installationId());
        var material = io.saasforge.metadatarelease.core.model.InstallationMaterial.create(IdWorker.getId(), app, access.operationTenantId(), receipt.installationId(), 1,
                artifact, owner, java.util.Map.of(), java.util.Map.of(), java.util.Map.of(), access.actor(), access.actor(), java.time.Instant.now());
        transactions.executeWithoutResult(status -> installationMaterials.create(material, io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL));
        var childTemplates = org.mockito.Mockito.mock(io.saasforge.app.metadatarelease.adapter.MessageTemplateMetadataContributor.class);
        var contributor = new io.saasforge.app.metadatarelease.adapter.MessageRuleMetadataContributor(rules,
                new io.saasforge.notification.adapter.metadata.MessageEventRuleMetadataSchema(new io.saasforge.metadatachange.core.MetadataSnapshotCodec()), childTemplates,
                org.mockito.Mockito.mock(io.saasforge.app.metadatarelease.adapter.MessageRulePortableArtifactExporter.class), installationMaterials, codec, capabilityCatalog,
                List.of(), ownedAuthorization, json, new tools.jackson.databind.json.JsonMapper(), java.time.Clock.systemUTC());
        var prepared = contributor.prepare(new io.saasforge.metadatarelease.core.model.InstallScope(access, receipt.installationId(), 1),
                new io.saasforge.metadatarelease.core.model.InstallInput(material, java.util.Optional.empty()));
        assertThat(prepared.state(java.time.Instant.now())).isEqualTo(io.saasforge.metadatarelease.core.model.PreparationState.READY);
        transactions.executeWithoutResult(status -> installationMaterials.recordPreparation(prepared, access.actor(), java.time.Instant.now()));
        var plan = contributor.preview(access, receipt.installationId(), prepared, java.util.Map.of());
        assertThat(plan.action()).isEqualTo(io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action.PUBLISH);
        var applied = transactions.execute(status -> contributor.apply(access, receipt.installationId(), plan, contributor.lockHead(access, plan), java.util.Map.of()));
        var finalView = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView(
                io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.APPLY, java.util.Map.of(source, plan), java.util.Map.of(),
                java.util.Map.of(source, applied.nativeVersion()), java.util.Map.of(plan.key(), applied.after()));
        assertThat(contributor.validateFinalState(access, finalView).valid()).isTrue();
        var reuse = contributor.preview(access, receipt.installationId(), prepared, java.util.Map.of());
        assertThat(reuse.action()).isEqualTo(io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action.REUSE);
        var reused = transactions.execute(status -> contributor.apply(access, receipt.installationId(), reuse, contributor.lockHead(access, reuse), java.util.Map.of()));
        assertThat(reused.nativeVersion()).isEqualTo(applied.nativeVersion());
        assertThat(reused.before()).isEqualTo(reused.after());
        var revert = contributor.previewRevert(access, applied, applied.after(), java.util.Map.of(), java.util.Map.of());
        var restored = transactions.execute(status -> contributor.revert(access, receipt.installationId(), revert, contributor.lockRevertHead(access, revert), java.util.Map.of()));
        assertThat(notifications.findExactEventRuleByCode(app, null, code).orElseThrow().status()).isEqualTo(MessageEventRuleStatus.WITHDRAWN);
        assertThat(((io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead) restored.after()).resourceId()).isEqualTo(applied.nativeVersion().resourceId());
        var revertView = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView(
                io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.REVERT, java.util.Map.of(), java.util.Map.of(source, revert),
                java.util.Map.of(source, restored.nativeVersion()), java.util.Map.of(plan.key(), restored.after()));
        assertThat(contributor.validateFinalState(access, revertView).valid()).isTrue();
        assertThatThrownBy(() -> contributor.inspectHead(access(app == 1 ? 2 : 1), plan)).isInstanceOf(RuntimeException.class);
        org.mockito.Mockito.verifyNoInteractions(childTemplates);
    }

    @Autowired io.saasforge.notification.port.NotificationProviderBindingCatalog providerCatalog;
    @Autowired io.saasforge.notification.port.NotificationTemplateReferenceCatalog referenceCatalog;
    @Autowired io.saasforge.metadatarelease.core.EnvironmentBindingService environmentBindings;

    @ParameterizedTest @ValueSource(longs = {1, 2})
    void completeCoupledGraphRestoresRuleAgainstItsPreviousTemplateAndFinalNativeSelection(long app) {
        var access = access(app); var owner = new NativeMetadataOwner(MetadataScope.APP, app, null);
        var oldEvent = events.notificationDefinitions().getFirst();
        var newEvent = events.notificationDefinitions().stream().filter(event -> event.fields().values().stream().anyMatch(field -> !field.sensitive()
                && field.templateAllowed() && !oldEvent.fields().containsKey(field.fieldName()))).findFirst().orElseThrow();
        var variable = newEvent.fields().values().stream().filter(field -> !field.sensitive() && field.templateAllowed()
                && !oldEvent.fields().containsKey(field.fieldName())).findFirst().orElseThrow();
        String templateCode = "coupled-template-" + IdWorker.getId(); String ruleCode = "coupled-rule-" + IdWorker.getId();
        var oldTemplate = MessageTemplate.draft(IdWorker.getId(), app, null, templateCode, "Original template", MessageChannel.INBOX,
                MessageType.OPERATIONS, MessageContentFormat.PLAIN_TEXT, "zh-CN", 1, null, "Original body", null, "{}", "{}", 1L, Instant.now());
        transactions.executeWithoutResult(status -> { notifications.saveTemplate(oldTemplate); notifications.saveTemplate(oldTemplate.publish(1L, oldTemplate.createdAt())); });
        var bindingJson = new TemplateBindingJsonCodec().serialize(List.of(new TemplateBinding(MessageChannel.INBOX, templateCode, true)));
        var oldContent = new Content(ruleCode, "Original rule", MessageTriggerKey.event(oldEvent.eventType(), oldEvent.schemaVersion()),
                12, "{}", "[]", bindingJson, "[]", "{}", "{}", null, null, null);
        var oldPrepared = rules.prepare(access.securityContext(), owner, new NativeInstallationReference(IdWorker.getId(), 1, "c".repeat(64)),
                oldContent, true, (code, channel) -> MessageRuleTemplateLookup.Content.of(oldTemplate));
        var originalRule = transactions.execute(status -> rules.publish(access.securityContext(), oldPrepared, rules.inspect(access.securityContext(), oldPrepared)));
        var json = new PortableArtifactJson(); String origin = "coupled-message-source";
        var variables = json.canonicalJson(Map.of(variable.fieldName(), Map.of("type", variable.fieldType().name(), "required", false)));
        var definition = new MessageTemplateDefinition(templateCode, "New template", List.of(MessageChannel.INBOX), MessageType.OPERATIONS,
                MessageContentFormat.PLAIN_TEXT, "zh-CN", null, "${" + variable.fieldName() + "}", null, variables, "{}");
        var portableTemplate = new MessageTemplatePortableContent().export(definition).content();
        var templateKey = new ArtifactKey("MESSAGE_TEMPLATE", "APP", access.appCode(), null, templateCode);
        var requirements = MessageTemplateReleaseContracts.requirements(templateKey, origin, "2", definition, portableTemplate);
        var templateArtifact = artifact(json, templateKey, origin, "2", portableTemplate, List.of(), requirements, List.of(MessageTemplateReleaseContracts.renderer()));
        var codec = new MessageRulePortableContent(List.of());
        var nativeCapabilities = new MessageRuleCapabilityCatalog(events, actions, recipients, routes, enrichers, lookups, List.of());
        var newContent = new Content(ruleCode, "New rule", MessageTriggerKey.event(newEvent.eventType(), newEvent.schemaVersion()),
                23, "{}", "[]", bindingJson, "[]", "{}", "{}", null, null, null);
        var portableRule = codec.export(newContent).content();
        var ruleArtifact = artifact(json, new ArtifactKey("MESSAGE_EVENT_RULE", "APP", access.appCode(), null, ruleCode), origin, "2",
                new MessageRuleReleaseContent(portableRule, true, Map.of(portableRule.templates().getFirst().logicalKey(), templateArtifact.ref())),
                List.of(templateArtifact.ref()), List.of(), nativeCapabilities.require(newContent.triggerKey(), portableRule));
        var roots = List.of(ruleArtifact.ref()); var artifacts = List.of(templateArtifact, ruleArtifact); String bundleKey = "coupled-" + IdWorker.getId();
        var bundle = new ReleaseBundle(2, bundleKey, roots, artifacts,
                json.digestValue(Map.of("schemaVersion", 2, "originBundleKey", bundleKey, "roots", roots, "artifacts", artifacts)));
        var receipt = transactions.execute(status -> receptions.receive(access, receptions.resolveOrigin(access, origin), bundle, bundleKey, "coupled native graph"));
        var target = providerCatalog.candidates(access.securityContext(), owner, MessageChannel.INBOX, 0, 20, "").items().getFirst();
        var value = new io.saasforge.metadatarelease.core.model.BindingValue.CodeReference(io.saasforge.metadatarelease.core.model.BindingValue.Kind.MESSAGE_PROVIDER,
                target.owner(), target.code(), target.version());
        var bound = environmentBindings.bind(access, receipt.installationId(), requirements.getFirst().logicalKey(), value, 0).binding();
        jdbc.update("update metadata_release_installation set state='INSTALLING',plan_revision=1,version_no=version_no+1 where app_id=? and id=?", app, receipt.installationId());
        var templateContributor = new MessageTemplateMetadataContributor(templates, new MessageTemplatePortableArtifactExporter(templates, files, authentication, json),
                installationMaterials, providerCatalog, referenceCatalog, ownedAuthorization, json, new tools.jackson.databind.json.JsonMapper(), java.time.Clock.systemUTC());
        var ruleContributor = new MessageRuleMetadataContributor(rules,
                new io.saasforge.notification.adapter.metadata.MessageEventRuleMetadataSchema(new io.saasforge.metadatachange.core.MetadataSnapshotCodec()),
                templateContributor, org.mockito.Mockito.mock(MessageRulePortableArtifactExporter.class), installationMaterials, codec, nativeCapabilities,
                List.of(), ownedAuthorization, json, new tools.jackson.databind.json.JsonMapper(), java.time.Clock.systemUTC());
        var templatePrepared = stage(access, receipt.installationId(), owner, templateArtifact, Map.of(), Map.of(bound.logicalKey(), bound), templateContributor);
        var rulePrepared = stage(access, receipt.installationId(), owner, ruleArtifact, Map.of(templateArtifact.ref(), templatePrepared.reference()), Map.of(), ruleContributor);
        var templatePlan = templateContributor.preview(access, receipt.installationId(), templatePrepared, Map.of());
        var rulePlan = ruleContributor.preview(access, receipt.installationId(), rulePrepared, Map.of(templateArtifact.ref(), templatePlan));
        assertThat(rulePlan.findings()).isEmpty();
        var applied = transactions.execute(status -> {
            var child = templateContributor.apply(access, receipt.installationId(), templatePlan, templateContributor.lockHead(access, templatePlan), Map.of());
            var root = ruleContributor.apply(access, receipt.installationId(), rulePlan, ruleContributor.lockHead(access, rulePlan), Map.of(templateArtifact.ref(), child.nativeVersion()));
            return List.of(child, root);
        });
        var finalView = new ApplicationView(Operation.APPLY, Map.of(templateArtifact.ref(), templatePlan, ruleArtifact.ref(), rulePlan), Map.of(),
                Map.of(templateArtifact.ref(), applied.getFirst().nativeVersion(), ruleArtifact.ref(), applied.getLast().nativeVersion()),
                Map.of(templatePlan.key(), applied.getFirst().after(), rulePlan.key(), applied.getLast().after()));
        assertThat(templateContributor.validateFinalState(access, finalView).valid()).isTrue();
        assertThat(ruleContributor.validateFinalState(access, finalView).valid()).isTrue();
        var templateRevert = templateContributor.previewRevert(access, applied.getFirst(), applied.getFirst().after(), Map.of(), java.util.Map.of());
        var ruleRevert = ruleContributor.previewRevert(access, applied.getLast(), applied.getLast().after(), Map.of(templateArtifact.ref(), templateRevert), java.util.Map.of());
        assertThat(ruleRevert.restoredDependencies()).singleElement().satisfies(dependency -> assertThat(dependency.versionId()).isEqualTo(oldTemplate.id()));
        assertThat(new io.saasforge.metadatarelease.core.application.MetadataRevertPlanner().order(List.of(ruleRevert, templateRevert)))
                .containsExactly(templateRevert, ruleRevert);
        var restored = transactions.execute(status -> {
            var child = templateContributor.revert(access, receipt.installationId(), templateRevert, templateContributor.lockRevertHead(access, templateRevert), Map.of());
            var root = ruleContributor.revert(access, receipt.installationId(), ruleRevert, ruleContributor.lockRevertHead(access, ruleRevert), Map.of(templateArtifact.ref(), child.nativeVersion()));
            return List.of(child, root);
        });
        var revertView = new ApplicationView(Operation.REVERT, Map.of(), Map.of(templateArtifact.ref(), templateRevert, ruleArtifact.ref(), ruleRevert),
                Map.of(templateArtifact.ref(), restored.getFirst().nativeVersion(), ruleArtifact.ref(), restored.getLast().nativeVersion()),
                Map.of(templatePlan.key(), restored.getFirst().after(), rulePlan.key(), restored.getLast().after()));
        assertThat(templateContributor.validateFinalState(access, revertView).valid()).isTrue();
        assertThat(ruleContributor.validateFinalState(access, revertView).valid()).isTrue();
        assertThat(templates.exportSelected(access.securityContext(), owner, templateCode, MessageChannel.INBOX).template().id()).isEqualTo(oldTemplate.id());
        assertThat(rules.inspect(access.securityContext(), oldPrepared).publication().publishedRevisionId()).isEqualTo(originalRule.revisionId());
    }

    private PreparedArtifact stage(ReleaseAccess access, Long installation, NativeMetadataOwner owner, PortableArtifact artifact,
            Map<ArtifactRef, PreparedArtifact.Reference> dependencies, Map<String, BindingSnapshot> bindings, MetadataContributor contributor) {
        var material = InstallationMaterial.create(IdWorker.getId(), access.appId(), access.operationTenantId(), installation, 1, artifact, owner,
                dependencies, bindings, Map.of(), access.actor(), access.actor(), Instant.now());
        transactions.executeWithoutResult(status -> installationMaterials.create(material, contributor.descriptor().preparationMode()));
        var prepared = contributor.prepare(new InstallScope(access, installation, 1), new InstallInput(material, Optional.empty()));
        assertThat(prepared.validation().valid()).isTrue();
        transactions.executeWithoutResult(status -> installationMaterials.recordPreparation(prepared, access.actor(), Instant.now()));
        return prepared;
    }

    private static PortableArtifact artifact(PortableArtifactJson json, ArtifactKey key, String origin, String version, Object content,
            List<ArtifactRef> dependencies, List<EnvironmentRequirement> requirements, List<CapabilityRequirement> capabilities) {
        String payload = json.canonicalJson(content);
        return new PortableArtifact(new ArtifactRef(key, origin, version, json.artifactDigest(key, origin, version, 1, payload, dependencies, requirements, capabilities, List.of())),
                1, payload, dependencies, requirements, capabilities, List.of());
    }

    @ParameterizedTest @ValueSource(longs = {1, 2})
    void appOwnedRuleCanValidateAndPublishAgainstItsExactAppTemplate(long app) {
        var caller = context(app);
        var event = events.notificationDefinitions().getFirst();
        String templateCode = "owned-template-" + IdWorker.getId();
        var now = Instant.parse("2026-10-05T00:00:00Z");
        var draft = MessageTemplate.draft(IdWorker.getId(), app, null, templateCode, "共享模板", MessageChannel.INBOX,
                MessageType.OPERATIONS, MessageContentFormat.PLAIN_TEXT, "zh-CN", 1, null, "完整内容", null, "{}", "{}", 1L, now);
        transactions.executeWithoutResult(status -> { notifications.saveTemplate(draft); notifications.saveTemplate(draft.publish(1L, now)); });
        for (Long ownerTenant : Arrays.asList(null, 1L)) {
            var content = new Content("template-rule-" + IdWorker.getId(), "模板规则",
                    MessageTriggerKey.event(event.eventType(), event.schemaVersion()), 0, "{}", "[]",
                    new TemplateBindingJsonCodec().serialize(List.of(new TemplateBinding(MessageChannel.INBOX, templateCode, true))),
                    "[]", "{}", "{}", null, null, null);
            var owner = new NativeMetadataOwner(ownerTenant == null ? MetadataScope.APP : MetadataScope.TENANT, app, ownerTenant);
            assertThat(templates.exportSelected(caller, owner, templateCode, MessageChannel.INBOX).template().id()).isEqualTo(draft.id());
            assertThatThrownBy(() -> templates.exportSelected(context(app == 1 ? 2 : 1), owner, templateCode, MessageChannel.INBOX)).isInstanceOf(RuntimeException.class);
            var prepared = rules.prepare(caller, owner, new NativeInstallationReference(IdWorker.getId(), 1, "b".repeat(64)), content, true,
                    (code, channel) -> { assertThat(code).isEqualTo(templateCode); return MessageRuleTemplateLookup.Content.of(draft); });
            var applied = transactions.execute(status -> rules.publish(caller, prepared, rules.inspect(caller, prepared)));
            assertThat(applied.after().runtime().status()).isEqualTo(MessageEventRuleStatus.ENABLED);
            assertThatThrownBy(() -> rules.inspect(context(app == 1 ? 2 : 1), prepared)).isInstanceOf(RuntimeException.class);
            var json = new io.saasforge.metadatarelease.core.json.PortableArtifactJson();
            var templateExporter = new io.saasforge.app.metadatarelease.adapter.MessageTemplatePortableArtifactExporter(templates, files, authentication, json);
            var codec = new io.saasforge.notification.application.release.MessageRulePortableContent(List.of());
            var capabilities = new io.saasforge.notification.application.release.MessageRuleCapabilityCatalog(events, actions, recipients, routes, enrichers, lookups, List.of());
            var exporter = new io.saasforge.app.metadatarelease.adapter.MessageRulePortableArtifactExporter(rules, templates, templateExporter, authentication, codec, capabilities, json);
            var key = new io.saasforge.metadatarelease.core.model.ArtifactKey("MESSAGE_EVENT_RULE", owner.scope().name(), caller.appCode(), owner.tenantId() == null ? null : caller.tenantContext().tenantCode(), content.ruleCode());
            var artifact = exporter.export(access(app), new io.saasforge.metadatarelease.core.model.ExportRequest(key, applied.revisionId(), "message-source"));
            assertThat(artifact.dependencies()).hasSize(1);
            assertThat(artifact.dependencies().getFirst().key().metadataScope()).isEqualTo("APP");
            assertThat(artifact.dependencies().getFirst().key().resourceCode()).isEqualTo(templateCode);
            assertThat(artifact.payloadJson()).contains("模板规则", "template.0");
            assertThat(exporter.exportDependency(access(app), artifact.ref())).isEqualTo(artifact);
        }
    }

    @ParameterizedTest @ValueSource(longs = {1, 2})
    void ownedRuleUsesTheRealAuthorityAndKeepsItsQualifiedHistory(long app) {
        var caller = context(app);
        var event = events.notificationDefinitions().getFirst();
        String code = "owned-rule-" + IdWorker.getId();
        var content = new Content(code, "完整通知规则", MessageTriggerKey.event(event.eventType(), event.schemaVersion()),
                7, "{}", "[]", "[]", "[]", "{\"rateLimitSeconds\":17}", "{}", null, null, null);
        var owner = new NativeMetadataOwner(MetadataScope.APP, app, null);
        var reference = new NativeInstallationReference(IdWorker.getId(), 1, "a".repeat(64));
        var prepared = rules.prepare(caller, owner, reference, content, true, (name, channel) -> { throw new AssertionError(); });
        var before = rules.inspect(caller, prepared);
        assertThat(before.runtime()).isNull();
        var applied = transactions.execute(status -> rules.publish(caller, prepared, before));
        assertThat(applied.after().runtime().status()).isEqualTo(MessageEventRuleStatus.ENABLED);
        assertThat(rules.export(caller, owner, code, applied.revisionId()).revision().changedBy()).isEqualTo(1L);
        var sourceVersion = rules.export(caller, owner, code, applied.revisionId()).revision().versionNo();
        assertThat(rules.exportVersion(caller, owner, code, sourceVersion).revision().id()).isEqualTo(applied.revisionId());
        assertThatThrownBy(() -> rules.exportVersion(context(app == 1 ? 2 : 1), owner, code, sourceVersion)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> rules.inspect(context(app == 1 ? 2 : 1), prepared)).isInstanceOf(RuntimeException.class);
        jdbc.update("update sys_user set status='DISABLED',updated_by_type='SYSTEM',updated_by_id=null,updated_execution_reference='test:MessageRuleOwnedApplicationPostgresTest',updated_at=now(),version_no=version_no+1 where id=1 and status<>'DISABLED'");
        try {
            assertThatThrownBy(() -> rules.inspect(caller, prepared)).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> transactions.execute(status -> rules.restore(caller, applied, applied.after())))
                    .isInstanceOf(RuntimeException.class);
        } finally { jdbc.update("update sys_user set status='ACTIVE',updated_by_type='SYSTEM',updated_by_id=null,updated_execution_reference='test:MessageRuleOwnedApplicationPostgresTest',updated_at=now(),version_no=version_no+1 where id=1 and status<>'ACTIVE'"); }
        var restored = transactions.execute(status -> rules.restore(caller, applied, applied.after()));
        assertThat(restored.runtime().status()).isEqualTo(MessageEventRuleStatus.WITHDRAWN);
        assertThat(restored.publication().publishedRevisionId()).isNull();
        assertThat(rules.export(caller, owner, code, applied.revisionId()).revision().id()).isEqualTo(applied.revisionId());
        assertThatThrownBy(() -> transactions.execute(status -> rules.restore(caller, applied, restored)))
                .isInstanceOf(RuntimeException.class);
    }
}

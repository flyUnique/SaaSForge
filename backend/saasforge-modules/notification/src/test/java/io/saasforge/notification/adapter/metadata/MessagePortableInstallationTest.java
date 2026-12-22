package io.saasforge.notification.adapter.metadata;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.event.action.ActionCatalog;
import io.saasforge.event.catalog.EventCatalog;
import io.saasforge.event.catalog.EventDefinition;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatachange.application.OwnedMetadataChangeService;
import io.saasforge.metadatachange.core.MetadataResourceRegistry;
import io.saasforge.notification.adapter.persistence.jdbc.JdbcMessageInstallationRepository;
import io.saasforge.notification.application.MessageEventRuleInstallationService;
import io.saasforge.notification.application.MessageRuleValidator;
import io.saasforge.notification.application.TemplateVariableSchemaParser;
import io.saasforge.notification.domain.MessageEventRule;
import io.saasforge.notification.domain.MessageEventRuleStatus;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static io.saasforge.notification.adapter.metadata.MessageEventRulePublicationPostgresTest.CLOCK;
import static io.saasforge.notification.adapter.metadata.MessageEventRulePublicationPostgresTest.jdbc;
import static io.saasforge.notification.adapter.metadata.MessageEventRulePublicationPostgresTest.repository;
import static io.saasforge.notification.adapter.metadata.MessageEventRulePublicationPostgresTest.tx;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MessagePortableInstallationTest {
    @BeforeAll static void setup() throws Exception {
        MessageEventRulePublicationPostgresTest.DB.start();
        MessageEventRulePublicationPostgresTest.setup();
    }
    @AfterAll static void stop() { MessageEventRulePublicationPostgresTest.DB.stop(); }
    @BeforeEach void clear() {
        jdbc.execute("""
                truncate message_template_installation_publication, message_template,
                    message_rule_installation_status, message_event_rule,
                    metadata_installation_selection_action, metadata_publication_action,
                    metadata_publication_head, metadata_resource_revision, metadata_resource_head
                """);
    }

    @ParameterizedTest @ValueSource(longs = {2, 3})
    void preparationIsIsolatedAndWithdrawalRestoresTenantInheritance(long app) {
        var original = context(app, 9L);
        var owner = new NativeMetadataOwner(MetadataScope.TENANT, app, 10L);
        var service = service();
        var authoring = MessageEventRulePublicationPostgresTest.publication;
        var appDefault = tx.execute(s -> authoring.create(original, rule(99L, app, null, "App default")));
        var appHead = authoring.head(original, appDefault);
        tx.executeWithoutResult(s -> authoring.publish(original, appDefault.id(), null, appHead.draftRevisionId(), appHead.draftRevisionId().toString(), row -> { }));
        var content = MessageEventRulePublicationPostgresTest.schema.content(MessageEventRulePublicationPostgresTest.schema.snapshot(rule(100L, app, null, "Imported")));
        var prepared = service.prepare(original, owner, reference(101L), content, true,
                (code, channel) -> { throw new AssertionError("No template lookup for empty bindings"); });
        assertThat(jdbc.queryForObject("select count(*) from metadata_resource_revision", Long.class)).isEqualTo(1L);
        assertThat(repository.findEnabledEventRules(app, 10L, content.triggerKey())).extracting(MessageEventRule::id).containsExactly(99L);
        var before = service.inspect(original, prepared);
        var applied = tx.execute(s -> service.publish(original, prepared, before));
        assertThat(applied.after().runtime().status()).isEqualTo(MessageEventRuleStatus.ENABLED);
        assertThat(applied.after().runtime().tenantId()).isEqualTo(10L);
        assertThat(jdbc.queryForObject("select entry_tenant_id from metadata_resource_revision where id=?", Long.class, applied.revisionId())).isEqualTo(9L);
        var desired = service.restorationProjection(original, prepared, applied.after());
        assertThat(desired.status()).isEqualTo(MessageEventRuleStatus.WITHDRAWN);
        var codec = new tools.jackson.databind.json.JsonMapper();
        MessageEventRuleInstallationService.Projection restoredSelection;
        try { restoredSelection = codec.readValue(codec.writeValueAsString(desired), MessageEventRuleInstallationService.Projection.class); }
        catch (tools.jackson.core.JacksonException failure) { throw new AssertionError(failure); }
        assertThat(restoredSelection).isEqualTo(desired);
        var restored = tx.execute(s -> service.restore(original, prepared, applied.after(), restoredSelection));
        assertThat(restored.publication().publishedRevisionId()).isNull();
        assertThat(restored.runtime().status().name()).isEqualTo("WITHDRAWN");
        assertThat(repository.findEnabledEventRules(app, 10L, content.triggerKey())).extracting(MessageEventRule::id).containsExactly(99L);
        assertThat(repository.findEventRules(app, 10L, null, null, 1, 20)).isEmpty();
        assertThat(repository.findEventRules(app, null, null, null, 1, 20)).extracting(MessageEventRule::id).containsExactly(99L);
        assertThat(repository.findEnabledEventRules(app, 11L, content.triggerKey())).extracting(MessageEventRule::id).containsExactly(99L);
        assertThat(repository.findEnabledEventRules(app == 2 ? 3L : 2L, 10L, content.triggerKey())).isEmpty();
        assertThat(repository.findEventRules(app == 2 ? 3L : 2L, null, null, null, 1, 20)).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from metadata_resource_revision", Long.class)).isEqualTo(2L);
        assertThat(service.export(original, owner, "same", applied.revisionId()).revision().id()).isEqualTo(applied.revisionId());
        assertThatThrownBy(() -> service.inspect(context(app == 2 ? 3L : 2L, 9L), prepared)).isInstanceOf(RuntimeException.class);
        var resumed = tx.execute(s -> authoring.create(context(app, 10L), rule(150L, app, 10L, "New author draft")));
        assertThat(resumed.id()).isEqualTo(applied.after().runtime().id());
        assertThat(resumed.status()).isEqualTo(MessageEventRuleStatus.DRAFT);
        var resumedHead = authoring.head(context(app, 10L), resumed);
        assertThat(resumedHead.draftRevisionId()).isNotNull();
        assertThat(resumedHead.publishedRevisionId()).isNull();
        tx.executeWithoutResult(s -> authoring.publish(context(app, 10L), resumed.id(), 10L,
                resumedHead.draftRevisionId(), resumedHead.draftRevisionId().toString(), row -> { }));
        assertThat(repository.findEnabledEventRules(app, 10L, content.triggerKey())).singleElement()
                .satisfies(value -> assertThat(value.ruleName()).isEqualTo("New author draft"));
    }

    @ParameterizedTest @ValueSource(longs = {2, 3})
    void replacementPreservesAuthorDraftAndRestoresExactPublishedContent(long app) {
        var author = context(app, 10L);
        var original = context(app, 9L);
        var owner = new NativeMetadataOwner(MetadataScope.TENANT, app, 10L);
        var authoring = MessageEventRulePublicationPostgresTest.publication;
        var draft = tx.execute(s -> authoring.create(author, rule(100L, app, 10L, "Original")));
        var head = authoring.head(author, draft);
        var active = tx.execute(s -> authoring.publish(author, draft.id(), draft.tenantId(), head.draftRevisionId(), head.draftRevisionId().toString(), row -> { }));
        var edited = active.update("Author draft", active.triggerKey(), 19, "{}", "[]", "[]", "[]", "{}", null, null, 42L, CLOCK.instant());
        tx.executeWithoutResult(s -> authoring.update(author, edited, authoring.head(author, active).versionNo()));
        var authorDraftId = authoring.head(author, active).draftRevisionId();
        var content = MessageEventRulePublicationPostgresTest.schema.content(MessageEventRulePublicationPostgresTest.schema.snapshot(rule(101L, app, 10L, "Imported complete")));
        var service = service();
        var prepared = service.prepare(original, owner, reference(102L), content, true, (code, channel) -> { throw new AssertionError(); });
        var before = service.inspect(original, prepared);
        var applied = tx.execute(s -> service.publish(original, prepared, before));
        assertThat(applied.after().publication().draftRevisionId()).isEqualTo(authorDraftId);
        assertThat(applied.after().runtime().ruleName()).isEqualTo("Imported complete");
        var restored = tx.execute(s -> service.restore(original, applied, applied.after()));
        assertThat(restored.publication().draftRevisionId()).isEqualTo(authorDraftId);
        assertThat(restored.publication().publishedRevisionId()).isEqualTo(before.publication().publishedRevisionId());
        assertThat(restored.runtime().ruleName()).isEqualTo("Original");
        assertThat(authoring.editable(author, restored.runtime()).ruleName()).isEqualTo("Author draft");
        assertThat(jdbc.queryForObject("select count(*) from metadata_resource_revision", Long.class)).isEqualTo(3L);
    }

    @ParameterizedTest @ValueSource(longs = {2, 3})
    void restoringAnUnpublishedAuthorDraftRestoresItsActualNativeContent(long app) {
        var author = context(app, 10L); var original = context(app, 9L);
        var owner = new NativeMetadataOwner(MetadataScope.TENANT, app, 10L);
        var authoring = MessageEventRulePublicationPostgresTest.publication;
        var draft = tx.execute(status -> authoring.create(author, rule(401L, app, 10L, "Unpublished author content")));
        assertThat(draft.status()).isEqualTo(MessageEventRuleStatus.DRAFT);
        var content = MessageEventRulePublicationPostgresTest.schema.content(MessageEventRulePublicationPostgresTest.schema.snapshot(
                rule(402L, app, 10L, "Installed content")));
        var service = service();
        var prepared = service.prepare(original, owner, reference(403L), content, true, (code, channel) -> { throw new AssertionError(); });
        var before = service.inspect(original, prepared);
        var applied = tx.execute(status -> service.publish(original, prepared, before));
        var desired = before.projection();
        var invalid = new MessageEventRuleInstallationService.Projection(desired.ruleId(), desired.headId(), desired.authoredDraftRevisionId(),
                applied.revisionId(), desired.status());
        assertThatThrownBy(() -> service.validateRestoration(original, prepared, applied.after(), invalid)).isInstanceOf(RuntimeException.class);
        var restored = tx.execute(status -> service.restore(original, prepared, applied.after(), desired));
        assertThat(restored.runtime().status()).isEqualTo(MessageEventRuleStatus.DRAFT);
        assertThat(restored.runtime().ruleName()).isEqualTo("Unpublished author content");
        assertThat(restored.publication().draftRevisionId()).isEqualTo(before.publication().draftRevisionId());
        assertThat(restored.publication().publishedRevisionId()).isNull();
    }

    @ParameterizedTest @ValueSource(longs = {2, 3})
    void restoringRuleUsesQualifiedPlannedTemplatesRatherThanDepartingTemplateVariables(long app) {
        var original = context(app, 9L); var owner = new NativeMetadataOwner(MetadataScope.TENANT, app, 10L);
        var oldTemplate = io.saasforge.notification.domain.MessageTemplate.draft(701L, app, 10L, "restore-template", "Original",
                io.saasforge.notification.domain.MessageChannel.INBOX, io.saasforge.notification.domain.MessageType.OPERATIONS,
                io.saasforge.notification.domain.MessageContentFormat.PLAIN_TEXT, "zh-CN", 1, null, "Original", null, "{}", "{}", 42L, CLOCK.instant());
        tx.executeWithoutResult(status -> { repository.saveTemplate(oldTemplate); repository.saveTemplate(oldTemplate.publish(42L, CLOCK.instant())); });
        var authoring = MessageEventRulePublicationPostgresTest.publication;
        var oldRule = rule(702L, app, 10L, "Original");
        oldRule = oldRule.update(oldRule.ruleName(), oldRule.triggerKey(), 7, "{}", "[]", new io.saasforge.notification.application.TemplateBindingJsonCodec().serialize(List.of(
                new io.saasforge.notification.application.TemplateBinding(io.saasforge.notification.domain.MessageChannel.INBOX, "restore-template", true))),
                "[]", "{}", null, null, 42L, CLOCK.instant());
        var authoredRule = oldRule;
        var draft = tx.execute(status -> authoring.create(context(app, 10L), authoredRule));
        var draftHead = authoring.head(context(app, 10L), draft);
        tx.executeWithoutResult(status -> authoring.publish(context(app, 10L), draft.id(), 10L, draftHead.draftRevisionId(), draftHead.draftRevisionId().toString(), value -> { }));
        var service = service();
        var imported = MessageEventRulePublicationPostgresTest.schema.content(MessageEventRulePublicationPostgresTest.schema.snapshot(rule(703L, app, 10L, "Imported")));
        var prepared = service.prepare(original, owner, reference(704L), imported, true, (code, channel) -> { throw new AssertionError(); });
        var applied = tx.execute(status -> service.publish(original, prepared, service.inspect(original, prepared)));
        var newTemplate = io.saasforge.notification.domain.MessageTemplate.draft(705L, app, 10L, oldTemplate.templateCode(), "Departing",
                oldTemplate.channels(), oldTemplate.messageType(), oldTemplate.contentFormat(), "zh-CN", 2, null, "${unavailable}", null,
                "{\"unavailable\":{\"type\":\"STRING\",\"required\":true}}", "{}", 42L, CLOCK.instant());
        tx.executeWithoutResult(status -> { repository.saveTemplate(newTemplate); repository.saveTemplate(newTemplate.publish(42L, CLOCK.instant())); });
        var desired = service.restorationProjection(original, prepared, applied.after());
        assertThatThrownBy(() -> service.validateRestoration(original, prepared, applied.after(), desired)).isInstanceOf(RuntimeException.class);
        service.validateRestoration(original, prepared, applied.after(), desired,
                (code, channel) -> io.saasforge.notification.application.MessageRuleTemplateLookup.Content.of(oldTemplate));
        assertThat(service.restorationSource(original, prepared, applied.after(), desired).orElseThrow().templateBindings()).contains("restore-template");
        tx.executeWithoutResult(status -> repository.saveTemplate(repository.findExactTemplate(app, 10L, newTemplate.templateCode(), newTemplate.id())
                .orElseThrow().archive(42L, CLOCK.instant())));
        var restored = tx.execute(status -> service.restore(original, prepared, applied.after(), desired));
        assertThat(restored.runtime().ruleName()).isEqualTo("Original");
    }

    private MessageEventRuleInstallationService service() {
        var authority = mock(MetadataOwnerAuthorizationPort.class);
        when(authority.requireAllowed(any(), any(), any())).thenAnswer(call -> new MetadataOwnerAuthorizationPort.Authorization(
                call.getArgument(1), ((NativeMetadataOwner) call.getArgument(1)).scope().equals(MetadataScope.TENANT) ? "TARGET" : null, false));
        var schema = MessageEventRulePublicationPostgresTest.schema;
        var policy = new MessageEventRuleMetadataAccessPolicy((context, request) -> io.saasforge.security.PermissionDecision.allowed());
        var owned = new OwnedMetadataChangeService(MessageEventRulePublicationPostgresTest.history,
                new MetadataResourceRegistry(List.of(schema), List.of(policy)), authority, CLOCK);
        var events = mock(EventCatalog.class);
        when(events.find("generic.changed", 1)).thenReturn(Optional.of(new EventDefinition("generic.changed", "Generic", "Test", "test", "GENERIC", 1, true, Map.of())));
        var validator = new MessageRuleValidator(events, mock(ActionCatalog.class), repository, new TemplateVariableSchemaParser());
        return new MessageEventRuleInstallationService(repository, new JdbcMessageInstallationRepository(jdbc),
                MessageEventRulePublicationPostgresTest.heads, owned, schema, authority, validator, CLOCK);
    }
    private static NativeInstallationReference reference(long id) { return new NativeInstallationReference(id, 1, "a".repeat(64)); }
    private static MessageEventRule rule(long id, long app, Long tenant, String name) {
        return MessageEventRule.enabled(id, app, tenant, "same", name, MessageTriggerKey.event("generic.changed", 1), 7,
                "{}", "[]", "[]", "[]", "{\"rateLimitSeconds\":17}", "{}", null, null, 42L, CLOCK.instant());
    }
    private static SecurityContext context(long app, long tenant) {
        return new SecurityContext(new TenantContext(tenant, "entry-" + tenant, "ADMIN", "Entry", 1), new AppContext(app, "app-" + app, "App", 1),
                new SecurityActor(PrincipalType.SYS_USER, 42L, "Editor", "ADMIN"), Set.of(),
                Set.of("notification:message:read", "notification:message:manage"), List.of(), "installation");
    }
}

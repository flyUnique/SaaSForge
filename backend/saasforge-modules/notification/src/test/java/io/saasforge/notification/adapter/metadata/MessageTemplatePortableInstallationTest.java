package io.saasforge.notification.adapter.metadata;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.notification.adapter.persistence.jdbc.JdbcMessageInstallationRepository;
import io.saasforge.notification.application.MessageTemplateDefinitionValidator;
import io.saasforge.notification.application.MessageTemplateInstallationService;
import io.saasforge.notification.application.TemplateVariableSchemaParser;
import io.saasforge.notification.application.email.EmailTemplateConfigurationParser;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageTemplateDefinition;
import io.saasforge.notification.domain.MessageTemplateStatus;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.util.List;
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

class MessageTemplatePortableInstallationTest {
    @BeforeAll static void setup() throws Exception {
        MessageEventRulePublicationPostgresTest.DB.start(); MessageEventRulePublicationPostgresTest.setup();
    }
    @AfterAll static void stop() { MessageEventRulePublicationPostgresTest.DB.stop(); }
    @BeforeEach void clear() {
        jdbc.execute("""
                truncate message_template_installation_publication, metadata_native_installation_action,
                    message_template, metadata_publication_head
                """);
    }

    @ParameterizedTest @ValueSource(longs = {2, 3})
    void installationPreservesAuthoredDraftAndRestoresEveryAffectedChannelAndItsActualOwner(long app) {
        var original = context(app);
        var appDefault = draft(101L, app, null, 1, List.of(MessageChannel.EMAIL, MessageChannel.INBOX), "App default");
        var tenantMail = draft(102L, app, 10L, 1, List.of(MessageChannel.EMAIL), "Tenant email");
        var authorDraft = draft(103L, app, 10L, 2, List.of(MessageChannel.EMAIL), "Author draft");
        tx.executeWithoutResult(s -> { repository.saveTemplate(appDefault); repository.saveTemplate(appDefault.publish(42L, CLOCK.instant()));
            repository.saveTemplate(tenantMail); repository.saveTemplate(tenantMail.publish(42L, CLOCK.instant())); repository.saveTemplate(authorDraft); });
        var service = service();
        var owner = new NativeMetadataOwner(MetadataScope.TENANT, app, 10L);
        var definition = new MessageTemplateDefinition("same", "Full imported", List.of(MessageChannel.EMAIL, MessageChannel.INBOX),
                MessageType.OPERATIONS, MessageContentFormat.PLAIN_TEXT, "zh-CN", "Subject", "Complete content", null, "{}", "{}");
        var prepared = service.prepare(original, owner, reference(201L), definition);
        assertThat(jdbc.queryForObject("select count(*) from message_template", Long.class)).isEqualTo(3L);
        var before = service.inspect(original, prepared);
        var applied = tx.execute(s -> service.publish(original, prepared, before));
        assertThat(applied.published().version()).isEqualTo(3);
        assertThat(applied.published().status()).isEqualTo(MessageTemplateStatus.PUBLISHED);
        assertThat(applied.published().versionNo()).isZero();
        assertThat(applied.after().projection().authorDrafts()).isEqualTo(before.projection().authorDrafts());
        assertThat(repository.findTemplates(app, 10L, null, null, null, 1, 20)).containsExactly(authorDraft);
        assertThat(repository.findPublishedTemplate(app, 10L, "same", MessageChannel.INBOX).orElseThrow().id()).isEqualTo(applied.published().id());
        var restored = tx.execute(s -> service.restore(original, applied, applied.after()));
        assertThat(restored.projection()).isEqualTo(before.projection());
        assertThat(repository.findPublishedTemplate(app, 10L, "same", MessageChannel.EMAIL).orElseThrow().id()).isEqualTo(102L);
        assertThat(repository.findPublishedTemplate(app, 10L, "same", MessageChannel.INBOX).orElseThrow().id()).isEqualTo(101L);
        assertThat(repository.findExactTemplate(app, 10L, "same", applied.published().id()).orElseThrow().status()).isEqualTo(MessageTemplateStatus.ARCHIVED);
        assertThat(jdbc.queryForMap("select actor_id,entry_app_id,operation_tenant_id,native_version_id from metadata_native_installation_action where native_version_id=? and action='RESTORE'", applied.published().id()))
                .containsEntry("actor_id", 42L).containsEntry("entry_app_id", app).containsEntry("operation_tenant_id", 9L).containsEntry("native_version_id", applied.published().id());
        assertThat(service.export(original, owner, "same", applied.published().id()).definition().bodyTemplate()).isEqualTo("Complete content");
        assertThatThrownBy(() -> tx.execute(s -> service.restore(original, applied, restored))).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> service.inspect(context(app == 2 ? 3 : 2), prepared)).isInstanceOf(RuntimeException.class);
    }

    @ParameterizedTest @ValueSource(longs = {2, 3})
    void absentAppSelectionRestoresAbsenceAndNewAuthoringBlocksAStaleRestoration(long app) {
        var original = context(app);
        var service = service(); var owner = new NativeMetadataOwner(MetadataScope.APP, app, null);
        var content = MessageTemplateDefinition.of(draft(199L, app, null, 19, List.of(MessageChannel.INBOX), "Complete"));
        var prepared = service.prepare(original, owner, reference(202L), content);
        var before = service.inspect(original, prepared);
        var applied = tx.execute(s -> service.publish(original, prepared, before));
        assertThat(applied.published().version()).isEqualTo(1);
        var restored = tx.execute(s -> service.restore(original, applied, applied.after()));
        assertThat(restored.projection()).isEqualTo(before.projection());
        var nextPrepared = service.prepare(original, owner, reference(203L), content);
        var next = tx.execute(s -> service.publish(original, nextPrepared, restored));
        var intervening = draft(301L, app, null, 3, List.of(MessageChannel.INBOX), "New draft");
        tx.executeWithoutResult(s -> repository.saveTemplate(intervening));
        assertThatThrownBy(() -> tx.execute(s -> service.restore(original, next, next.after()))).isInstanceOf(RuntimeException.class);
        assertThat(repository.findExactTemplate(app, null, "same", next.published().id()).orElseThrow().status()).isEqualTo(MessageTemplateStatus.PUBLISHED);
    }

    @ParameterizedTest @ValueSource(longs = {2, 3})
    void publishedNativeContentCannotBeRewrittenOrWithdrawnWithoutItsNativeCounter(long app) {
        var original = context(app); var service = service(); var owner = new NativeMetadataOwner(MetadataScope.APP, app, null);
        var prepared = service.prepare(original, owner, reference(211L), MessageTemplateDefinition.of(draft(191L, app, null, 1, List.of(MessageChannel.INBOX), "Complete")));
        var applied = tx.execute(s -> service.publish(original, prepared, service.inspect(original, prepared)));
        assertThatThrownBy(() -> jdbc.update("update message_template set body_template='changed' where id=?", applied.published().id()))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> jdbc.update("update message_template set status='ARCHIVED' where id=?", applied.published().id()))
                .isInstanceOf(RuntimeException.class);
    }

    @ParameterizedTest @ValueSource(longs = {2, 3})
    void nativeAttachmentBindingFailureRollsBackPublicationAndKeepsAuthorDraft(long app) {
        var original = context(app); var owner = new NativeMetadataOwner(MetadataScope.APP, app, null); var reference = reference(411L);
        var port = mock(io.saasforge.notification.port.MessageTemplateInstallationFilePort.class);
        var authority = mock(MetadataOwnerAuthorizationPort.class);
        when(authority.requireAllowed(any(), any(), any())).thenAnswer(call -> new MetadataOwnerAuthorizationPort.Authorization(call.getArgument(1), null, false));
        var service = new MessageTemplateInstallationService(new io.saasforge.metadatarelease.adapter.persistence.jdbc.JdbcNativeInstallationJournal(jdbc, CLOCK), repository, new JdbcMessageInstallationRepository(jdbc), authority,
                new MessageTemplateDefinitionValidator(new TemplateVariableSchemaParser(), new EmailTemplateConfigurationParser()), port, CLOCK);
        var author = draft(401L, app, null, 1, List.of(MessageChannel.EMAIL), "Author");
        tx.executeWithoutResult(status -> repository.saveTemplate(author));
        var definition = new MessageTemplateDefinition("same", "Installed", List.of(MessageChannel.EMAIL), MessageType.OPERATIONS,
                MessageContentFormat.PLAIN_TEXT, "zh-CN", "Subject", "Body", null, "{}",
                "{\"email\":{\"attachments\":[{\"source\":\"STATIC_FILE\",\"fileCode\":\"TARGET\"}]}}");
        var prepared = service.prepare(original, owner, reference, definition);
        org.mockito.Mockito.doThrow(new IllegalStateException("Material revoked")).when(port).bindPublished(
                org.mockito.ArgumentMatchers.same(original), org.mockito.ArgumentMatchers.eq(owner), org.mockito.ArgumentMatchers.eq(reference), any());
        assertThatThrownBy(() -> tx.execute(status -> service.publish(original, prepared, service.inspect(original, prepared))))
                .isInstanceOf(IllegalStateException.class).hasMessage("Material revoked");
        assertThat(repository.findExactTemplateRows(app, null, "same")).containsExactly(io.saasforge.notification.domain.MessageTemplatePublicationState.Row.of(author));
        org.mockito.Mockito.verify(port, org.mockito.Mockito.atLeastOnce()).validate(original, owner, reference, prepared.definition());
        org.mockito.Mockito.verify(port).bindPublished(org.mockito.ArgumentMatchers.same(original), org.mockito.ArgumentMatchers.eq(owner),
                org.mockito.ArgumentMatchers.eq(reference), org.mockito.ArgumentMatchers.argThat(row -> row.status() == MessageTemplateStatus.PUBLISHED
                        && row.versionNo() == 0 && row.appId().equals(app) && row.publishedBy().equals(42L)));
    }

    @ParameterizedTest @ValueSource(longs = {2, 3})
    void nativeRestorationRequiresMatchingGenuineInstallationAndJournalFailureRollsBack(long app) {
        var original = context(app); var service = service(); var owner = new NativeMetadataOwner(MetadataScope.APP, app, null);
        var prepared = service.prepare(original, owner, reference(601L), MessageTemplateDefinition.of(draft(601L, app, null, 1, List.of(MessageChannel.INBOX), "Native")));
        var applied = tx.execute(status -> service.publish(original, prepared, service.inspect(original, prepared)));
        assertThat(jdbc.queryForObject("select count(*) from metadata_native_installation_action where action='INSTALL' and native_version_id=?", Long.class, applied.published().id())).isOne();
        var forged = service.prepare(original, owner, reference(602L), prepared.definition());
        assertThatThrownBy(() -> service.validateRestoration(original, forged, applied.published().id(), applied.after(), applied.before().projection()))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
        jdbc.execute("alter table metadata_native_installation_action add constraint test_restore_failure check(action <> 'RESTORE') not valid");
        try {
            assertThatThrownBy(() -> tx.execute(status -> service.restore(original, applied, applied.after())))
                    .isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThat(service.inspect(original, prepared)).isEqualTo(applied.after());
            assertThat(jdbc.queryForObject("select count(*) from metadata_native_installation_action where action='RESTORE' and native_version_id=?", Long.class, applied.published().id())).isZero();
        } finally { jdbc.execute("alter table metadata_native_installation_action drop constraint test_restore_failure"); }
        var restored = tx.execute(status -> service.restore(original, applied, applied.after()));
        assertThat(restored.projection()).isEqualTo(applied.before().projection());
        assertThat(service.stateDigest(restored)).isNotEqualTo(service.stateDigest(applied.before()));
        assertThat(jdbc.queryForObject("select i.before_projection=r.after_projection and i.after_projection=r.before_projection from metadata_native_installation_action i join metadata_native_installation_action r on r.native_version_id=i.native_version_id where i.action='INSTALL' and r.action='RESTORE'", Boolean.class)).isTrue();
    }

    @ParameterizedTest @ValueSource(longs = {2, 3})
    void publicationQualificationAloneCannotInventANativeRestoration(long app) {
        var original = context(app); var service = service(); var owner = new NativeMetadataOwner(MetadataScope.APP, app, null);
        var prepared = service.prepare(original, owner, reference(701L), MessageTemplateDefinition.of(draft(701L, app, null, 1, List.of(MessageChannel.INBOX), "Native")));
        var before = service.inspect(original, prepared);
        var installed = MessageTemplate.installedPublication(701L, app, null, 1, prepared.definition(), 42L, CLOCK.instant());
        tx.executeWithoutResult(status -> {
            repository.insertInstalledTemplatePublication(installed);
            new JdbcMessageInstallationRepository(jdbc).recordTemplatePublication(new io.saasforge.notification.port.MessageInstallationRepository.TemplatePublication(
                    owner, prepared.reference(), installed.id(), service.stateDigest(before), before.projection(), 42L, app, 9L, CLOCK.instant()), installed);
        });
        var current = service.inspect(original, prepared);
        assertThatThrownBy(() -> tx.execute(status -> service.restore(original, prepared, installed.id(), current, before.projection())))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
        assertThat(service.inspect(original, prepared)).isEqualTo(current);
        assertThat(jdbc.queryForObject("select count(*) from metadata_native_installation_action", Long.class)).isZero();
    }

    private static MessageTemplateInstallationService service() {
        var authority = mock(MetadataOwnerAuthorizationPort.class);
        when(authority.requireAllowed(any(), any(), any())).thenAnswer(call -> new MetadataOwnerAuthorizationPort.Authorization(call.getArgument(1),
                ((NativeMetadataOwner) call.getArgument(1)).scope().equals(MetadataScope.TENANT) ? "TARGET" : null, false));
        return new MessageTemplateInstallationService(new io.saasforge.metadatarelease.adapter.persistence.jdbc.JdbcNativeInstallationJournal(jdbc, CLOCK), repository, new JdbcMessageInstallationRepository(jdbc), authority,
                new MessageTemplateDefinitionValidator(new TemplateVariableSchemaParser(), new EmailTemplateConfigurationParser()),
                mock(io.saasforge.notification.port.MessageTemplateInstallationFilePort.class), CLOCK);
    }
    private static NativeInstallationReference reference(long id) { return new NativeInstallationReference(id, 1, "b".repeat(64)); }
    private static MessageTemplate draft(long id, long app, Long tenant, int version, List<MessageChannel> channels, String name) {
        return MessageTemplate.draft(id, app, tenant, "same", name, channels, MessageType.OPERATIONS, MessageContentFormat.PLAIN_TEXT, "zh-CN", version,
                null, "Complete body", null, "{}", "{}", 42L, CLOCK.instant());
    }
    private static SecurityContext context(long app) {
        return new SecurityContext(new TenantContext(9L, "entry", "ADMIN", "Entry", 1), new AppContext(app, "app-" + app, "App", 1),
                new SecurityActor(PrincipalType.SYS_USER, 42L, "Editor", "ADMIN"), Set.of(),
                Set.of("notification:message:read", "notification:message:manage"), List.of(), "installation").withSessionId(99L);
    }
}

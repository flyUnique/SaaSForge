package io.saasforge.app.messaging;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.autoconfigure.MessagingConfigurationAutoConfiguration;
import io.saasforge.messaging.autoconfigure.MessagingConfigurationPersistenceAutoConfiguration;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.config.ConnectionRevisionReference;
import io.saasforge.messaging.core.config.CredentialUpdate;
import io.saasforge.messaging.core.config.KafkaConnectionSettings;
import io.saasforge.messaging.core.config.MessagingBinding;
import io.saasforge.messaging.core.config.MessagingChannelDefinition;
import io.saasforge.messaging.core.config.MessagingConfigurationStatus;
import io.saasforge.messaging.core.config.TopicDestination;
import io.saasforge.messaging.core.config.service.MessagingBindingService;
import io.saasforge.messaging.core.config.service.MessagingConnectionService;
import io.saasforge.messaging.kafka.autoconfigure.KafkaMessagingAutoConfiguration;
import io.saasforge.messaging.port.config.MessagingBindingRepository;
import io.saasforge.messaging.port.config.MessagingConfigurationActionWriter;
import io.saasforge.messaging.port.config.MessagingConnectionRepository;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Mutable configuration and immutable actions, maintained by a registered SYS_USER in trusted App scope. */
@Testcontainers
class TargetDrivenDefaultPostgresTest {
    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18-alpine");
    static DataSource source;
    static JdbcTemplate jdbc;

    @BeforeAll
    static void initialize() throws Exception {
        source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        PlatformSchemaFixture.initialize(source);
        PlatformSchemaFixture.seedScope(source, 11L, 1L);
        PlatformSchemaFixture.seedScope(source, 22L, 1L);
        jdbc = new JdbcTemplate(source);
        PersistentMessagingAcceptanceFixture.registerActor(jdbc);
    }

    static ApplicationContextRunner runner() {
        return new ApplicationContextRunner().withBean(DataSource.class, () -> source)
                .withBean(MessagingChannelDefinition.class, () -> new MessagingChannelDefinition("async-job", true))
                .withConfiguration(AutoConfigurations.of(MybatisPlusAutoConfiguration.class,
                        JdbcTemplateAutoConfiguration.class,
                        DataSourceTransactionManagerAutoConfiguration.class, TransactionAutoConfiguration.class,
                        MessagingConfigurationPersistenceAutoConfiguration.class, MessagingConfigurationAutoConfiguration.class,
                        KafkaMessagingAutoConfiguration.class));
    }

    @Test
    void disabledDefaultRemainsConfiguredAndCancellationIsAuditedWithoutCrossingApps() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            var first = active(context, MetadataOwner.app(11L), "retained");
            var other = active(context, MetadataOwner.app(22L), "retained");
            var service = context.getBean(MessagingBindingService.class);
            var selected = service.setDefault(authority(11), first.owner(), first.id(), first.versionNo());
            var second = service.setDefault(authority(22), other.owner(), other.id(), other.versionNo());
            var disabled = service.disable(authority(11), selected.owner(), selected.id(), selected.versionNo());
            var store = context.getBean(MessagingBindingRepository.class);

            assertThat(store.findDefault(first.owner(), "async-job")).get().extracting(MessagingBinding::id).isEqualTo(first.id());
            assertThat(disabled.defaultTarget()).isTrue();
            assertThatThrownBy(() -> service.archive(authority(11), disabled.owner(), disabled.id(), disabled.versionNo())).hasMessageContaining("CONFLICT");
            assertThatThrownBy(() -> service.clearDefault(authority(22), disabled.owner(), disabled.id(), disabled.versionNo())).hasMessageContaining("FORBIDDEN");
            var cleared = service.clearDefault(authority(11), disabled.owner(), disabled.id(), disabled.versionNo());
            assertThat(cleared.defaultTarget()).isFalse();
            assertThat(cleared.createdBy()).isEqualTo(PersistentMessagingAcceptanceFixture.ACTOR);
            assertThat(cleared.updatedBy()).isEqualTo(PersistentMessagingAcceptanceFixture.ACTOR);
            assertThat(store.findDefault(second.owner(), "async-job")).get().extracting(MessagingBinding::id).isEqualTo(second.id());
            var action = jdbc.queryForMap("select actor_id,operation_app_id,operation_tenant_id,before_revision_id,after_revision_id from messaging_configuration_action where resource_id=? and action='SET_DEFAULT' order by occurred_at desc,id desc limit 1", first.id());
            assertThat(action.get("actor_id")).isEqualTo(PersistentMessagingAcceptanceFixture.ACTOR);
            assertThat(action.get("operation_app_id")).isEqualTo(11L);
            assertThat(action.get("operation_tenant_id")).isEqualTo(1L);
            assertThat(action.get("before_revision_id")).isEqualTo(first.activeRevisionId());
            assertThat(action.get("after_revision_id")).isNull();
            var count = jdbc.queryForObject("select count(*) from messaging_configuration_action where resource_id=?", Long.class, first.id());
            assertThat(service.clearDefault(authority(11), cleared.owner(), cleared.id(), cleared.versionNo())).isEqualTo(cleared);
            assertThat(jdbc.queryForObject("select count(*) from messaging_configuration_action where resource_id=?", Long.class, first.id())).isEqualTo(count);
            assertThatThrownBy(() -> service.clearDefault(authority(11), cleared.owner(), cleared.id(), disabled.versionNo())).hasMessageContaining("CONFLICT");
            assertThat(service.archive(authority(11), cleared.owner(), cleared.id(), cleared.versionNo()).status()).isEqualTo(MessagingConfigurationStatus.ARCHIVED);
        });
    }

    @Test
    void globalDefaultAndAppDefaultKeepIndependentUniqueSelections() {
        runner().run(context -> {
            var global = active(context, MetadataOwner.global(), "global-retained");
            var app = active(context, MetadataOwner.app(11L), "global-retained");
            var other = active(context, MetadataOwner.app(11L), "duplicate-default");
            var service = context.getBean(MessagingBindingService.class);
            var selected = service.setDefault(authority(11), global.owner(), global.id(), global.versionNo());
            var appSelected = service.setDefault(authority(11), app.owner(), app.id(), app.versionNo());
            var disabled = service.disable(authority(11), app.owner(), app.id(), appSelected.versionNo());

            assertThatThrownBy(() -> jdbc.update("update messaging_binding set default_target=true where id=?", other.id())).isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> jdbc.update("update messaging_binding set status='ARCHIVED' where id=?", disabled.id())).isInstanceOf(DataIntegrityViolationException.class);
            service.clearDefault(authority(11), global.owner(), global.id(), selected.versionNo());
            assertThat(context.getBean(MessagingBindingRepository.class).findDefault(app.owner(), "async-job")).get().extracting(MessagingBinding::id).isEqualTo(app.id());
            assertThat(jdbc.queryForObject("select count(*) from pg_constraint where contype='f'", Long.class)).isZero();
        });
    }

    @Test
    void cancellingDefaultRollsBackIfItsImmutableActionCannotBeWritten() {
        final MessagingBinding[] selected = new MessagingBinding[1];
        runner().run(context -> {
            var active = active(context, MetadataOwner.app(11L), "rollback-clear");
            selected[0] = context.getBean(MessagingBindingService.class).setDefault(authority(11), active.owner(), active.id(), active.versionNo());
        });
        runner().withBean(MessagingConfigurationActionWriter.class, () -> action -> { throw new IllegalStateException("controlled action failure"); }).run(context -> {
            var before = selected[0];
            assertThatThrownBy(() -> context.getBean(MessagingBindingService.class).clearDefault(authority(11), before.owner(), before.id(), before.versionNo())).hasMessageContaining("controlled action failure");
            assertThat(context.getBean(MessagingBindingRepository.class).find(before.owner(), before.id())).contains(before);
        });
    }

    @Test
    void defaultCatalogDistinguishesAbsenceFromDisabledTargetsAndConnections() {
        runner().run(context -> {
            var store = context.getBean(MessagingBindingRepository.class);
            var service = context.getBean(MessagingBindingService.class);
            for (long app : List.of(11L, 22L)) store.findDefault(MetadataOwner.app(app), "async-job").ifPresent(value ->
                    service.clearDefault(authority(app), value.owner(), value.id(), value.versionNo()));
            var global = active(context, MetadataOwner.global(), "catalog-global");
            service.setDefault(authority(11), global.owner(), global.id(), global.versionNo());
            var catalog = context.getBean(io.saasforge.messaging.port.config.MessagingBindingUseCatalog.class);
            assertThat(catalog.defaultSelection(11L, "async-job").state()).isEqualTo(io.saasforge.messaging.port.config.MessagingBindingUseCatalog.DefaultState.UNCONFIGURED);
            var first = active(context, MetadataOwner.app(11L), "catalog-state");
            var second = active(context, MetadataOwner.app(22L), "catalog-state");
            service.setDefault(authority(22), second.owner(), second.id(), second.versionNo());
            var selected = service.setDefault(authority(11), first.owner(), first.id(), first.versionNo());
            assertThat(catalog.defaultSelection(11L, "async-job").target().code()).isEqualTo("catalog-state");
            var revision = store.findRevision(first.owner(), first.activeRevisionId()).orElseThrow();
            var connections = context.getBean(MessagingConnectionService.class);
            var connectionStore = context.getBean(MessagingConnectionRepository.class);
            var connection = connectionStore.find(first.owner(), revision.connectionId()).orElseThrow();
            var disabledConnection = connections.disable(authority(11), connection.owner(), connection.id(), connection.versionNo());
            assertThat(catalog.defaultSelection(11L, "async-job").state()).isEqualTo(io.saasforge.messaging.port.config.MessagingBindingUseCatalog.DefaultState.UNAVAILABLE);
            assertThat(catalog.defaultSelection(11L, "async-job").code()).isEqualTo("catalog-state");
            assertThat(catalog.defaultSelection(22L, "async-job").state()).isEqualTo(io.saasforge.messaging.port.config.MessagingBindingUseCatalog.DefaultState.AVAILABLE);
            connections.activate(authority(11), connection.owner(), connection.id(), disabledConnection.versionNo(), connection.activeRevisionId());
            var disabled = service.disable(authority(11), selected.owner(), selected.id(), selected.versionNo());
            assertThat(catalog.defaultSelection(11L, "async-job").state()).isEqualTo(io.saasforge.messaging.port.config.MessagingBindingUseCatalog.DefaultState.UNAVAILABLE);
            assertThatThrownBy(() -> catalog.lockDefaultSelection(11L, "async-job")).isInstanceOf(IllegalStateException.class);
            var transaction = new org.springframework.transaction.support.TransactionTemplate(context.getBean(org.springframework.transaction.PlatformTransactionManager.class));
            transaction.executeWithoutResult(status -> assertThat(catalog.lockDefaultSelection(11L, "async-job").state()).isEqualTo(io.saasforge.messaging.port.config.MessagingBindingUseCatalog.DefaultState.UNAVAILABLE));
            transaction.setReadOnly(true);
            assertThatThrownBy(() -> transaction.executeWithoutResult(status -> catalog.lockDefaultSelection(11L, "async-job"))).isInstanceOf(IllegalStateException.class);
            service.clearDefault(authority(11), disabled.owner(), disabled.id(), disabled.versionNo());
            assertThat(catalog.defaultSelection(11L, "async-job").state()).isEqualTo(io.saasforge.messaging.port.config.MessagingBindingUseCatalog.DefaultState.UNCONFIGURED);
        });
    }

    static MessagingBinding active(ApplicationContext context, MetadataOwner owner, String code) {
        var actor = PersistentMessagingAcceptanceFixture.authority(context.getBean(JdbcTemplate.class), owner.appId() == null ? 11 : owner.appId());
        var connections = context.getBean(MessagingConnectionService.class);
        var store = context.getBean(MessagingConnectionRepository.class);
        var connection = connections.create(actor, owner, code, code,
                new KafkaConnectionSettings(List.of("fixture:9092"), "PLAINTEXT", "NONE", Duration.ofSeconds(3)), CredentialUpdate.clear());
        var revision = store.revisions(owner, connection.id(), 1, 1).items().getFirst();
        connections.activate(actor, owner, connection.id(), connection.versionNo(), revision.id());
        var bindings = context.getBean(MessagingBindingService.class);
        var bindingStore = context.getBean(MessagingBindingRepository.class);
        var root = bindings.create(actor, owner, code, code, "async-job", new ConnectionRevisionReference(owner, revision.id()),
                new TopicDestination("jobs", null, null), MessagePublishMode.RELIABLE_OUTBOX);
        return bindings.activate(actor, owner, root.id(), root.versionNo(), bindingStore.revisions(owner, root.id(), 1, 1).items().getFirst().id());
    }

    static io.saasforge.security.SecurityContext authority(long app) {
        return PersistentMessagingAcceptanceFixture.authority(jdbc, app);
    }
}

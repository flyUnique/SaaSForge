package io.saasforge.app.messaging;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.autoconfigure.MessagingConfigurationAutoConfiguration;
import io.saasforge.messaging.autoconfigure.MessagingConfigurationPersistenceAutoConfiguration;
import io.saasforge.messaging.core.config.CredentialUpdate;
import io.saasforge.messaging.core.config.KafkaConnectionSettings;
import io.saasforge.messaging.core.config.MessagingConfigurationStatus;
import io.saasforge.messaging.core.config.service.MessagingConnectionService;
import io.saasforge.messaging.core.config.service.MessagingBindingService;
import io.saasforge.messaging.core.config.service.MessagingSubscriptionService;
import io.saasforge.messaging.port.config.MessagingConfigurationActionWriter;
import io.saasforge.messaging.port.config.MessagingConnectionRepository;
import io.saasforge.messaging.port.config.MessagingManagedCredentialPort;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.time.Duration;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Application dependency classpath + real PostgreSQL + actual Spring transaction proxies. */
@Testcontainers
class PersistentMessagingManagementContextSmokeTest {
    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18-alpine");
    static DataSource source;
    @BeforeAll
    static void initialize() throws Exception {
        source = new DriverManagerDataSource(DATABASE.getJdbcUrl(),DATABASE.getUsername(),DATABASE.getPassword());
        PlatformSchemaFixture.initialize(source);
        PlatformSchemaFixture.seedScope(source,11L,1L);
        PlatformSchemaFixture.seedScope(source,22L,1L);
    }
    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner().withBean(DataSource.class,() -> source)
                .withBean(io.saasforge.messaging.core.config.MessagingChannelDefinition.class,() -> new io.saasforge.messaging.core.config.MessagingChannelDefinition("async-job",true))
                .withConfiguration(AutoConfigurations.of(MybatisPlusAutoConfiguration.class,
                        DataSourceTransactionManagerAutoConfiguration.class,TransactionAutoConfiguration.class,
                        MessagingConfigurationPersistenceAutoConfiguration.class,MessagingConfigurationAutoConfiguration.class,
                        io.saasforge.messaging.kafka.autoconfigure.KafkaMessagingAutoConfiguration.class))
                .withPropertyValues("saasforge.messaging.enabled=false");
    }
    @Test
    void emptyBrokerConfigurationAllowsRealManagementAndActivation() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(MessagingBindingService.class).hasSingleBean(MessagingSubscriptionService.class);
            var service = context.getBean(MessagingConnectionService.class);
            var repository = context.getBean(MessagingConnectionRepository.class);
            var root = service.create(context(),MetadataOwner.app(11L),"smoke","Smoke",settings(),CredentialUpdate.clear());
            var revision = repository.revisions(root.owner(),root.id(),1,1).items().getFirst();
            var active = service.activate(context(),root.owner(),root.id(),root.versionNo(),revision.id());
            assertThat(active.status()).isEqualTo(MessagingConfigurationStatus.ACTIVE);
            assertThat(active.createdBy()).isEqualTo(9001L);
        });
    }
    @Test
    void actionFailureRollsBackThroughTheActualSpringServiceProxy() {
        runner().withBean(MessagingConfigurationActionWriter.class,() -> action -> { throw new IllegalStateException("controlled action failure"); })
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var service = context.getBean(MessagingConnectionService.class);
                    assertThatThrownBy(() -> service.create(context(),MetadataOwner.app(11L),"rollback-smoke","Rollback",settings(),CredentialUpdate.clear()))
                            .isInstanceOf(IllegalStateException.class);
                    assertThat(context.getBean(MessagingConnectionRepository.class).findByCode(MetadataOwner.app(11L),"rollback-smoke")).isEmpty();
                    assertThat(new JdbcTemplate(source).queryForObject("select count(*) from messaging_connection_revision r where not exists(select 1 from messaging_connection c where c.id=r.connection_id)",Long.class)).isZero();
                });
    }
    @Test void useCatalogPaginatesOnlyLiveReliableAppTargetsWithoutManagementReadPermission() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            var connections = context.getBean(MessagingConnectionService.class);
            var repository = context.getBean(MessagingConnectionRepository.class);
            var bindings = context.getBean(MessagingBindingService.class);
            var bindingRepository = context.getBean(io.saasforge.messaging.port.config.MessagingBindingRepository.class);
            var connection = connections.create(context(),MetadataOwner.app(11L),"candidate-connection","Candidates",settings(),CredentialUpdate.clear());
            var revision = repository.revisions(connection.owner(),connection.id(),1,1).items().getFirst();
            connections.activate(context(),connection.owner(),connection.id(),connection.versionNo(),revision.id());
            for (String code : List.of("candidate-aa","candidate-bb")) {
                var binding = bindings.create(context(),connection.owner(),code,code,"async-job",new io.saasforge.messaging.core.config.ConnectionRevisionReference(connection.owner(),revision.id()),
                        new io.saasforge.messaging.core.config.TopicDestination("jobs",null,null),io.saasforge.messaging.core.MessagePublishMode.RELIABLE_OUTBOX);
                var body = bindingRepository.revisions(binding.owner(),binding.id(),1,1).items().getFirst();
                bindings.activate(context(),binding.owner(),binding.id(),binding.versionNo(),body.id());
            }
            var user = new SecurityContext(context().tenantContext(),context().appContext(),context().actor(),Set.of(),Set.of("messaging:binding:use"),List.of(),"catalog");
            var catalog = context.getBean(io.saasforge.messaging.port.config.MessagingBindingUseCatalog.class);
            var first = catalog.page(user,"async-job","candidate-",1,1);
            assertThat(first.total()).isEqualTo(2);
            assertThat(first.items()).extracting(io.saasforge.messaging.port.config.MessagingBindingUseCatalog.Target::code).containsExactly("candidate-aa");
            assertThat(catalog.page(user,"async-job","candidate-",2,1).items()).extracting(io.saasforge.messaging.port.config.MessagingBindingUseCatalog.Target::code).containsExactly("candidate-bb");
            assertThat(catalog.page(user,"other-channel",null,1,20).items()).isEmpty();
            var other = new SecurityContext(user.tenantContext(),new AppContext(22L,"app-22","App22",1L),user.actor(),Set.of(),Set.of("messaging:binding:use"),List.of(),"other");
            assertThat(catalog.page(other,"async-job",null,1,20).items()).isEmpty();
            var denied = new SecurityContext(user.tenantContext(),user.appContext(),user.actor(),Set.of(),Set.of(),List.of(),"denied");
            assertThatThrownBy(() -> catalog.page(denied,"async-job",null,1,20)).hasMessageContaining("FORBIDDEN");
            var json = new io.saasforge.metadatarelease.core.json.PortableArtifactJson();
            var owners = org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class);
            var owner = new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP,11L,null);
            org.mockito.Mockito.when(owners.requireAllowed(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any())).thenReturn(
                    new io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.Authorization(owner,null,false));
            var access = org.mockito.Mockito.mock(io.saasforge.metadatarelease.core.model.ReleaseAccess.class);
            org.mockito.Mockito.when(access.appId()).thenReturn(11L); org.mockito.Mockito.when(access.securityContext()).thenReturn(user);
            var scope = new io.saasforge.metadatarelease.core.model.BindingScope(access,owner,"metadata-release:binding:read");
            var nativeContract = json.canonicalJson(java.util.Map.of("channel","async-job","publishMode","RELIABLE_OUTBOX"));
            var contract = json.canonicalJson(java.util.Map.of("schemaVersion",1,"namespace","notification.rule.mq-target","schemaDigest",json.digest(nativeContract)));
            var requirement = new io.saasforge.metadatarelease.core.model.EnvironmentRequirement("mq","BUSINESS_REFERENCE",contract,json.digest(contract));
            var provider = new io.saasforge.app.metadatarelease.adapter.binding.MqRuleReferenceBindingProvider(catalog,
                    context.getBean(io.saasforge.messaging.core.MessagingTargetResolver.class),owners,json);
            var readOnly = new org.springframework.transaction.support.TransactionTemplate(context.getBean(org.springframework.transaction.PlatformTransactionManager.class));
            readOnly.setReadOnly(true);
            var preview = readOnly.execute(status -> provider.resolve(scope,requirement,"candidate-aa"));
            assertThat(preview).isPresent();
            var current = repository.find(connection.owner(),connection.id()).orElseThrow();
            connections.disable(context(),connection.owner(),connection.id(),current.versionNo());
            assertThat(catalog.page(user,"async-job","candidate-",1,20).items()).isEmpty();
        });
    }

    @Test void actualServiceBeanConsultsPublishedRuleReferencesBeforeArchiving() {
        var referenced = new java.util.concurrent.atomic.AtomicBoolean(true);
        runner().withBean(io.saasforge.messaging.port.config.MessagingBindingReferenceContributor.class,
                () -> (owner, code) -> owner.equals(MetadataOwner.app(11L)) && code.equals("published-ref") && referenced.get())
                .run(context -> {
                    var connections = context.getBean(MessagingConnectionService.class);
                    var store = context.getBean(MessagingConnectionRepository.class);
                    var bindings = context.getBean(MessagingBindingService.class);
                    var connection = connections.create(context(), MetadataOwner.app(11L), "ref-connection", "Reference", settings(), CredentialUpdate.clear());
                    var revision = store.revisions(connection.owner(), connection.id(), 1, 1).items().getFirst();
                    connections.activate(context(), connection.owner(), connection.id(), connection.versionNo(), revision.id());
                    var binding = bindings.create(context(), connection.owner(), "published-ref", "Published reference", "async-job",
                            new io.saasforge.messaging.core.config.ConnectionRevisionReference(connection.owner(), revision.id()),
                            new io.saasforge.messaging.core.config.TopicDestination("jobs", null, null), io.saasforge.messaging.core.MessagePublishMode.RELIABLE_OUTBOX);
                    assertThatThrownBy(() -> bindings.archive(context(), binding.owner(), binding.id(), binding.versionNo())).hasMessageContaining("CONFLICT");
                    referenced.set(false);
                    assertThat(bindings.archive(context(), binding.owner(), binding.id(), binding.versionNo()).status()).isEqualTo(MessagingConfigurationStatus.ARCHIVED);
                });
    }

    @Test void rabbitUseCatalogIncludesItsExchangeAndRoutingKeyWithoutATopic() {
        var credentials = mock(MessagingManagedCredentialPort.class);
        when(credentials.manages(any())).thenReturn(true);
        runner().withConfiguration(AutoConfigurations.of(io.saasforge.messaging.rabbitmq.autoconfigure.RabbitMessagingAutoConfiguration.class))
                .withBean(MessagingManagedCredentialPort.class, () -> credentials)
                .run(context -> {
                    var connections = context.getBean(MessagingConnectionService.class);
                    var store = context.getBean(MessagingConnectionRepository.class);
                    var bindings = context.getBean(MessagingBindingService.class);
                    var bindingStore = context.getBean(io.saasforge.messaging.port.config.MessagingBindingRepository.class);
                    var connection = connections.create(context(), MetadataOwner.app(11L), "rabbit-catalog", "Rabbit catalog",
                            new io.saasforge.messaging.core.config.RabbitConnectionSettings(List.of("rabbit:5672"), "/", false, Duration.ofSeconds(3)),
                            CredentialUpdate.bind(812L));
                    var revision = store.revisions(connection.owner(), connection.id(), 1, 1).items().getFirst();
                    connections.activate(context(), connection.owner(), connection.id(), connection.versionNo(), revision.id());
                    var binding = bindings.create(context(), connection.owner(), "rabbit-jobs", "Rabbit jobs", "async-job",
                            new io.saasforge.messaging.core.config.ConnectionRevisionReference(connection.owner(), revision.id()),
                            new io.saasforge.messaging.core.config.RabbitDestination("notifications", "async-jobs"), io.saasforge.messaging.core.MessagePublishMode.RELIABLE_OUTBOX);
                    var body = bindingStore.revisions(binding.owner(), binding.id(), 1, 1).items().getFirst();
                    var active = bindings.activate(context(), binding.owner(), binding.id(), binding.versionNo(), body.id());
                    bindings.setDefault(context(), active.owner(), active.id(), active.versionNo());
                    var user = new SecurityContext(context().tenantContext(), new AppContext(11L,"app-11","App11",1L), context().actor(), Set.of(), Set.of("messaging:binding:use"), List.of(), "rabbit-catalog");
                    var catalog = context.getBean(io.saasforge.messaging.port.config.MessagingBindingUseCatalog.class);
                    assertThat(catalog.page(user, "async-job", "rabbit-jobs", 1, 20).items()).singleElement().satisfies(target -> assertThat(target.destinationLabel()).isEqualTo("notifications / async-jobs"));
                    assertThat(catalog.find(user, "async-job", "rabbit-jobs").orElseThrow().destinationLabel()).isEqualTo("notifications / async-jobs");
                    assertThat(catalog.defaultTarget(user.appId(), "async-job").orElseThrow().destinationLabel()).isEqualTo("notifications / async-jobs");
                });
    }

    private static KafkaConnectionSettings settings() {
        return new KafkaConnectionSettings(List.of("broker:9092"),"PLAINTEXT","NONE",Duration.ofSeconds(3));
    }
    private static SecurityContext context() {
        return new SecurityContext(new TenantContext(1L,"admin","ADMIN","Admin",1L),new AppContext(11L,"app-11","App11",1L),
                new SecurityActor(PrincipalType.SYS_USER,9001L,"Maintainer","INTERNAL"),Set.of(SecurityRoles.SUPER_ADMIN),Set.of(SecurityRoles.SUPER_ADMIN),List.of(),"mq-context-smoke");
    }
}

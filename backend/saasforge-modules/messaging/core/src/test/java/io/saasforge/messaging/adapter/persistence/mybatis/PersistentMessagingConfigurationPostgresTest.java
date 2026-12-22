package io.saasforge.messaging.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import io.saasforge.security.AppContext;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.adapter.persistence.mybatis.config.MessagingBindingMapper;
import io.saasforge.messaging.adapter.persistence.mybatis.config.MessagingBindingRevisionMapper;
import io.saasforge.messaging.adapter.persistence.mybatis.config.MessagingConfigurationActionMapper;
import io.saasforge.messaging.adapter.persistence.mybatis.config.MessagingConnectionMapper;
import io.saasforge.messaging.adapter.persistence.mybatis.config.MessagingConnectionRevisionMapper;
import io.saasforge.messaging.adapter.persistence.mybatis.config.MessagingSubscriptionMapper;
import io.saasforge.messaging.adapter.persistence.mybatis.config.MessagingSubscriptionRevisionMapper;
import io.saasforge.messaging.adapter.persistence.mybatis.config.MybatisPlusMessagingConnectionRepository;
import io.saasforge.messaging.adapter.persistence.mybatis.config.MybatisPlusMessagingBindingRepository;
import io.saasforge.messaging.adapter.persistence.mybatis.config.MybatisPlusMessagingSubscriptionRepository;
import io.saasforge.messaging.adapter.persistence.mybatis.config.MybatisPlusMessagingConfigurationActionWriter;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.config.ConnectionRevisionReference;
import io.saasforge.messaging.core.config.BindingRevisionReference;
import io.saasforge.messaging.core.config.CredentialUpdate;
import io.saasforge.messaging.core.config.KafkaConnectionSettings;
import io.saasforge.messaging.core.config.MessagingChannelDefinition;
import io.saasforge.messaging.core.config.MessagingHandlerDefinition;
import io.saasforge.messaging.core.config.MessagingConfigurationQuery;
import io.saasforge.messaging.core.config.MessagingConfigurationStatus;
import io.saasforge.messaging.core.config.MessagingInitialPosition;
import io.saasforge.messaging.core.config.SubscriptionSettings;
import io.saasforge.messaging.core.config.TopicDestination;
import io.saasforge.messaging.core.config.service.MessagingConnectionService;
import io.saasforge.messaging.core.config.service.MessagingBindingService;
import io.saasforge.messaging.core.config.service.MessagingSubscriptionService;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Clock;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class PersistentMessagingConfigurationPostgresTest {
    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18-alpine");
    static DriverManagerDataSource source;
    static JdbcTemplate jdbc;
    static MybatisPlusMessagingConnectionRepository connections;
    static MybatisPlusMessagingBindingRepository bindings;
    static MybatisPlusMessagingSubscriptionRepository subscriptions;
    static MybatisPlusMessagingConfigurationActionWriter actions;
    static MessagingConnectionService connectionService;
    static MessagingBindingService bindingService;
    static MessagingSubscriptionService subscriptionService;
    static TransactionTemplate transactions;
    static final AtomicLong IDS = new AtomicLong(10000);

    @BeforeAll
    static void initialize() throws Exception {
        source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        PlatformSchemaFixture.initialize(source);
        PlatformSchemaFixture.seedScope(source, 11L, 1L);
        PlatformSchemaFixture.seedScope(source, 22L, 2L);
        jdbc = new JdbcTemplate(source);
        var configuration = new MybatisConfiguration();
        for (var mapper : List.of(MessagingConnectionMapper.class, MessagingConnectionRevisionMapper.class,
                MessagingBindingMapper.class, MessagingBindingRevisionMapper.class, MessagingSubscriptionMapper.class,
                MessagingSubscriptionRevisionMapper.class, MessagingConfigurationActionMapper.class)) configuration.addMapper(mapper);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(configuration);
        var session = new SqlSessionTemplate(factory.getObject());
        var actionMapper = session.getMapper(MessagingConfigurationActionMapper.class);
        connections = new MybatisPlusMessagingConnectionRepository(session.getMapper(MessagingConnectionMapper.class), session.getMapper(MessagingConnectionRevisionMapper.class), actionMapper);
        bindings = new MybatisPlusMessagingBindingRepository(session.getMapper(MessagingBindingMapper.class), session.getMapper(MessagingBindingRevisionMapper.class), actionMapper);
        subscriptions = new MybatisPlusMessagingSubscriptionRepository(session.getMapper(MessagingSubscriptionMapper.class), session.getMapper(MessagingSubscriptionRevisionMapper.class));
        actions = new MybatisPlusMessagingConfigurationActionWriter(actionMapper);
        connectionService = new MessagingConnectionService(connections, actions, Clock.systemUTC(), IDS::incrementAndGet, settings -> { });
        bindingService = new MessagingBindingService(bindings, connections, actions, (c,o,ch,root) -> { throw new IllegalArgumentException("global use not registered in test"); },
                channel -> new MessagingChannelDefinition(channel, true), Clock.systemUTC(), IDS::incrementAndGet);
        subscriptionService = new MessagingSubscriptionService(subscriptions, bindings, connections, actions, code -> new MessagingHandlerDefinition(code,"async-job"), Clock.systemUTC(), IDS::incrementAndGet, settings -> { });
        transactions = new TransactionTemplate(new DataSourceTransactionManager(source));
    }

    @Test
    void nineOwnedTablesUseNoPhysicalForeignKeys() {
        for (var table : List.of("messaging_connection", "messaging_connection_revision", "messaging_binding", "messaging_binding_revision",
                "messaging_subscription", "messaging_subscription_revision", "messaging_configuration_action", "messaging_async_job_target", "messaging_subscription_observation")) {
            assertThat(jdbc.queryForObject("select to_regclass(?)::text", String.class, table)).isEqualTo(table);
        }
        assertThat(jdbc.queryForObject("select count(*) from pg_constraint where contype='f'", Long.class)).isZero();
    }

    @Test
    void sameCodeInTwoAppsAndGlobalUsesThreeIndependentNamespacesAndTrustedActors() {
        insertConnection(101, "APP", 11L, "shared");
        insertConnection(102, "APP", 22L, "shared");
        insertConnection(103, "GLOBAL", null, "shared");
        assertThat(jdbc.queryForObject("select count(*) from messaging_connection where code='shared'", Long.class)).isEqualTo(3L);
        assertThatThrownBy(() -> insertConnection(104, "APP", 11L, "shared")).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> insertConnection(105, "APP", null, "missing-app")).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> insertConnection(106, "GLOBAL", 11L, "forged-global")).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("update messaging_connection set updated_by=0 where id=101")).isInstanceOf(DataAccessException.class);
    }

    @Test
    void revisionAndActionBodiesCannotBeUpdatedOrDeleted() {
        insertConnection(201, "APP", 11L, "immutable");
        jdbc.update("""
                insert into messaging_connection_revision(id,scope,app_id,connection_id,revision_no,settings_payload,changed_by,created_at)
                values(202,'APP',11,201,1,'{"brokerType":"KAFKA","endpoints":["broker:9092"],"securityProtocol":"PLAINTEXT","authentication":"NONE","timeout":"PT3S"}',9001,now())
                """);
        jdbc.update("""
                insert into messaging_configuration_action(id,scope,app_id,resource_kind,resource_id,action,before_revision_id,after_revision_id,actor_id,operation_app_id,operation_tenant_id,occurred_at)
                values(203,'APP',11,'CONNECTION',201,'CREATE',null,202,9001,11,1,now())
                """);
        for (var table : List.of("messaging_connection_revision", "messaging_configuration_action")) {
            assertThatThrownBy(() -> jdbc.update("update " + table + " set app_id=22")).isInstanceOf(DataAccessException.class).hasMessageContaining("immutable");
            assertThatThrownBy(() -> jdbc.update("delete from " + table)).isInstanceOf(DataAccessException.class).hasMessageContaining("immutable");
        }
        assertThatThrownBy(() -> jdbc.update("""
                insert into messaging_connection_revision(id,scope,app_id,connection_id,revision_no,settings_payload,changed_by,created_at)
                values(204,'APP',11,201,1,'{}',9001,now())
                """)).isInstanceOf(DataAccessException.class);
    }

    @Test
    void repositoryRoundTripKeepsExactOwnersActivationHistoryAndImmutableSubscriptionIdentity() {
        for (var owner : List.of(MetadataOwner.app(11L), MetadataOwner.app(22L), MetadataOwner.global())) {
            var context = context(owner.appId() == null ? 11L : owner.appId());
            var root = transactions.execute(status -> connectionService.create(context, owner, "round-trip", "Connection", settings("broker:9092"), CredentialUpdate.clear()));
            var revision = connections.revisions(owner, root.id(), 1, 1).items().getFirst();
            var active = transactions.execute(status -> connectionService.activate(context, owner, root.id(), root.versionNo(), revision.id()));
            assertThat(connections.find(owner, root.id())).contains(active);
            assertThat(connections.wasActivated(owner, root.id(), revision.id())).isTrue();
            assertThat(connections.find(MetadataOwner.app(33L), root.id())).isEmpty();
            assertThat(connections.findByCode(owner, "round-trip")).contains(active);
            assertThat(connections.page(owner, new MessagingConfigurationQuery("round-trip", MessagingConfigurationStatus.ACTIVE, 1, 1)).items()).containsExactly(active);
            var b = transactions.execute(status -> bindingService.create(context, owner, "round-trip", "Jobs", "async-job",
                    new ConnectionRevisionReference(owner,revision.id()),new TopicDestination("jobs",null,null), MessagePublishMode.RELIABLE_OUTBOX));
            var br = bindings.revisions(owner,b.id(),1,1).items().getFirst();
            var ba = transactions.execute(status -> bindingService.activate(context,owner,b.id(),b.versionNo(),br.id()));
            transactions.execute(status -> bindingService.setDefault(context,owner,b.id(),ba.versionNo()));
            assertThat(bindings.findDefault(owner,"async-job")).isPresent();
            assertThat(bindings.wasActivated(owner,b.id(),br.id())).isTrue();
            var sub = transactions.execute(status -> subscriptionService.create(context,owner,"round-trip","Worker","pool",
                    new BindingRevisionReference(owner,br.id()),new SubscriptionSettings("async-job","jobs",null,null,MessagingInitialPosition.EARLIEST,1)));
            var sr = subscriptions.revisions(owner,sub.id(),1,1).items().getFirst();
            transactions.execute(status -> subscriptionService.activate(context,owner,sub.id(),sub.versionNo(),sr.id()));
            assertThat(subscriptions.findRevision(owner,sr.id())).contains(sr);
            assertThat(connections.hasActiveReferences(owner,root.id())).isTrue();
            assertThat(bindings.hasActiveReferences(owner,b.id())).isTrue();
            assertThatThrownBy(() -> jdbc.update("update messaging_binding_revision set changed_by=7 where id=?",br.id())).hasMessageContaining("immutable");
            assertThatThrownBy(() -> jdbc.update("delete from messaging_subscription_revision where id=?",sr.id())).hasMessageContaining("immutable");
        }
        assertThat(jdbc.queryForObject("select count(*) from messaging_configuration_action where operation_tenant_id=2 and app_id=22",Long.class)).isPositive();
    }

    @Test
    void failedActionRollsBackTheConfigurationRootAndRevisionTogether() {
        var service = new MessagingConnectionService(connections, action -> { throw new IllegalStateException("controlled action failure"); }, Clock.systemUTC(), IDS::incrementAndGet, settings -> { });
        assertThatThrownBy(() -> transactions.execute(status -> service.create(context(11L),MetadataOwner.app(11L),"rollback","Rollback",settings("broker:9092"),CredentialUpdate.clear())))
                .isInstanceOf(IllegalStateException.class);
        assertThat(connections.findByCode(MetadataOwner.app(11L),"rollback")).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from messaging_connection_revision r where not exists(select 1 from messaging_connection c where c.id=r.connection_id)",Long.class)).isZero();
    }

    @Test
    void aCommittedReferencePreventsConcurrentArchiveAfterTheConnectionLockIsReleased() throws Exception {
        var owner = MetadataOwner.app(11L);
        var context = context(11L);
        var root = transactions.execute(status -> connectionService.create(context,owner,"archive-race","Race",settings("broker:9092"),CredentialUpdate.clear()));
        var revision = connections.revisions(owner,root.id(),1,1).items().getFirst();
        var active = transactions.execute(status -> connectionService.activate(context,owner,root.id(),root.versionNo(),revision.id()));
        var locked = new CountDownLatch(1);
        var allowCommit = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var reference = executor.submit(() -> transactions.execute(status -> {
                connections.lock(owner,root.id()).orElseThrow();
                locked.countDown();
                var b = bindingService.create(context,owner,"archive-race","Race","async-job",new ConnectionRevisionReference(owner,revision.id()),new TopicDestination("jobs",null,null),MessagePublishMode.RELIABLE_OUTBOX);
                var br = bindings.revisions(owner,b.id(),1,1).items().getFirst();
                bindingService.activate(context,owner,b.id(),b.versionNo(),br.id());
                try { if (!allowCommit.await(5,TimeUnit.SECONDS)) throw new IllegalStateException("reference timeout"); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException(e); }
                return b;
            }));
            assertThat(locked.await(5,TimeUnit.SECONDS)).isTrue();
            var archive = executor.submit(() -> {
                var disabled = transactions.execute(status -> connectionService.disable(context,owner,active.id(),active.versionNo()));
                return transactions.execute(status -> connectionService.archive(context,owner,disabled.id(),disabled.versionNo()));
            });
            allowCommit.countDown();
            assertThat(reference.get(10,TimeUnit.SECONDS)).isNotNull();
            assertThatThrownBy(() -> archive.get(10,TimeUnit.SECONDS)).hasCauseInstanceOf(io.saasforge.error.ApplicationException.class);
            assertThat(connections.find(owner,root.id())).get().extracting(value -> value.status()).isEqualTo(MessagingConfigurationStatus.DISABLED);
        } finally { allowCommit.countDown(); }
    }

    private static KafkaConnectionSettings settings(String endpoint) {
        return new KafkaConnectionSettings(List.of(endpoint),"PLAINTEXT","NONE",Duration.ofSeconds(3));
    }
    private static SecurityContext context(Long app) {
        return new SecurityContext(new TenantContext(app==22L?2L:1L,"tenant",app==22L?"ORGANIZATION":"ADMIN","Tenant",1L),
                new AppContext(app,"app-"+app,"App "+app,1L),new SecurityActor(PrincipalType.SYS_USER,9001L,"Maintainer","INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),Set.of(SecurityRoles.SUPER_ADMIN),List.of(),"mq-config-pg-test");
    }

    @Test
    void partialCredentialTuplesAreRejected() {
        assertThatThrownBy(() -> jdbc.update("""
                insert into messaging_connection_revision(id,scope,app_id,connection_id,revision_no,settings_payload,credential_ciphertext,changed_by,created_at)
                values(300001,'APP',11,300000,1,'{}','partial-cipher',9001,now())
                """)).isInstanceOf(DataAccessException.class);
    }

    @Test
    void platformTargetsWithAppOwnersAreRejected() {
        assertThatThrownBy(() -> jdbc.update("""
                insert into messaging_async_job_target(id,job_id,execution_scope,tenant_id,source_app_id,binding_scope,binding_app_id,binding_revision_id,connection_id,connection_revision_id,accepted_at)
                values(300002,300003,'PLATFORM',1,null,'APP',11,300004,300005,300006,now())
                """)).isInstanceOf(DataAccessException.class);
    }

    @Test
    void legalConfigurationCodesAndWorkerGroupsRoundTripAtTheDeclaredLengthLimit() {
        String code="9._-"+"a".repeat(124);
        var owner=MetadataOwner.app(11L);
        var context=context(11L);
        var root=transactions.execute(status -> connectionService.create(context,owner,code,"Long code",settings("broker:9092"),CredentialUpdate.clear()));
        var cr=connections.revisions(owner,root.id(),1,1).items().getFirst();
        transactions.execute(status -> connectionService.activate(context,owner,root.id(),root.versionNo(),cr.id()));
        var b=transactions.execute(status -> bindingService.create(context,owner,code,"Long target","async-job",new ConnectionRevisionReference(owner,cr.id()),new TopicDestination("jobs",null,null),MessagePublishMode.RELIABLE_OUTBOX));
        var br=bindings.revisions(owner,b.id(),1,1).items().getFirst();
        var sub=transactions.execute(status -> subscriptionService.create(context,owner,code,"Long subscription",code,new BindingRevisionReference(owner,br.id()),new SubscriptionSettings("async-job","jobs",null,null,MessagingInitialPosition.EARLIEST,1)));
        assertThat(connections.findByCode(owner,code)).get().extracting(value -> value.id()).isEqualTo(root.id());
        assertThat(bindings.findByCode(owner,code)).contains(b);
        assertThat(subscriptions.findByCode(owner,code)).contains(sub);
        assertThat(sub.workerGroup()).hasSize(128);
    }

    private static void insertConnection(long id, String scope, Long app, String code) {
        jdbc.update("""
                insert into messaging_connection(id,scope,app_id,code,name,broker_type,status,active_revision_id,latest_revision_no,version_no,created_by,created_at,updated_by,updated_at)
                values(?,?,?,?,?,'KAFKA','DISABLED',null,1,0,9001,now(),9001,now())
                """, id, scope, app, code, code);
    }
}

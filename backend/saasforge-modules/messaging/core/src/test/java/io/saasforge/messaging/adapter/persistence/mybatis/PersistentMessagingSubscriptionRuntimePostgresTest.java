package io.saasforge.messaging.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.autoconfigure.MessagingConfigurationAutoConfiguration;
import io.saasforge.messaging.autoconfigure.MessagingConfigurationPersistenceAutoConfiguration;
import io.saasforge.messaging.core.MessagingNodeIdentity;
import io.saasforge.messaging.core.MessagingSubscriptionObservation;
import io.saasforge.messaging.core.SubscriptionNodeState;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.config.BindingRevisionReference;
import io.saasforge.messaging.core.config.ConnectionRevisionReference;
import io.saasforge.messaging.core.config.CredentialUpdate;
import io.saasforge.messaging.core.config.KafkaConnectionSettings;
import io.saasforge.messaging.core.config.MessagingChannelDefinition;
import io.saasforge.messaging.core.config.MessagingInitialPosition;
import io.saasforge.messaging.core.config.SubscriptionSettings;
import io.saasforge.messaging.core.config.TopicDestination;
import io.saasforge.messaging.core.config.service.MessagingConnectionService;
import io.saasforge.messaging.core.config.service.MessagingBindingService;
import io.saasforge.messaging.core.config.service.MessagingSubscriptionService;
import io.saasforge.messaging.port.MessageHandler;
import io.saasforge.messaging.port.config.MessagingConnectionRepository;
import io.saasforge.messaging.port.config.MessagingBindingRepository;
import io.saasforge.messaging.port.config.MessagingSubscriptionRepository;
import io.saasforge.messaging.port.config.MessagingSubscriptionCatalog;
import io.saasforge.messaging.port.config.MessagingSubscriptionObservationRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import javax.sql.DataSource;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PersistentMessagingSubscriptionRuntimePostgresTest {
    @Test void platformWorkersReadOnlyTheirAssignedPoolAcrossExplicitOwnersAndWriteRealPlatformObservations() throws Exception {
        try (var database=new PostgreSQLContainer("postgres:18-alpine")) {
            database.start();var source=new DriverManagerDataSource(database.getJdbcUrl(),database.getUsername(),database.getPassword());
            PlatformSchemaFixture.initialize(source);PlatformSchemaFixture.seedScope(source,11L,1L);PlatformSchemaFixture.seedScope(source,22L,2L);
            var handler=mock(MessageHandler.class);when(handler.consumerCode()).thenReturn("worker");when(handler.channelCode()).thenReturn("async-job");
            new ApplicationContextRunner().withBean(io.saasforge.messaging.port.config.MessagingConnectionSettingsValidator.class,() -> settings -> { })
                    .withBean(DataSource.class,() -> source).withBean(MessageHandler.class,() -> handler)
                    .withBean(MessagingChannelDefinition.class,() -> new MessagingChannelDefinition("async-job",true))
                    .withConfiguration(AutoConfigurations.of(MybatisPlusAutoConfiguration.class,DataSourceTransactionManagerAutoConfiguration.class,
                            TransactionAutoConfiguration.class,MessagingConfigurationPersistenceAutoConfiguration.class,MessagingConfigurationAutoConfiguration.class))
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        var connections=context.getBean(MessagingConnectionService.class);var bindings=context.getBean(MessagingBindingService.class);var subscriptions=context.getBean(MessagingSubscriptionService.class);
                        for (var owner:List.of(MetadataOwner.app(11L),MetadataOwner.app(22L),MetadataOwner.global())) {
                            var security=security(owner.appId()==null?11L:owner.appId());
                            var c=connections.create(security,owner,"same-code","Connection",new KafkaConnectionSettings(List.of("fixture:9092"),"PLAINTEXT","NONE",Duration.ofSeconds(3)),CredentialUpdate.clear());
                            var cr=context.getBean(MessagingConnectionRepository.class).revisions(owner,c.id(),1,1).items().getFirst();connections.activate(security,owner,c.id(),c.versionNo(),cr.id());
                            var b=bindings.create(security,owner,"same-code","Jobs","async-job",new ConnectionRevisionReference(owner,cr.id()),new TopicDestination("jobs",null,null),MessagePublishMode.RELIABLE_OUTBOX);
                            var br=context.getBean(MessagingBindingRepository.class).revisions(owner,b.id(),1,1).items().getFirst();bindings.activate(security,owner,b.id(),b.versionNo(),br.id());
                            var sub=subscriptions.create(security,owner,"same-code","Worker",Long.valueOf(22).equals(owner.appId())?"other-pool":"workers",
                                    new BindingRevisionReference(owner,br.id()),new SubscriptionSettings("worker","group",null,null,MessagingInitialPosition.EARLIEST,1));
                            var sr=context.getBean(MessagingSubscriptionRepository.class).revisions(owner,sub.id(),1,1).items().getFirst();subscriptions.activate(security,owner,sub.id(),sub.versionNo(),sr.id());
                        }
                        var node=new MessagingNodeIdentity(1L,"node-a","boot-a","workers");var catalog=context.getBean(MessagingSubscriptionCatalog.class);
                        var assigned=catalog.assigned(node,null,100);assertThat(assigned).hasSize(2);
                        assertThat(assigned).extracting(row -> row.owner()).containsExactlyInAnyOrder(MetadataOwner.app(11L),MetadataOwner.global());
                        var snapshots=assigned.stream().map(root -> catalog.resolve(node,root)).toList();
                        var snapshot=snapshots.stream().filter(s -> s.root().owner().equals(MetadataOwner.app(11L))).findFirst().orElseThrow();
                        var observations=context.getBean(MessagingSubscriptionObservationRepository.class);
                        observations.upsert(new MessagingSubscriptionObservation(7001L,snapshot.root().owner(),snapshot.root().id(),snapshot.revision().id(),node,SubscriptionNodeState.RUNNING,null,Instant.now(),Instant.now()));
                        var row=new JdbcTemplate(source).queryForMap("select scope,app_id,execution_scope,tenant_id,source_app_id,node_ref from messaging_subscription_observation where id=7001");
                        assertThat(row).containsEntry("scope","APP").containsEntry("app_id",11L).containsEntry("execution_scope","PLATFORM").containsEntry("tenant_id",1L).containsEntry("source_app_id",null).containsEntry("node_ref","node-a");
                        var owner=MetadataOwner.app(11L);
                        var reads=context.getBean(io.saasforge.messaging.port.config.MessagingConfigurationReadRepository.class);
                        assertThat(reads.observations(owner,snapshot.root().id(),1,20).items()).hasSize(1);
                        assertThat(reads.observations(MetadataOwner.app(22L),snapshot.root().id(),1,20).items()).isEmpty();
                        assertThat(reads.observations(MetadataOwner.global(),snapshot.root().id(),1,20).items()).isEmpty();
                        var actions=reads;
                        var kind=io.saasforge.messaging.core.config.MessagingResourceKind.SUBSCRIPTION;
                        assertThat(actions.actions(owner,kind,snapshot.root().id(),1,20).items()).extracting(action -> action.action().name()).containsExactly("ACTIVATE","CREATE");
                        assertThat(actions.actions(MetadataOwner.app(22L),kind,snapshot.root().id(),1,20).items()).isEmpty();
                        assertThat(actions.actions(MetadataOwner.global(),kind,snapshot.root().id(),1,20).items()).isEmpty();
                        var references=reads;
                        var summary=references.references(owner,io.saasforge.messaging.core.config.MessagingResourceKind.CONNECTION,snapshot.target().reference().connectionId()).orElseThrow();
                        assertThat(summary.activeSubscriptions()).isEqualTo(1);
                        assertThat(summary.brokerBacklog()).isEqualTo("UNKNOWN");
                        assertThat(references.references(MetadataOwner.app(22L),io.saasforge.messaging.core.config.MessagingResourceKind.CONNECTION,snapshot.target().reference().connectionId())).isEmpty();
                        var draining=subscriptions.drain(security(11L),owner,snapshot.root().id(),snapshot.root().versionNo());
                        assertThat(catalog.resolve(node,draining).draining()).isTrue();
                        assertThat(reads.draining(owner,draining.id())).isTrue();
                        assertThat(reads.draining(MetadataOwner.app(22L),draining.id())).isFalse();
                        assertThat(actions.actions(owner,kind,draining.id(),1,1).items().getFirst().action().name()).isEqualTo("DRAIN");
                    });
        }
    }
    private static SecurityContext security(Long app) {
        return new SecurityContext(new TenantContext(app==22L?2L:1L,"tenant",app==22L?"ORGANIZATION":"ADMIN","Tenant",1L),new AppContext(app,"app-"+app,"App",1L),
                new SecurityActor(PrincipalType.SYS_USER,9001L,"Maintainer","INTERNAL"),Set.of(SecurityRoles.SUPER_ADMIN),Set.of(SecurityRoles.SUPER_ADMIN),List.of(),"runtime-pg");
    }
}

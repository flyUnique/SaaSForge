package io.saasforge.app.messaging;

import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.config.BindingRevisionReference;
import io.saasforge.messaging.core.config.ConnectionRevisionReference;
import io.saasforge.messaging.core.config.CredentialUpdate;
import io.saasforge.messaging.core.config.KafkaAuthentication;
import io.saasforge.messaging.core.config.KafkaConnectionSettings;
import io.saasforge.messaging.core.config.KafkaSecurityProtocol;
import io.saasforge.messaging.core.config.MessagingConfigurationQuery;
import io.saasforge.messaging.core.config.MessagingConfigurationStatus;
import io.saasforge.messaging.core.config.MessagingCredentialKind;
import io.saasforge.messaging.core.config.MessagingInitialPosition;
import io.saasforge.messaging.core.config.RocketMqConnectionSettings;
import io.saasforge.messaging.core.config.SubscriptionSettings;
import io.saasforge.messaging.core.config.TopicDestination;
import io.saasforge.messaging.core.config.service.MessagingBindingService;
import io.saasforge.messaging.core.config.service.MessagingConnectionService;
import io.saasforge.messaging.core.config.service.MessagingSubscriptionService;
import io.saasforge.messaging.port.config.MessagingBindingRepository;
import io.saasforge.messaging.port.config.MessagingConnectionRepository;
import io.saasforge.messaging.port.config.MessagingSubscriptionRepository;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.security.AppContext;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Closed test catalog: setup calls the real management services, never writes messaging state through SQL. */
final class PersistentMessagingAcceptanceFixture {
    static final long ACTOR = 90001L;
    static final String WORKERS = "acceptance-workers";
    static final String NOTIFICATION_WORKERS = "notification-acceptance-workers";
    private PersistentMessagingAcceptanceFixture() { }

    static void registerActor(JdbcTemplate jdbc) {
        jdbc.update("""
                insert into sys_user(id,user_type,username,display_name,status,created_at,updated_at,
                  created_by_type,created_by_id,created_execution_reference,updated_by_type,updated_by_id,updated_execution_reference)
                values (?,'INTERNAL','mq-acceptance','Registered MQ fixture operator','ACTIVE',now(),now(),
                  'SYSTEM',null,'acceptance:messaging:bootstrap','SYSTEM',null,'acceptance:messaging:bootstrap')
                on conflict(id) do nothing
                """, ACTOR);
    }

    static SecurityContext authority(JdbcTemplate jdbc, long app) {
        if (!List.of(11L,22L).contains(app)) throw new IllegalArgumentException("unregistered fixture App");
        var registered = jdbc.queryForMap("select app_code,app_name,version_no from sys_app where id=? and status='ACTIVE'",app);
        var admin = jdbc.queryForMap("select tenant_code,tenant_name,tenant_type from sys_tenant where id=1 and status='ACTIVE'");
        if (!"ADMIN".equals(admin.get("tenant_type")) || jdbc.queryForObject("select count(*) from sys_user where id=? and status='ACTIVE'",Long.class,ACTOR)!=1) throw new IllegalStateException("fixture registration missing");
        return new SecurityContext(new TenantContext(1L,admin.get("tenant_code").toString(),"ADMIN",admin.get("tenant_name").toString(),0L),
                new AppContext(app,registered.get("app_code").toString(),registered.get("app_name").toString(),((Number)registered.get("version_no")).longValue()),
                new SecurityActor(PrincipalType.SYS_USER,ACTOR,"Registered MQ fixture operator","INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),Set.of(),List.of(new SecurityDataScope("messaging",DataScopeType.ALL,null)),"trace-mq-fixture");
    }

    static Map<String,Object> configure(ApplicationContext context,String broker,String address,String topic,String channel,String consumer,boolean disablePrevious) {
        return configure(context,broker,address,topic,channel,consumer,disablePrevious,topic);
    }
    static Map<String,Object> configure(ApplicationContext context,String broker,String address,String topic,String channel,String consumer,boolean disablePrevious,String logicalCode) {
        var jdbc=context.getBean(JdbcTemplate.class);registerActor(jdbc);
        String workers="async-job".equals(channel)?NOTIFICATION_WORKERS:WORKERS;
        var connections=context.getBean(MessagingConnectionService.class);var connectionStore=context.getBean(MessagingConnectionRepository.class);
        var bindings=context.getBean(MessagingBindingService.class);var bindingStore=context.getBean(MessagingBindingRepository.class);
        var subscriptions=context.getBean(MessagingSubscriptionService.class);var subscriptionStore=context.getBean(MessagingSubscriptionRepository.class);
        var result=new LinkedHashMap<String,Object>();
        for(long app:List.of(11L,22L)) {
            var caller=authority(jdbc,app);var owner=MetadataOwner.app(app);String code=logicalCode;
            var existing=connectionStore.findByCode(owner,code);
            if(existing.isPresent()) {
                result.put(Long.toString(app),Map.of("connectionId",existing.orElseThrow().id().toString(),"reloaded",true));
                continue;
            }
            if(disablePrevious) {
                for(var old:subscriptionStore.page(owner,new MessagingConfigurationQuery(null,MessagingConfigurationStatus.ACTIVE,1,100)).items()) {
                    if (old.workerGroup().equals(workers)) subscriptions.disable(caller,owner,old.id(),old.versionNo());
                }
            }
            var settings=switch(broker) {
                case "kafka" -> new KafkaConnectionSettings(List.of(address),KafkaSecurityProtocol.PLAINTEXT,KafkaAuthentication.NONE,Duration.ofSeconds(3));
                case "rocketmq" -> new RocketMqConnectionSettings(List.of(address),"acceptance-publisher",false,MessagingCredentialKind.NONE,Duration.ofSeconds(3));
                default -> throw new IllegalArgumentException("unsupported fixture Broker");
            };
            var connection=connections.create(caller,owner,code,"Fixture "+broker,settings,CredentialUpdate.clear());
            var cr=connectionStore.revisions(owner,connection.id(),1,1).items().getFirst();
            connection=connections.activate(caller,owner,connection.id(),connection.versionNo(),cr.id());
            var binding=bindings.create(caller,owner,code,"Fixture "+channel,channel,new ConnectionRevisionReference(owner,cr.id()),
                    new TopicDestination(topic(topic,app),"rocketmq".equals(broker)?consumer:null,null),MessagePublishMode.RELIABLE_OUTBOX);
            var br=bindingStore.revisions(owner,binding.id(),1,1).items().getFirst();
            binding=bindings.activate(caller,owner,binding.id(),binding.versionNo(),br.id());
            binding=bindings.setDefault(caller,owner,binding.id(),binding.versionNo());
            var subscription=subscriptions.create(caller,owner,code,"Fixture "+consumer,workers,new BindingRevisionReference(owner,br.id()),
                    new SubscriptionSettings(consumer,"workers",null,null,MessagingInitialPosition.EARLIEST,1));
            var sr=subscriptionStore.revisions(owner,subscription.id(),1,1).items().getFirst();
            subscription=subscriptions.activate(caller,owner,subscription.id(),subscription.versionNo(),sr.id());
            result.put(Long.toString(app),Map.of("connectionId",connection.id().toString(),"bindingId",binding.id().toString(),"revisionId",br.id().toString(),"subscriptionId",subscription.id().toString(),"physicalGroup",sr.physicalGroup()));
        }
        return result;
    }
    static void createEffectTables(JdbcTemplate jdbc) {
        jdbc.execute("""
                create table mq_acceptance_request(tenant_id bigint not null,source_app_id bigint not null,request_key text not null,
                  fail_consumer boolean not null,block_consumer boolean not null,primary key(tenant_id,source_app_id,request_key));
                create table mq_acceptance_attempt(id bigint primary key,tenant_id bigint not null,source_app_id bigint not null,
                  connection_id bigint not null,message_id text not null,execution_ref text not null,attempted_at timestamptz not null default now());
                create table mq_acceptance_effect(tenant_id bigint not null,source_app_id bigint not null,connection_id bigint not null,message_id text not null,
                  request_key text not null,payload text not null,trace_id text not null,marker text not null,
                  primary key(tenant_id,source_app_id,connection_id,message_id));
                """);
    }
    static Object managementCommand(ApplicationContext context,String[] command) {
        var jdbc=context.getBean(JdbcTemplate.class);var caller=authority(jdbc,11L);var owner=MetadataOwner.app(11L);
        var subscriptionStore=context.getBean(MessagingSubscriptionRepository.class);var subscriptions=context.getBean(MessagingSubscriptionService.class);
        var bindingStore=context.getBean(MessagingBindingRepository.class);
        if ("default".equals(command[1])) {
            var root=bindingStore.findByCode(owner,command[2]).orElseThrow();
            var saved=context.getBean(MessagingBindingService.class).setDefault(caller,owner,root.id(),root.versionNo());
            return Map.of("id",saved.id().toString(),"versionNo",Long.toString(saved.versionNo()));
        }
        if ("add-subscription".equals(command[1])) {
            var binding=bindingStore.findByCode(owner,command[2]).orElseThrow();String code=command[2]+"-extra";
            var root=subscriptions.create(caller,owner,code,"Dynamic fixture",WORKERS,new BindingRevisionReference(owner,binding.activeRevisionId()),
                    new SubscriptionSettings("acceptance","additional-workers",null,null,MessagingInitialPosition.EARLIEST,1));
            var revision=subscriptionStore.revisions(owner,root.id(),1,1).items().getFirst();
            subscriptions.activate(caller,owner,root.id(),root.versionNo(),revision.id());
            return Map.of("id",root.id().toString(),"code",code,"physicalGroup",revision.physicalGroup());
        }
        String code="subscription".equals(command[1])?command[3]:command[2];
        var root=subscriptionStore.findByCode(owner,code).orElseThrow();
        if ("observations".equals(command[1])) return context.getBean(io.saasforge.messaging.core.config.service.MessagingConfigurationQueryService.class).observations(caller,owner,root.id(),1,100);
        var saved=switch(command[2]) {
            case "drain" -> subscriptions.drain(caller,owner,root.id(),root.versionNo());
            case "disable" -> subscriptions.disable(caller,owner,root.id(),root.versionNo());
            case "activate" -> subscriptions.activate(caller,owner,root.id(),root.versionNo(),root.activeRevisionId());
            default -> throw new IllegalArgumentException("unknown fixture subscription action");
        };
        return Map.of("id",saved.id().toString(),"status",saved.status().name(),"versionNo",Long.toString(saved.versionNo()));
    }
    static String topic(String base,long app) { return app==11?base:base+"_app22"; }
}

package io.saasforge.app.messaging;

import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.config.BindingRevisionReference;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.messaging.core.config.ConnectionRevisionReference;
import io.saasforge.messaging.core.config.CredentialUpdate;
import io.saasforge.messaging.core.config.MessagingInitialPosition;
import io.saasforge.messaging.core.config.RabbitConnectionSettings;
import io.saasforge.messaging.core.config.RabbitDestination;
import io.saasforge.messaging.core.config.SubscriptionSettings;
import io.saasforge.messaging.core.config.service.MessagingBindingService;
import io.saasforge.messaging.core.config.service.MessagingConnectionService;
import io.saasforge.messaging.core.config.service.MessagingSubscriptionService;
import io.saasforge.messaging.port.config.MessagingBindingRepository;
import io.saasforge.messaging.port.config.MessagingConnectionRepository;
import io.saasforge.messaging.port.config.MessagingSubscriptionRepository;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.security.SecurityContext;
import org.springframework.context.ApplicationContext;
import java.time.Duration;
import java.util.List;

/** Test-owned topology provisioning followed by normal persisted configuration admission. */
public final class RabbitPersistentMessagingFixture {
    public static final String WORKERS = "rabbit-acceptance-workers";
    private RabbitPersistentMessagingFixture() { }

    public static void configure(ApplicationContext context, SecurityContext caller, String host, int port,
            int managementPort, String username, String password, String prefix) throws Exception {
        var owner=MetadataOwner.app(caller.appId());
        var connections=context.getBean(MessagingConnectionService.class);
        var connectionStore=context.getBean(MessagingConnectionRepository.class);
        var bindings=context.getBean(MessagingBindingService.class);
        var bindingStore=context.getBean(MessagingBindingRepository.class);
        var subscriptions=context.getBean(MessagingSubscriptionService.class);
        var subscriptionStore=context.getBean(MessagingSubscriptionRepository.class);
        String connectionCode=prefix+"-rabbit";
        if (connectionStore.findByCode(owner,connectionCode).isPresent()) return;
        var vault=context.getBean(CredentialManagementService.class);
        var scope=CredentialScope.app(caller.appId());
        var material=new CredentialMaterial.UsernamePassword(username,password);
        var amqp=vault.create(caller,new CreateCredentialCommand(scope,prefix+"-amqp",prefix+" AMQP",material,null));
        var management=vault.create(caller,new CreateCredentialCommand(scope,prefix+"-management",prefix+" management",material,null));
        var connection=connections.create(caller,owner,connectionCode,"Owned Rabbit acceptance",
                new RabbitConnectionSettings(List.of(host+":"+port),"/",false,Duration.ofSeconds(5),"http://"+host+":"+managementPort),
                CredentialUpdate.bind(amqp.id(),management.id()));
        var cr=connectionStore.revisions(owner,connection.id(),1,1).items().getFirst();
        connections.activate(caller,owner,connection.id(),connection.versionNo(),cr.id());
        var factory=new com.rabbitmq.client.ConnectionFactory();
        factory.setHost(host);factory.setPort(port);factory.setUsername(username);factory.setPassword(password);
        factory.setConnectionTimeout(5000);factory.setHandshakeTimeout(5000);factory.setAutomaticRecoveryEnabled(false);
        try (var nativeConnection=factory.newConnection();var topology=nativeConnection.createChannel()) {
            for (String channel:List.of("domain-event","async-job")) {
                String code=prefix+"-"+channel;
                String exchange=prefix+"-app-"+caller.appId()+"-"+channel;
                topology.exchangeDeclare(exchange,"direct",true);
                var binding=bindings.create(caller,owner,code,"Owned "+channel,channel,
                        new ConnectionRevisionReference(owner,cr.id()),new RabbitDestination(exchange,channel),MessagePublishMode.RELIABLE_OUTBOX);
                var br=bindingStore.revisions(owner,binding.id(),1,1).items().getFirst();
                binding=bindings.activate(caller,owner,binding.id(),binding.versionNo(),br.id());
                bindings.setDefault(caller,owner,binding.id(),binding.versionNo());
                var subscription=subscriptions.create(caller,owner,code,"Owned "+channel,WORKERS,
                        new BindingRevisionReference(owner,br.id()),new SubscriptionSettings(channel,null,code,channel,MessagingInitialPosition.NONE,1));
                var sr=subscriptionStore.revisions(owner,subscription.id(),1,1).items().getFirst();
                topology.queueDeclare(sr.physicalQueue(),true,false,false,null);
                topology.queueBind(sr.physicalQueue(),exchange,channel);
                subscriptions.activate(caller,owner,subscription.id(),subscription.versionNo(),sr.id());
            }
        }
    }
}

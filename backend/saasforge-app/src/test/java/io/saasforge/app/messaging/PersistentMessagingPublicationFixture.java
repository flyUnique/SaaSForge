package io.saasforge.app.messaging;

import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.MessageTargetReference;
import io.saasforge.messaging.core.config.ConnectionRevisionReference;
import io.saasforge.messaging.core.config.CredentialUpdate;
import io.saasforge.messaging.core.config.KafkaAuthentication;
import io.saasforge.messaging.core.config.KafkaConnectionSettings;
import io.saasforge.messaging.core.config.KafkaSecurityProtocol;
import io.saasforge.messaging.core.config.TopicDestination;
import io.saasforge.messaging.core.config.service.MessagingBindingService;
import io.saasforge.messaging.core.config.service.MessagingConnectionService;
import io.saasforge.messaging.port.config.MessagingBindingRepository;
import io.saasforge.messaging.port.config.MessagingConnectionRepository;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.security.SecurityContext;
import org.springframework.context.ApplicationContext;
import java.time.Duration;
import java.util.List;

/** Real persisted configuration for admission/retention tests that do not execute Broker I/O. */
public final class PersistentMessagingPublicationFixture {
    private PersistentMessagingPublicationFixture() { }
    public static MessageTargetReference configureKafkaDefault(ApplicationContext context, SecurityContext caller, String code) {
        var owner=MetadataOwner.app(caller.appId());
        var connections=context.getBean(MessagingConnectionService.class);
        var connectionStore=context.getBean(MessagingConnectionRepository.class);
        var bindings=context.getBean(MessagingBindingService.class);
        var bindingStore=context.getBean(MessagingBindingRepository.class);
        var existing=bindingStore.findByCode(owner,code);
        if (existing.isPresent()) {
            var br=bindingStore.findRevision(owner,existing.orElseThrow().activeRevisionId()).orElseThrow();
            return new MessageTargetReference(owner,br.id(),br.connectionId(),br.connection().revisionId());
        }
        var connection=connections.create(caller,owner,code,"Controlled publication fixture",
                new KafkaConnectionSettings(List.of("127.0.0.1:1"),KafkaSecurityProtocol.PLAINTEXT,KafkaAuthentication.NONE,Duration.ofSeconds(3)),CredentialUpdate.clear());
        var cr=connectionStore.revisions(owner,connection.id(),1,1).items().getFirst();
        connections.activate(caller,owner,connection.id(),connection.versionNo(),cr.id());
        var binding=bindings.create(caller,owner,code,"Controlled event admission","domain-event",
                new ConnectionRevisionReference(owner,cr.id()),new TopicDestination("controlled-events",null,null),MessagePublishMode.RELIABLE_OUTBOX);
        var br=bindingStore.revisions(owner,binding.id(),1,1).items().getFirst();
        binding=bindings.activate(caller,owner,binding.id(),binding.versionNo(),br.id());
        bindings.setDefault(caller,owner,binding.id(),binding.versionNo());
        return new MessageTargetReference(owner,br.id(),br.connectionId(),cr.id());
    }
}

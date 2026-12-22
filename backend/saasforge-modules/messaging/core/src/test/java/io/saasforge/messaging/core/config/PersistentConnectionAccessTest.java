package io.saasforge.messaging.core.config;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.adapter.runtime.PersistentMessagingConnectionAccessResolver;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessagePublishCommand;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.MessageTargetSelector;
import io.saasforge.messaging.core.MessagingTargetResolver;
import io.saasforge.messaging.core.config.service.MessagingBindingService;
import io.saasforge.messaging.core.config.service.MessagingConnectionService;
import io.saasforge.security.ExecutionScope;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PersistentConnectionAccessTest {
    @Test void anonymousAccessIsRejectedAfterTheConnectionIsDisabled() {
        var owner=MetadataOwner.app(11L);var context=MessagingConfigurationServiceTest.context(11L);
        var connections=new MessagingConfigurationServiceTest.MemoryConnections();var bindings=new MessagingBindingServiceTest.MemoryBindings();
        var ids=new AtomicLong(9000);
        var service=new MessagingConnectionService(connections, action -> { }, Clock.systemUTC(), ids::incrementAndGet, settings -> { });
        var bindingService=new MessagingBindingService(bindings,connections,action -> { },(c,o,ch,r) -> { throw new IllegalArgumentException("unused global fixture"); },
                code -> new MessagingChannelDefinition(code,true),Clock.systemUTC(),ids::incrementAndGet);
        var root=service.create(context,owner,"public","Public",
                new KafkaConnectionSettings(List.of("fixture:9092"),"PLAINTEXT","NONE",Duration.ofSeconds(3)),
                CredentialUpdate.clear());
        var cr=connections.revisions(owner,root.id(),1,1).items().getFirst();
        var active=service.activate(context,owner,root.id(),root.versionNo(),cr.id());
        var binding=bindingService.create(context,owner,"jobs","Jobs","async-job",new ConnectionRevisionReference(owner,cr.id()),new TopicDestination("jobs",null,null),MessagePublishMode.RELIABLE_OUTBOX);
        var br=bindings.revisions(owner,binding.id(),1,1).items().getFirst();
        var enabled=bindingService.activate(context,owner,binding.id(),binding.versionNo(),br.id());
        bindingService.setDefault(context,owner,enabled.id(),enabled.versionNo());
        var targets=new MessagingTargetResolver(connections,bindings);
        var command=new MessagePublishCommand(ExecutionScope.APP,"async-job","key",1L,11L,"trace",Map.of(),"{}");
        var target=targets.resolve(command,MessageTargetSelector.defaultTarget());
        MessageEnvelope envelope=command.toEnvelope("message",target.channel().brokerType(),Clock.systemUTC().instant(),target.reference());
        var accessResolver=new PersistentMessagingConnectionAccessResolver(targets,connections,null,null);
        var access=accessResolver.resolve(target,envelope);
        assertThat(access.withMaterial(java.util.function.Function.identity())).isEqualTo(BrokerCredentials.none());
        service.disable(context,owner,root.id(),active.versionNo());
        assertThatThrownBy(() -> access.withMaterial(java.util.function.Function.identity())).hasMessageContaining("UNAVAILABLE");
    }
}

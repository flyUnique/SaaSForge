package io.saasforge.messaging.core.config;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.MessagePublishCommand;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.MessageTargetSelector;
import io.saasforge.messaging.core.MessagingTargetResolver;
import io.saasforge.messaging.core.config.service.MessagingBindingService;
import io.saasforge.messaging.core.config.service.MessagingConnectionService;
import io.saasforge.messaging.core.config.service.MessagingConfigurationErrors;
import io.saasforge.security.ExecutionScope;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PersistentMessagingTargetTest {
    private final AtomicLong ids = new AtomicLong(10000);
    private final MessagingConfigurationServiceTest.MemoryConnections connections = new MessagingConfigurationServiceTest.MemoryConnections();
    private final MessagingBindingServiceTest.MemoryBindings bindings = new MessagingBindingServiceTest.MemoryBindings();
    private final List<MessagingConfigurationAction> actions = new ArrayList<>();
    private final MessagingConnectionService connectionService = new MessagingConnectionService(connections, actions::add, Clock.systemUTC(), ids::incrementAndGet, settings -> { });
    private final MessagingBindingService bindingService = new MessagingBindingService(bindings,connections,actions::add,
            (c,o,ch,r) -> { throw MessagingConfigurationErrors.forbidden(); },ch -> new MessagingChannelDefinition(ch,true),Clock.systemUTC(),ids::incrementAndGet);
    private final MessagingTargetResolver resolver = new MessagingTargetResolver(connections,bindings);

    @Test void appDefaultsNeverFallBackToGlobalAndTwoAppsResolveTheirOwnClusters() {
        var global = target(MetadataOwner.global(),"primary","global:9092");
        assertThatThrownBy(() -> resolver.resolve(command(11L),MessageTargetSelector.defaultTarget())).hasMessageContaining("UNAVAILABLE");
        var first = target(MetadataOwner.app(11L),"primary","one:9092");
        var second = target(MetadataOwner.app(22L),"primary","two:9092");
        assertThat(resolver.resolve(command(11L),MessageTargetSelector.defaultTarget()).reference().bindingRevisionId()).isEqualTo(first.activeRevisionId());
        assertThat(resolver.resolve(command(22L),MessageTargetSelector.defaultTarget()).reference().bindingRevisionId()).isEqualTo(second.activeRevisionId());
        var platform = new MessagePublishCommand(ExecutionScope.PLATFORM,"async-job","job",1L,null,"trace",Map.of(),"{}");
        assertThat(resolver.resolve(platform,MessageTargetSelector.defaultTarget()).reference().bindingRevisionId()).isEqualTo(global.activeRevisionId());
    }
    @Test void retriesKeepTheAcceptedTargetAfterTheDefaultSwitchesAndRevocationNeverReroutes() {
        var first = target(MetadataOwner.app(11L),"primary","one:9092");
        var accepted = resolver.resolve(command(11L),MessageTargetSelector.defaultTarget());
        var second = target(MetadataOwner.app(11L),"secondary","two:9092");
        assertThat(resolver.resolve(command(11L),MessageTargetSelector.defaultTarget()).reference().bindingRevisionId()).isEqualTo(second.activeRevisionId());
        assertThat(resolver.restore(ExecutionScope.APP,1L,11L,accepted.reference())).isEqualTo(accepted);
        var current = bindings.find(first.owner(),first.id()).orElseThrow();
        bindingService.disable(MessagingConfigurationServiceTest.context(11L),first.owner(),first.id(),current.versionNo());
        assertThatThrownBy(() -> resolver.restore(ExecutionScope.APP,1L,11L,accepted.reference())).hasMessageContaining("UNAVAILABLE");
    }
    @Test void explicitTargetSelectionRequiresTheSameTrustedAppAndUsePermission() {
        target(MetadataOwner.app(11L),"primary","one:9092");
        assertThatThrownBy(() -> resolver.resolve(command(11L),MessageTargetSelector.named("primary",MessagingConfigurationServiceTest.context(22L))))
                .hasMessageContaining("FORBIDDEN");
        assertThat(resolver.resolve(command(11L),MessageTargetSelector.named("primary",MessagingConfigurationServiceTest.context(11L))).channel().channelCode()).isEqualTo("async-job");
    }
    @Test void disabledAppDefaultDoesNotSelectTheAvailableGlobalDefault() {
        target(MetadataOwner.global(),"primary","global:9092");
        var app=target(MetadataOwner.app(11L),"primary","app:9092");
        bindingService.disable(MessagingConfigurationServiceTest.context(11L),app.owner(),app.id(),app.versionNo());
        assertThatThrownBy(() -> resolver.resolve(command(11L),MessageTargetSelector.defaultTarget())).hasMessageContaining("UNAVAILABLE");
    }

    @Test void aReferenceCannotBorrowAnotherAppsTargetOrInventAConnectionIdentity() {
        target(MetadataOwner.app(11L),"primary","one:9092");
        var accepted=resolver.resolve(command(11L),MessageTargetSelector.defaultTarget());
        assertThatThrownBy(() -> resolver.restore(ExecutionScope.APP,1L,22L,accepted.reference())).hasMessageContaining("FORBIDDEN");
        var forged=new io.saasforge.messaging.core.MessageTargetReference(accepted.reference().bindingOwner(),accepted.reference().bindingRevisionId(),999L,accepted.reference().connectionRevisionId());
        assertThatThrownBy(() -> resolver.restore(ExecutionScope.APP,1L,11L,forged)).hasMessageContaining("FORBIDDEN");
        assertThatThrownBy(() -> resolver.restore(ExecutionScope.APP,1L,11L,null)).hasMessageContaining("UNAVAILABLE");
    }

    @Test void reliablePublicationStoresTheExactResolvedReferenceBeforeAnyNetworkCall() {
        var binding=target(MetadataOwner.app(11L),"primary","one:9092");
        var outbox=org.mockito.Mockito.mock(io.saasforge.messaging.port.MessageOutboxRepository.class);
        org.mockito.Mockito.when(outbox.insert(org.mockito.ArgumentMatchers.any())).thenReturn(901L);
        var network=new java.util.concurrent.atomic.AtomicInteger();
        var publisher=new io.saasforge.messaging.core.DefaultMessagePublisher(resolver,(resolved,envelope) -> network.incrementAndGet(),outbox,() -> "msg-1",Clock.systemUTC(),org.springframework.transaction.support.TransactionOperations.withoutTransaction());
        var envelope=publisher.publish(command(11L));
        var captured=org.mockito.ArgumentCaptor.forClass(io.saasforge.messaging.core.MessageOutboxMessage.class);
        org.mockito.Mockito.verify(outbox).insert(captured.capture());
        assertThat(envelope.target().bindingRevisionId()).isEqualTo(binding.activeRevisionId());
        assertThat(captured.getValue().target()).isEqualTo(envelope.target());
        assertThat(network).hasValue(0);
    }

    @Test void requiredPublicationWithNoTargetWritesNothing() {
        var outbox=org.mockito.Mockito.mock(io.saasforge.messaging.port.MessageOutboxRepository.class);
        var publisher=new io.saasforge.messaging.core.DefaultMessagePublisher(resolver,(resolved,envelope) -> { throw new AssertionError("no target must never send"); },outbox,() -> "msg-1",Clock.systemUTC(),org.springframework.transaction.support.TransactionOperations.withoutTransaction());
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThatThrownBy(() -> publisher.publishRequired(command(11L))).hasMessageContaining("UNAVAILABLE");
        } finally { org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false); }
        org.mockito.Mockito.verifyNoInteractions(outbox);
    }

    @Test void subscriptionBootstrapResolvesMetadataWithAnExplicitPlatformNodeAndNoInventedMessageTenant() {
        var owner=MetadataOwner.app(11L);var binding=target(owner,"primary","one:9092");
        var node=new io.saasforge.messaging.core.MessagingNodeIdentity(1L,"node","boot","workers");
        var snapshot=resolver.configurationTarget(node,owner,binding.activeRevisionId());
        assertThat(snapshot.reference().bindingOwner()).isEqualTo(owner);
        assertThat(snapshot.reference().bindingRevisionId()).isEqualTo(binding.activeRevisionId());
        assertThat(snapshot.connectionOwner()).isEqualTo(owner);
    }

    @Test void configuredSourceMustProveItsExactCodeAndNeverFallsBackToTheDefault() {
        var primary = target(MetadataOwner.app(11L), "primary", "one:9092");
        target(MetadataOwner.app(11L), "secondary", "two:9092");
        var checks = new java.util.concurrent.atomic.AtomicInteger();
        var configured = new MessageTargetSelector.ConfiguredTarget("primary", (command, code) -> {
            assertThat(command.sourceAppId()).isEqualTo(11L);
            assertThat(code).isEqualTo("primary");
            checks.incrementAndGet();
        });
        assertThat(resolver.resolve(command(11L), configured).reference().bindingRevisionId()).isEqualTo(primary.activeRevisionId());
        assertThat(checks).hasValue(1);
        assertThatThrownBy(() -> resolver.resolve(command(11L), new MessageTargetSelector.ConfiguredTarget("primary", (c, code) -> {
            throw MessagingConfigurationErrors.forbidden();
        }))).hasMessageContaining("FORBIDDEN");
        bindingService.disable(MessagingConfigurationServiceTest.context(11L), primary.owner(), primary.id(), primary.versionNo() + 1);
        assertThatThrownBy(() -> resolver.resolve(command(11L), configured)).hasMessageContaining("UNAVAILABLE");
    }

    @Test void ordinarySystemNamedSelectionCannotBorrowConfiguredSourceAuthority() {
        target(MetadataOwner.app(11L), "primary", "one:9092");
        var user = MessagingConfigurationServiceTest.context(11L);
        var system = io.saasforge.security.SecurityContext.systemExecution(user.tenantContext(), user.appContext(), "trace", "event:1", java.util.Set.of("messaging:binding:use"));
        assertThatThrownBy(() -> resolver.resolve(command(11L), MessageTargetSelector.named("primary", system))).hasMessageContaining("FORBIDDEN");
    }

    @Test void anExternalPublishedReferenceBlocksArchiveUntilItIsRemoved() {
        var selected = target(MetadataOwner.app(11L), "primary", "one:9092");
        var retained = new java.util.concurrent.atomic.AtomicBoolean(true);
        var service = new MessagingBindingService(bindings, connections, actions::add,
                (c, o, ch, r) -> { throw MessagingConfigurationErrors.forbidden(); }, ch -> new MessagingChannelDefinition(ch, true),
                Clock.systemUTC(), ids::incrementAndGet, List.of((owner, code) -> owner.equals(selected.owner()) && code.equals("primary") && retained.get()));
        var disabled = service.disable(MessagingConfigurationServiceTest.context(11L), selected.owner(), selected.id(), selected.versionNo());
        var cleared = service.clearDefault(MessagingConfigurationServiceTest.context(11L), disabled.owner(), disabled.id(), disabled.versionNo());
        assertThatThrownBy(() -> service.archive(MessagingConfigurationServiceTest.context(11L), cleared.owner(), cleared.id(), cleared.versionNo())).hasMessageContaining("CONFLICT");
        retained.set(false);
        assertThat(service.archive(MessagingConfigurationServiceTest.context(11L), cleared.owner(), cleared.id(), cleared.versionNo()).status()).isEqualTo(MessagingConfigurationStatus.ARCHIVED);
    }

    private MessagingBinding target(MetadataOwner owner,String code,String endpoint) {
        var context=MessagingConfigurationServiceTest.context(owner.appId()==null?11L:owner.appId());
        var c=connectionService.create(context,owner,code,code,new KafkaConnectionSettings(List.of(endpoint),"PLAINTEXT","NONE",Duration.ofSeconds(3)),CredentialUpdate.clear());
        var cr=connections.revisions(owner,c.id(),1,1).items().getFirst();
        connectionService.activate(context,owner,c.id(),c.versionNo(),cr.id());
        var b=bindingService.create(context,owner,code,code,"async-job",new ConnectionRevisionReference(owner,cr.id()),new TopicDestination("jobs",null,null),MessagePublishMode.RELIABLE_OUTBOX);
        var br=bindings.revisions(owner,b.id(),1,1).items().getFirst();
        var active=bindingService.activate(context,owner,b.id(),b.versionNo(),br.id());
        return bindingService.setDefault(context,owner,b.id(),active.versionNo());
    }
    private static MessagePublishCommand command(Long app) { return new MessagePublishCommand(ExecutionScope.APP,"async-job","job",1L,app,"trace",Map.of(),"{}"); }
}
